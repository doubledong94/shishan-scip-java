package org.scip_code.scip_java.aggregator;

import com.google.protobuf.CodedInputStream;
import com.google.protobuf.Struct;
import com.google.protobuf.Value;
import java.io.IOException;
import java.nio.file.FileSystems;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.PathMatcher;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.scip_code.scip.Document;
import org.scip_code.scip.Index;
import org.scip_code.scip.Metadata;
import org.scip_code.scip.Occurrence;
import org.scip_code.scip.ProtocolVersion;
import org.scip_code.scip.Relationship;
import org.scip_code.scip.SymbolInformation;
import org.scip_code.scip.SyntaxKind;
import org.scip_code.scip.TextEncoding;
import org.scip_code.scip.ToolInfo;
import org.scip_code.scip_java.shared.ScipSymbols;
import org.scip_code.scip_java.shared.SyntaxTree;
import org.scip_code.scip_java.aggregator.graph.GraphExtractor;
import org.scip_code.scip_java.aggregator.graph.Neo4jGraphConfig;
import org.scip_code.scip_java.aggregator.graph.Neo4jGraphWriter;

/**
 * Aggregates per-source SCIP shards (one {@link Index} per {@code *.scip} file emitted by the
 * compiler plugins) into a single SCIP index. The aggregator:
 *
 * <ul>
 *   <li>discovers shards under each requested target root,
 *   <li>resolves each shard's bare-descriptor symbols to fully-qualified SCIP symbols using a
 *       {@link PackageTable},
 *   <li>optionally adds inverse-reference relationships across documents, and
 *   <li>emits a single {@link Index} with leading {@link Metadata}.
 * </ul>
 *
 * <p>In addition, each source file's {@code *.tree} sidecar (the syntax tree that replaced the flat
 * {@code occurrences} list) is read, its node symbols rewritten, and all trees merged into a single
 * {@code *.tree.json} output next to the index.
 */
public class ScipAggregator {
  private static final PathMatcher JAR_PATTERN =
      FileSystems.getDefault().getPathMatcher("glob:**.jar");
  private static final PathMatcher SCIP_PATTERN =
      FileSystems.getDefault().getPathMatcher("glob:**.scip");
  private static final PathMatcher TREE_PATTERN =
      FileSystems.getDefault().getPathMatcher("glob:**.tree");

  private final ScipWriter writer;
  private final ScipAggregatorOptions options;
  private final List<Struct> mergedTrees = new ArrayList<>();
  /**
   * 符号 → SymbolInformation。
   *
   * <p><b>只在顺序折叠里被写</b>（{@link #readShardsPure} 返回的产出按分片顺序合并），所以
   * 用普通 HashMap 也是安全的、且结果可复现。**不要**把它挪回并行段：那样"同号两份
   * SymbolInformation 谁留下"就随线程调度变化 —— Kotlin expect/actual（okhttp 是多平台工程）
   * 会让同一符号在多个分片里各带一份、各自的 {@code relationships} 不同，实测反复重索引时
   * EXTENDS 262→226、OVERRIDES 942→861 地漂（而节点总数、以及由语法树推导的边完全不变）。
   */
  private final Map<String, SymbolInformation> collectedSymbols = new HashMap<>();
  /** 文件相对路径 -> 源码文本，供字面量节点按 range 取真实文本。同样只在顺序折叠里写。 */
  private final Map<String, String> sourceByPath = new HashMap<>();
  /**
   * 文件相对路径 → 该文件的语法树。
   *
   * <p>**必须有序**（TreeMap，按路径排序）。提取器的跨文件解析是**顺序相关**的：
   * {@code paramsByMethod}/{@code returnsByMethod} 在处理到被调方声明所在文件时才填充，
   * 而调用点的「槽 → 被调形参」绑定边（{@code GraphExtractor} 的跨方法传参绑定）只在
   * 被调方已解析时才会发出，且**没有后置补正**。用 HashMap 时迭代顺序随 hash 任意变化，
   * 同一份源码会跑出不同的图（实测：Exchange.kt 的 38 个 CALLED_PARAM 全部没有出 FLOWS，
   * 而 CallTest.kt 的有）。排序后至少是确定的、可复现的。
   */
  private final Map<String, SyntaxTree.Node> mergedTreeNodes = new TreeMap<>();

  public ScipAggregator(ScipWriter writer, ScipAggregatorOptions options) {
    this.writer = writer;
    this.options = options;
  }

  public static void run(ScipAggregatorOptions options) throws IOException {
    ScipWriter writer = new ScipWriter(options);
    new ScipAggregator(writer, options).run();
  }

  private void run() throws IOException {
    PackageTable packages = new PackageTable(options);
    SymbolRewriter rewriter = new SymbolRewriter(packages);
    List<Path> shards = findShards();
    Collections.sort(shards);
    if (options.reporter().hasErrors()) return;
    if (shards.isEmpty() && !options.allowEmptyIndex()) {
      options
          .reporter()
          .error(
              "No SCIP shards found. This typically means that `scip-java` is unable to"
                  + " automatically index this codebase. If you are using Gradle or Maven, please"
                  + " report an issue to https://github.com/scip-code/scip-java and include steps"
                  + " to reproduce. If you are using a different build tool, make sure that you"
                  + " have followed all of the manual configuration steps.");
      return;
    }
    options.reporter().startProcessing(shards.size());
    writer.emitTyped(metadataIndex());

    Map<String, List<String>> inverseReferences = computeInverseReferences(shards, rewriter);
    Map<String, SymbolInformation> externalCandidates = new LinkedHashMap<>();
    Set<String> definedSymbols = new LinkedHashSet<>();
    // 并行只做"读分片 + 重写"，**不碰任何共享状态**（见 readShardsPure 的注释）；
    // 之后按分片顺序折叠进 writer / 符号表 / 源码表 —— 于是 --parallel 与 --no-parallel 等价、
    // 且每次重索引逐字节可复现。
    List<ShardOutput> outputs = readShardsPure(shards, rewriter, inverseReferences);
    for (ShardOutput out : outputs) {
      for (Index document : out.documents) {
        writer.emitTyped(document);
        options.reporter().processedOneItem();
      }
      sourceByPath.putAll(out.sources);
      definedSymbols.addAll(out.defined);
      for (Map.Entry<String, SymbolInformation> e : out.symbols) {
        collectedSymbols.put(e.getKey(), e.getValue());
      }
    }
    // external 并入收尾（第二遍）：保持"已定义符号优先于 external"（原来的 put / putIfAbsent 语义），
    // 且同号多份 external 的取舍也按分片顺序确定。
    for (ShardOutput out : outputs) {
      for (Map.Entry<String, SymbolInformation> e : out.externals) {
        collectedSymbols.putIfAbsent(e.getKey(), e.getValue());
        externalCandidates.putIfAbsent(e.getKey(), e.getValue());
      }
    }
    emitExternalSymbols(externalCandidates, definedSymbols);
    emitMergedTrees(rewriter);
    emitGraph();
    writer.build();
    options.reporter().endProcessing();
  }

  /**
   * Returns every {@code *.scip} shard under {@code options.targetroots}. A targetroot that happens
   * to be a {@code .jar} is included as-is so callers can pick out shards stored inside.
   */
  private List<Path> findShards() throws IOException {
    List<Path> shards = new ArrayList<>();
    SimpleFileVisitor<Path> visitor =
        new SimpleFileVisitor<Path>() {
          @Override
          public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
            if (SCIP_PATTERN.matches(file)) shards.add(file);
            return FileVisitResult.CONTINUE;
          }

          @Override
          public FileVisitResult visitFileFailed(Path file, IOException exc) {
            options.reporter().error(exc);
            return FileVisitResult.CONTINUE;
          }
        };
    for (Path root : options.targetroots()) {
      if (JAR_PATTERN.matches(root)) shards.add(root);
      else if (Files.isDirectory(root)) Files.walkFileTree(root, visitor);
      else
        options
            .reporter()
            .warning("ignoring target root that does not exist or is not a directory: " + root);
    }
    return shards;
  }

  /**
   * Finds every {@code *.tree} sidecar under {@code options.targetroots()} and merges it into the
   * output tree, rewriting node symbols with {@code rewriter}.
   */
  private void emitMergedTrees(SymbolRewriter rewriter) throws IOException {
    List<Path> trees = new ArrayList<>();
    SimpleFileVisitor<Path> visitor =
        new SimpleFileVisitor<Path>() {
          @Override
          public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
            if (TREE_PATTERN.matches(file)) trees.add(file);
            return FileVisitResult.CONTINUE;
          }

          @Override
          public FileVisitResult visitFileFailed(Path file, IOException exc) {
            options.reporter().error(exc);
            return FileVisitResult.CONTINUE;
          }
        };
    for (Path root : options.targetroots()) {
      if (Files.isDirectory(root)) Files.walkFileTree(root, visitor);
    }
    if (trees.isEmpty()) return;
    Collections.sort(trees);

    Struct.Builder documents = Struct.newBuilder();
    boolean graphMode = Neo4jGraphConfig.fromEnv().enabled;
    for (Path treePath : trees) {
      try {
        com.google.protobuf.CodedInputStream input =
            com.google.protobuf.CodedInputStream.newInstance(Files.readAllBytes(treePath));
        input.setRecursionLimit(1_000_000);
        Struct documentStruct = Struct.parseFrom(input);
        String relativePath = SyntaxTree.documentRelativePath(documentStruct);
        if (relativePath.isEmpty()) continue;
        SyntaxTree.Node node = SyntaxTree.documentTree(documentStruct);
        if (node == null) continue;
        SyntaxTree.Node rewritten =
            SyntaxTree.rewriteSymbols(node, symbol -> rewriter.rewrite(symbol));
        mergedTreeNodes.put(relativePath, rewritten);
        // In graph mode the merged tree is consumed by the Neo4j writer; skip materialising the
        // .tree sidecar Struct (it would hold every tree in memory).
        if (!graphMode) {
          documents.putFields(
              relativePath,
              Value.newBuilder()
                  .setStructValue(SyntaxTree.toStruct(rewritten))
                  .build());
        }
      } catch (IOException e) {
        options.reporter().error("invalid SCIP tree sidecar: " + treePath);
        options.reporter().error(e);
      }
    }
    if (graphMode) return;
    Path treeOutput = treeOutputPath();
    byte[] bytes = documents.build().toByteArray();
    Files.createDirectories(treeOutput.getParent());
    Files.write(treeOutput, bytes);
  }

  private Path treeOutputPath() {
    Path output = options.output();
    String name = output.getFileName().toString();
    String treeName = name.endsWith(".scip") ? name.substring(0, name.length() - ".scip".length()) : name;
    return output.resolveSibling(treeName + ".tree");
  }

  /**
   * Streams the code graph into Neo4j (aggregation phase). Driven entirely by the environment
   * ({@code NEO4J_URI} / {@code NEO4J_USER} / {@code NEO4J_PASSWORD}); when not configured the
   * aggregator just produces the SCIP index as before.
   */
  private void emitGraph() {
    Neo4jGraphConfig config = Neo4jGraphConfig.fromEnv();
    if (!config.enabled) return;
    // Explicit project name (gateway sets SCIP_PROJECT_NAME because the working dir is a
    // per-project copy whose basename differs from the project name); fall back to the
    // sourceroot basename when running standalone.
    String project = System.getenv("SCIP_PROJECT_NAME");
    if (project == null || project.isEmpty()) {
      project = options.sourceroot().getFileName().toString();
    }
    if (project.isEmpty()) {
      options.reporter().error("cannot derive project name from sourceroot: " + options.sourceroot());
      return;
    }
    try (Neo4jGraphWriter graph = new Neo4jGraphWriter(config, project)) {
      graph.deleteProject();
      graph.ensureSchema();
      GraphExtractor extractor = new GraphExtractor(graph, project, collectedSymbols, sourceByPath);
      // Stream per file: extract then release the tree so we never hold all trees in memory.
      java.util.Iterator<Map.Entry<String, SyntaxTree.Node>> it =
          mergedTreeNodes.entrySet().iterator();
      while (it.hasNext()) {
        Map.Entry<String, SyntaxTree.Node> entry = it.next();
        extractor.extractFile(entry.getKey(), entry.getValue());
        it.remove();
      }
      extractor.emitRelationships();
      graph.flush();
      options.reporter().info("wrote code graph to Neo4j for project " + project);
    } catch (Exception e) {
      options.reporter().error("Neo4j graph write failed: " + e);
      e.printStackTrace();
    }
  }

  private Index metadataIndex() {
    return Index.newBuilder()
        .setMetadata(
            Metadata.newBuilder()
                .setVersion(ProtocolVersion.UnspecifiedProtocolVersion)
                .setProjectRoot(options.sourceroot().toUri().toString())
                .setTextDocumentEncoding(TextEncoding.UTF8)
                .setToolInfo(
                    ToolInfo.newBuilder()
                        .setName(options.toolInfo().getName())
                        .setVersion(options.toolInfo().getVersion())
                        .addAllArguments(options.toolInfo().getArgumentsList())))
        .build();
  }

  /**
   * 一个分片在"读取 + 重写"阶段的产出。
   *
   * <p>刻意做成**纯数据**：并行阶段只填这些局部对象，不碰 {@link #collectedSymbols} /
   * {@link #sourceByPath} / {@code writer} 等共享状态，由调用方在之后**按分片顺序**折叠。
   * 这是把"并行不等于结果漂移"从"靠容器线程安全"升级成"结构上就没有竞态"的关键。
   */
  private static final class ShardOutput {
    /** 该分片每个文档重写后的 Index（按文档顺序），由折叠方按分片顺序 emit，index.scip 才可复现。 */
    final List<Index> documents = new ArrayList<>();
    /** (合并键, SymbolInformation)：局部符号的键已按「文件相对路径 + 符号」算好。 */
    final List<Map.Entry<String, SymbolInformation>> symbols = new ArrayList<>();
    /** (符号, 该符号的 external SymbolInformation)。 */
    final List<Map.Entry<String, SymbolInformation>> externals = new ArrayList<>();
    /** 本分片出现的 文件相对路径 -> 源码文本。 */
    final Map<String, String> sources = new LinkedHashMap<>();
    /** 本分片里作为真实文档符号被定义的符号集（供 external 过滤）。 */
    final Set<String> defined = new LinkedHashSet<>();
  }

  /**
   * 并行（{@code --parallel} 是默认，见 {@code ScipAggregatorOptions.parallel()}）读取并重写全部分片，**只产出**：
   * 不写任何共享状态、不写 writer，因此结果与线程调度无关。
   *
   * <p>返回的列表**按传入的分片顺序**（分片已 {@code Collections.sort}）。用
   * {@code IntStream.range(...)} 而不是 {@code parallelStream().forEach(...)}：前者保留相遇顺序，
   * 后者不保留。调用方据此顺序折叠，于是 {@code --parallel} 与 {@code --no-parallel} 产出同一份
   * index.scip 与同一份图。
   */
  private List<ShardOutput> readShardsPure(
      List<Path> shards, SymbolRewriter rewriter, Map<String, List<String>> inverseReferences) {
    IntStream indices = IntStream.range(0, shards.size());
    IntStream stream = options.parallel() ? indices.parallel() : indices;
    return stream
        .mapToObj(i -> readShard(shards.get(i), rewriter, inverseReferences))
        .collect(Collectors.toList());
  }

  /** 读取并重写**一个**分片，返回纯数据产出（见 {@link ShardOutput}）。 */
  private ShardOutput readShard(
      Path shardPath, SymbolRewriter rewriter, Map<String, List<String>> inverseReferences) {
    ShardOutput out = new ShardOutput();
    for (Index shardIndex : readShards(shardPath)) {
      for (Document shard : shardIndex.getDocumentsList()) {
        if (!shard.getRelativePath().isEmpty()) {
          out.sources.put(shard.getRelativePath(), shard.getText());
        }
        Document rewritten = rewriteDocument(shard, rewriter, inverseReferences);
        out.documents.add(Index.newBuilder().addDocuments(rewritten).build());
        for (SymbolInformation info : rewritten.getSymbolsList()) {
          String symbol = info.getSymbol();
          if (symbol.isEmpty()) continue;
          out.defined.add(symbol);
          // SCIP 局部符号 "local N" 是每个文件各自编号、跨文件会重号。若全局按 symbol 字符串
          // 收集，不同文件里"同号不同变量"的 SymbolInformation 会被 map 折叠成最后一个，其
          // displayName 会污染所有文件里该号的节点（本该是 request 却标成 address）。
          // 局部符号改用 (文件相对路径, 符号) 复合键，extractor 侧按 file 区分查找。
          String key =
              ScipSymbols.isLocal(symbol)
                  ? ScipSymbols.localKey(rewritten.getRelativePath(), symbol)
                  : symbol;
          out.symbols.add(Map.entry(key, info));
        }
      }
      for (SymbolInformation info : shardIndex.getExternalSymbolsList()) {
        String rewritten = rewriter.rewrite(info.getSymbol());
        if (rewritten.isEmpty()) continue;
        // 外部符号也并入 collectedSymbols（带签名文档），供 GraphExtractor 对被调外部方法按
        // 签名解析形参名（编译期本就知道外部形参，不应退化成 "#N"）。
        out.externals.add(Map.entry(rewritten, rebuildExternal(rewritten, info)));
      }
    }
    return out;
  }

  /**
   * Emits the aggregated {@code external_symbols}: every candidate external symbol the shards
   * referenced that none of the documents actually defines, excluding local symbols and bare package
   * paths. Unknown fields (relationships, enclosing symbol) are intentionally dropped because they
   * would reference symbols whose package context the aggregator can't reliably infer.
   */
  private void emitExternalSymbols(
      Map<String, SymbolInformation> candidates, Set<String> definedSymbols) {
    if (candidates.isEmpty()) return;
    List<SymbolInformation> externals = new ArrayList<>();
    for (Map.Entry<String, SymbolInformation> entry : candidates.entrySet()) {
      String symbol = entry.getKey();
      if (definedSymbols.contains(symbol)) continue;
      if (ScipSymbols.isLocal(symbol)) continue;
      if (symbol.endsWith("/")) continue;
      externals.add(entry.getValue());
    }
    if (externals.isEmpty()) return;
    externals.sort(Comparator.comparing(SymbolInformation::getSymbol));
    writer.emitTyped(Index.newBuilder().addAllExternalSymbols(externals).build());
  }

  private static SymbolInformation rebuildExternal(String symbol, SymbolInformation info) {
    SymbolInformation.Builder builder =
        SymbolInformation.newBuilder()
            .setSymbol(symbol)
            .setDisplayName(info.getDisplayName())
            .setKind(info.getKind());
    if (info.hasSignatureDocumentation()) {
      builder.setSignatureDocumentation(info.getSignatureDocumentation());
    }
    builder.addAllDocumentation(info.getDocumentationList());
    return builder.build();
  }

  private Document rewriteDocument(
      Document shard, SymbolRewriter rewriter, Map<String, List<String>> inverseReferences) {
    Document.Builder out =
        Document.newBuilder()
            .setLanguage(shard.getLanguage())
            .setRelativePath(shard.getRelativePath());
    if (!shard.getText().isEmpty()) out.setText(shard.getText());

    for (Occurrence occ : shard.getOccurrencesList()) {
      Occurrence.Builder rebuilt =
          Occurrence.newBuilder()
              .setSymbol(rewriter.rewrite(occ.getSymbol()))
              .setSymbolRoles(occ.getSymbolRoles());
      if (occ.getSyntaxKind() != SyntaxKind.UnspecifiedSyntaxKind) {
        rebuilt.setSyntaxKind(occ.getSyntaxKind());
      }
      switch (occ.getTypedRangeCase()) {
        case SINGLE_LINE_RANGE -> rebuilt.setSingleLineRange(occ.getSingleLineRange());
        case MULTI_LINE_RANGE -> rebuilt.setMultiLineRange(occ.getMultiLineRange());
        case TYPEDRANGE_NOT_SET ->
            throw new IllegalArgumentException("expected SCIP 0.9 typed occurrence range");
      }
      switch (occ.getTypedEnclosingRangeCase()) {
        case SINGLE_LINE_ENCLOSING_RANGE ->
            rebuilt.setSingleLineEnclosingRange(occ.getSingleLineEnclosingRange());
        case MULTI_LINE_ENCLOSING_RANGE ->
            rebuilt.setMultiLineEnclosingRange(occ.getMultiLineEnclosingRange());
        case TYPEDENCLOSINGRANGE_NOT_SET -> {}
      }
      out.addOccurrences(rebuilt);
    }

    for (SymbolInformation info : shard.getSymbolsList()) {
      SymbolInformation.Builder rebuilt =
          SymbolInformation.newBuilder()
              .setSymbol(rewriter.rewrite(info.getSymbol()))
              .setDisplayName(info.getDisplayName())
              .setKind(info.getKind());
      if (info.hasSignatureDocumentation()) {
        rebuilt.setSignatureDocumentation(info.getSignatureDocumentation());
      }
      if (!info.getEnclosingSymbol().isEmpty()) {
        rebuilt.setEnclosingSymbol(rewriter.rewrite(info.getEnclosingSymbol()));
      }
      for (String doc : info.getDocumentationList()) rebuilt.addDocumentation(doc);
      for (Relationship rel : info.getRelationshipsList()) {
        rebuilt.addRelationships(
            Relationship.newBuilder(rel).setSymbol(rewriter.rewrite(rel.getSymbol())));
      }
      List<String> inverse = inverseReferences.get(info.getSymbol());
      if (inverse != null) {
        for (String overrider : inverse) {
          rebuilt.addRelationships(
              Relationship.newBuilder()
                  .setSymbol(rewriter.rewrite(overrider))
                  .setIsImplementation(true)
                  .setIsReference(true));
        }
      }
      out.addSymbols(rebuilt);
    }
    return out.build();
  }

  /**
   * Builds {@code overridden-symbol → [overriding-symbols]} for every method-style relationship.
   * Class/interface parent relationships are excluded because they shouldn't surface as
   * find-references results (TODO: drop once sourcegraph#50927 is fixed).
   *
   * <p><b>图模式（{@code NEO4J_URI} 已配置）下恒不生成</b>：这批边是给 Sourcegraph 的
   * find-references/find-implementations 用的反向补丁，在图谱里是纯污染——它给<b>每个</b>被覆写
   * 的接口方法都补一条指向各实现方法的 {@code is_implementation}，使得图谱里同名方法的
   * {@code OVERRIDES} 成对出现（实测 okhttp：1363 条里 678 对双向），无界 {@code OVERRIDES*}
   * 会在两节点间来回弹而挂死。图谱本就按 {@code EXTENDS} 的类层级给方法边定向，不需要这一层反边。
   */
  private Map<String, List<String>> computeInverseReferences(
      List<Path> shards, SymbolRewriter rewriter) {
    if (!options.emitInverseRelationships()) return Collections.emptyMap();
    if (Neo4jGraphConfig.fromEnv().enabled) return Collections.emptyMap();
    Map<String, List<String>> result = new HashMap<>();
    for (Path shard : shards) {
      for (Index shardIndex : readShards(shard)) {
        for (Document doc : shardIndex.getDocumentsList()) {
          for (SymbolInformation info : doc.getSymbolsList()) {
            if (!supportsReferenceRelationship(info)) continue;
            if (info.getSymbol().isEmpty() || ScipSymbols.isLocal(info.getSymbol())) continue;
            for (Relationship rel : info.getRelationshipsList()) {
              if (!rel.getIsImplementation()) continue;
              if (ScipSymbols.isLocal(rel.getSymbol())) continue;
              if (isIgnoredOverriddenSymbol(rel.getSymbol())) continue;
              result.computeIfAbsent(rel.getSymbol(), k -> new ArrayList<>()).add(info.getSymbol());
            }
          }
        }
      }
    }
    return result;
  }

  private static boolean supportsReferenceRelationship(SymbolInformation info) {
    return switch (info.getKind()) {
      case Class, Enum, Interface, Type, Object, PackageObject -> false;
      default -> true;
    };
  }

  private static boolean isIgnoredOverriddenSymbol(String symbol) {
    // Skip java/lang/Object# from cross-shard reference relationships; it's the parent
    // of every class and would dominate "find implementations" results.
    return symbol.endsWith("java/lang/Object#");
  }


  private Collection<Index> readShards(Path shardPath) {
    try {
      if (JAR_PATTERN.matches(shardPath)) return readShardsFromJar(shardPath);
      return List.of(Index.parseFrom(parseFromBytes(Files.readAllBytes(shardPath))));
    } catch (IOException e) {
      options.reporter().error("invalid SCIP shard: " + shardPath);
      options.reporter().error(e);
      return Collections.emptyList();
    }
  }

  private Collection<Index> readShardsFromJar(Path jarFile) throws IOException {
    List<Index> result = new ArrayList<>();
    try (JarFile jar = new JarFile(jarFile.toFile())) {
      Enumeration<JarEntry> entries = jar.entries();
      while (entries.hasMoreElements()) {
        JarEntry entry = entries.nextElement();
        if (!entry.getName().endsWith(".scip")) continue;
        byte[] bytes = InputStreamBytes.readAll(jar.getInputStream(entry));
        result.add(Index.parseFrom(parseFromBytes(bytes)));
      }
    }
    return result;
  }

  private static CodedInputStream parseFromBytes(byte[] bytes) {
    CodedInputStream in = CodedInputStream.newInstance(bytes);
    in.setRecursionLimit(1000);
    return in;
  }
}
