package org.scip_code.scip_java.aggregator.graph;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.neo4j.driver.Driver;
import org.neo4j.driver.GraphDatabase;
import org.neo4j.driver.SessionConfig;

/**
 * Batched Neo4j writer used by the aggregator to stream the code graph into the database.
 *
 * <p>Design:
 *
 * <ul>
 *   <li>Nodes are written per label with {@code UNWIND ... MERGE (n:Label {id: r.id}) SET n +=
 *       r.props}, keyed by a stable, globally unique {@code id}.
 *   <li>Edges are written per (type, fromLabel, toLabel) with {@code UNWIND ... MATCH
 *       (a:fromLabel {id}) MATCH (b:toLabel {id}) MERGE (a)-[:TYPE]->(b)}.
 *   <li>Batching (configurable rows per statement) keeps memory bounded for real projects.
 *   <li>Idempotency: {@link #deleteProject} removes all project nodes before a (re)import, so a
 *       re-run never stacks dirty data.
 * </ul>
 */
public final class Neo4jGraphWriter implements GraphSink {

  private static final String PROP_ID = "id";
  private static final String PROP_PROJECT = "projectId";

  private static final String[] LABELS = {
    GraphModel.LABEL_CLASS,
    GraphModel.LABEL_METHOD,
    GraphModel.LABEL_FIELD,
    GraphModel.LABEL_VALUE,
    GraphModel.LABEL_CALLED_METHOD,
    GraphModel.LABEL_CONDITION,
  };

  private static final java.util.logging.Logger LOG =
      java.util.logging.Logger.getLogger(Neo4jGraphWriter.class.getName());

  private final Driver driver;
  private final SessionConfig sessionConfig;
  private final String project;
  private final int batchSize;

  /** 已真正入库的节点 id（{@link #flushNodes()} 写入时登记），用于判断边的两端是否已就绪。 */
  private final java.util.Set<String> writtenNodeIds = new java.util.HashSet<>();

  /**
   * 端点还没入库、被挂起等待重试的边。
   *
   * <p>为什么需要：边的端点节点可能是**在边之后**才入队的（典型是 {@code beginInvocation}
   * 在"进入调用"时就发了「实参值 → CALLED_PARAM 槽」的 FLOWS，而实参自带的字面量节点要等
   * walk 进实参子树才建）。{@link #flushEdges()} 里 {@code MATCH (a {id:r.from})} 落空时
   * 那一行**不会报错、只是静默不产生边**（CREATE 语义），于是这些边被无声吞掉。
   */
  private final java.util.List<EdgeRow> deferredEdges = new java.util.ArrayList<>();

  private static final class NodeRow {
    final String label;
    final String id;
    final Map<String, Object> props;

    NodeRow(String label, String id, Map<String, Object> props) {
      this.label = label;
      this.id = id;
      this.props = props;
    }
  }

  private static final class EdgeRow {
    final String type;
    final String fromLabel;
    final String fromId;
    final String toLabel;
    final String toId;
    final Map<String, Object> props;

    EdgeRow(String type, String fromLabel, String fromId, String toLabel, String toId, Map<String, Object> props) {
      this.type = type;
      this.fromLabel = fromLabel;
      this.fromId = fromId;
      this.toLabel = toLabel;
      this.toId = toId;
      this.props = props;
    }
  }

  private final List<NodeRow> pendingNodes = new ArrayList<>();
  private final List<EdgeRow> pendingEdges = new ArrayList<>();
  // De-duplicate edges client-side so the server can use cheap CREATE (deleteProject runs first,
  // so no pre-existing edges exist to MERGE against).
  private final java.util.Set<String> seenEdges = new java.util.HashSet<>();

  public Neo4jGraphWriter(Neo4jGraphConfig config, String project) {
    this(config, project, 250);
  }

  public Neo4jGraphWriter(Neo4jGraphConfig config, String project, int batchSize) {
    this.driver = GraphDatabase.driver(config.uri, auth(config));
    this.sessionConfig =
        config.database.isEmpty()
            ? SessionConfig.defaultConfig()
            : SessionConfig.forDatabase(config.database);
    this.project = project;
    this.batchSize = batchSize;
  }

  private static org.neo4j.driver.AuthToken auth(Neo4jGraphConfig config) {
    return org.neo4j.driver.AuthTokens.basic(config.user.isEmpty() ? "neo4j" : config.user, config.password);
  }

  // ---------------------------------------------------------------------------
  // Public API
  // ---------------------------------------------------------------------------

  /** Deletes every node belonging to {@code project} (and its relationships), in chunks so a
   * single transaction never exceeds Neo4j's memory limits on large graphs. */
  @Override
  public void deleteProject() {
    long chunk = 20_000;
    long deleted;
    do {
      var result =
          runReturn(
              "MATCH (n {" + PROP_PROJECT + ": $project}) "
                  + "WITH n LIMIT $chunk "
                  + "DETACH DELETE n "
                  + "RETURN count(*) AS c",
              Map.of("project", project, "chunk", chunk));
      deleted = result > 0 ? result : 0;
    } while (deleted >= chunk);
    // 库里清空了，已入库节点 id 的记录也要跟着作废，否则后续边的"两端是否就绪"判断会失真。
    writtenNodeIds.clear();
  }

  /** Creates idempotent unique indexes for the node ids of every label. */
  @Override
  public void ensureSchema() {
    for (String label : LABELS) {
      run(
          "CREATE INDEX IF NOT EXISTS FOR (n:"
              + label
              + ") ON (n."
              + PROP_ID
              + ")",
          Map.of());
    }
  }

  @Override
  public void addNode(String label, String id, Map<String, Object> props) {
    Map<String, Object> full = new LinkedHashMap<>(props);
    full.put(PROP_ID, id);
    full.put(PROP_PROJECT, project);
    pendingNodes.add(new NodeRow(label, id, full));
    if (pendingNodes.size() >= batchSize) flushNodes();
  }

  @Override
  public void addEdge(
      String type, String fromLabel, String fromId, String toLabel, String toId) {
    addEdge(type, fromLabel, fromId, toLabel, toId, null);
  }

  @Override
  public void addEdge(
      String type,
      String fromLabel,
      String fromId,
      String toLabel,
      String toId,
      Map<String, Object> props) {
    if (!seenEdges.add(type + "|" + fromId + "|" + toId + "|" + props)) return;
    pendingEdges.add(new EdgeRow(type, fromLabel, fromId, toLabel, toId, props));
    if (pendingEdges.size() >= batchSize) flushEdges();
  }

  /** Flushes any buffered nodes and edges. Call once before {@link #close()}. */
  @Override
  public void flush() {
    flushNodes();
    // flushEdges 内部会先 flushNodes 再按"两端是否已入库"分流，所以此刻所有节点都已入队；
    // 分流后仍留在 deferredEdges 的，是端点压根没被创建过的边 —— 只能丢弃，但必须留痕。
    flushEdges();
    if (!deferredEdges.isEmpty()) {
      EdgeRow first = deferredEdges.get(0);
      LOG.warning(
          "丢弃 " + deferredEdges.size() + " 条端点不在图中的边（端点从未被创建，非晚入队）："
              + first.type + " " + first.fromId + " -> " + first.toId);
      deferredEdges.clear();
    }
  }

  @Override
  public void close() {
    flush();
    driver.close();
  }

  // ---------------------------------------------------------------------------
  // Batching
  // ---------------------------------------------------------------------------

  private void flushNodes() {
    if (pendingNodes.isEmpty()) return;
    // Group rows by label so each MERGE statement targets a single label.
    Map<String, List<NodeRow>> byLabel = new LinkedHashMap<>();
    for (NodeRow row : pendingNodes) {
      byLabel.computeIfAbsent(row.label, k -> new ArrayList<>()).add(row);
    }
    for (Map.Entry<String, List<NodeRow>> entry : byLabel.entrySet()) {
      String label = entry.getKey();
      List<NodeRow> rows = entry.getValue();
      // Chunk within a label group so one transaction never exceeds Neo4j's memory limits.
      for (int from = 0; from < rows.size(); from += batchSize) {
        List<Map<String, Object>> data = new ArrayList<>(batchSize);
        for (int i = from; i < Math.min(from + batchSize, rows.size()); i++) {
          data.add(rows.get(i).props);
        }
        run(
            "UNWIND $rows AS r MERGE (n:" + label + " {" + PROP_ID + ": r.id}) SET n += r",
            Map.of("rows", data));
        for (Map<String, Object> row : data) {
          writtenNodeIds.add(String.valueOf(row.get(PROP_ID)));
        }
      }
    }
    pendingNodes.clear();
  }

  private void flushEdges() {
    // 本次要处理的边 = 上次挂起的 + 新积攒的。
    List<EdgeRow> work = new ArrayList<>(deferredEdges.size() + pendingEdges.size());
    work.addAll(deferredEdges);
    work.addAll(pendingEdges);
    deferredEdges.clear();
    pendingEdges.clear();
    if (work.isEmpty()) return;
    // 关键：边用 MATCH(a{id})/MATCH(b{id}) 建，若端点不在库里，该行不报错、只是**静默不产生边**
    // （正是"方法有节点、却没 Method-[:ROOT]->根条件/LEADS_TO 边"的原因）。先把待写节点刷光，
    // 再只写"两端都已入库"的边；端点尚未入队的边**挂起重试**，而不是在这一刻被无声吞掉。
    flushNodes();
    List<EdgeRow> ready = new ArrayList<>(work.size());
    for (EdgeRow row : work) {
      if (writtenNodeIds.contains(row.fromId) && writtenNodeIds.contains(row.toId)) {
        ready.add(row);
      } else {
        deferredEdges.add(row); // 目标节点后于边创建 → 等后续批次或收尾重试
      }
    }
    if (ready.isEmpty()) return;
    // Group by (type, fromLabel, toLabel).
    Map<String, List<EdgeRow>> byType = new LinkedHashMap<>();
    for (EdgeRow row : ready) {
      byType.computeIfAbsent(
              key(row), k -> new ArrayList<>())
          .add(row);
    }
    for (Map.Entry<String, List<EdgeRow>> entry : byType.entrySet()) {
      List<EdgeRow> rows = entry.getValue();
      EdgeRow first = rows.get(0);
      String query =
          "UNWIND $rows AS r "
              + "MATCH (a:"
              + first.fromLabel
              + " {"
              + PROP_ID
              + ": r.from}) "
              + "MATCH (b:"
              + first.toLabel
              + " {"
              + PROP_ID
              + ": r.to}) "
              + "CREATE (a)-[e:"
              + first.type
              + "]->(b) SET e += r.p";
      for (int from = 0; from < rows.size(); from += batchSize) {
        List<Map<String, Object>> data = new ArrayList<>(batchSize);
        for (int i = from; i < Math.min(from + batchSize, rows.size()); i++) {
          EdgeRow row = rows.get(i);
          Map<String, Object> m = new LinkedHashMap<>();
          m.put("from", row.fromId);
          m.put("to", row.toId);
          m.put("p", row.props == null ? Map.of() : row.props);
          data.add(m);
        }
        run(query, Map.of("rows", data));
      }
    }
    // pendingEdges 已在方法开头清空：本方法是一次"整体重试"，未就绪的边进 deferredEdges 而非留在这里。
  }

  private static String key(EdgeRow row) {
    return row.type + "|" + row.fromLabel + "|" + row.toLabel;
  }

  private void run(String query, Map<String, Object> params) {
    try (var session = driver.session(sessionConfig)) {
      session.executeWrite(tx -> tx.run(query, params).consume());
    }
  }

  private long runReturn(String query, Map<String, Object> params) {
    try (var session = driver.session(sessionConfig)) {
      return session.executeWrite(
          tx -> {
            var r = tx.run(query, params);
            long c = 0;
            if (r.hasNext()) c = r.next().get("c").asLong();
            return c;
          });
    }
  }
}
