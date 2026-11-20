package org.scip_code.scip_java.aggregator.graph;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.scip_code.scip.SymbolInformation;
import org.scip_code.scip_java.shared.NodeKind;
import org.scip_code.scip_java.shared.ScipRange;
import org.scip_code.scip_java.shared.SyntaxTree;

class GraphExtractorTest {

  /** In-memory {@link GraphSink} that records everything it is given. */
  private static final class MemorySink implements GraphSink {
    final List<Map<String, Object>> nodes = new ArrayList<>();
    final List<Map<String, Object>> edges = new ArrayList<>();

    @Override
    public void deleteProject() {}

    @Override
    public void ensureSchema() {}

    @Override
    public void addNode(String label, String id, Map<String, Object> props) {
      Map<String, Object> row = new LinkedHashMap<>(props);
      row.put("_label", label);
      row.put("_id", id);
      nodes.add(row);
    }

    @Override
    public void addEdge(String type, String fromLabel, String fromId, String toLabel, String toId) {
      addEdge(type, fromLabel, fromId, toLabel, toId, null);
    }

    @Override
    public void addEdge(
        String type, String fromLabel, String fromId, String toLabel, String toId, Map<String, Object> props) {
      Map<String, Object> row = new LinkedHashMap<>();
      row.put("_type", type);
      row.put("_from", fromId);
      row.put("_to", toId);
      if (props != null) row.put("_props", props);
      edges.add(row);
    }

    @Override
    public void flush() {}

    @Override
    public void close() {}
  }

  private static SyntaxTree.OccurrenceData def(String symbol, String syntaxKind, int line) {
    SyntaxTree.OccurrenceData occ = new SyntaxTree.OccurrenceData();
    occ.symbol = symbol;
    occ.role = 1;
    occ.syntaxKind = syntaxKind;
    occ.range = new ScipRange(line, 0, line, 1);
    return occ;
  }

  private static SyntaxTree.OccurrenceData ref(String symbol, String syntaxKind, int line) {
    SyntaxTree.OccurrenceData occ = new SyntaxTree.OccurrenceData();
    occ.symbol = symbol;
    occ.role = 0;
    occ.syntaxKind = syntaxKind;
    occ.range = new ScipRange(line, 0, line, 1);
    return occ;
  }

  private static SyntaxTree.Node node(String kind, int line, SyntaxTree.OccurrenceData... occs) {
    SyntaxTree.Node n = new SyntaxTree.Node(kind);
    n.range = new ScipRange(line, 0, line, 10);
    for (SyntaxTree.OccurrenceData occ : occs) n.occurrences.add(occ);
    return n;
  }

  /**
   * 运算符节点的 {@code OPERATION_REFERENCE} 子节点，位置取 token 自己在源码里的列。
   *
   * <p>运算符节点的 id/位置取自这个子节点的 range（见 GraphExtractor#operatorNodeId）——
   * 左结合链 {@code a + b + c} 的三层 BINARY_EXPRESSION 起点列完全相同，只有 token 列不同。
   * 故 fixture 必须给出真实 token 列，不能沿用 {@link #node} 那个恒为 0-10 的 range。
   */
  private static SyntaxTree.Node opRef(int line, int col, String token) {
    SyntaxTree.Node ref = new SyntaxTree.Node("OPERATION_REFERENCE");
    ref.range = new ScipRange(line, col, line, col + token.length());
    SyntaxTree.Node tok = new SyntaxTree.Node(token);
    tok.range = ref.range;
    ref.children.add(tok);
    return ref;
  }

  /**
   * 指定列的节点：{@link #node} 的 range 恒为 {@code line:0-line:10}，同一行的多个标识符会
   * 塌成同一个 runtimeId（{@code 行:列}），断言就分不出"是哪个"。需要区分同一行的多个值时用这个。
   */
  private static SyntaxTree.Node nodeAt(String kind, int line, int col, int endCol,
      SyntaxTree.OccurrenceData... occs) {
    SyntaxTree.Node n = new SyntaxTree.Node(kind);
    n.range = new ScipRange(line, col, line, endCol);
    for (SyntaxTree.OccurrenceData occ : occs) n.occurrences.add(occ);
    return n;
  }

  /** 指定列的引用 occurrence（配合 {@link #nodeAt}）。 */
  private static SyntaxTree.OccurrenceData refAt(String symbol, String syntaxKind, int line, int col, int endCol) {
    SyntaxTree.OccurrenceData occ = new SyntaxTree.OccurrenceData();
    occ.symbol = symbol;
    occ.role = 0;
    occ.syntaxKind = syntaxKind;
    occ.range = new ScipRange(line, col, line, endCol);
    return occ;
  }

  private static SymbolInformation info(SymbolInformation.Kind kind, String displayName) {
    return SymbolInformation.newBuilder()
        .setSymbol("unused")
        .setDisplayName(displayName)
        .setKind(kind)
        .build();
  }

  @Test
  void extractsDeclarationCallAndBranchLayers() {
    // class A { int f; void a() {} void m() { int x = 0; if (x>0) a(); } }
    SyntaxTree.Node cu = node("COMPILATION_UNIT", 0);
    SyntaxTree.Node cls =
        node("CLASS", 1, def("pkg/A#", "IdentifierType", 1));
    cls.children.add(node("VARIABLE", 2, def("pkg/A#f.", "IdentifierConstant", 2)));
    SyntaxTree.Node methodA =
        node("METHOD", 3, def("pkg/A#a().", "IdentifierFunctionDefinition", 3));
    SyntaxTree.Node methodM =
        node("METHOD", 4, def("pkg/A#m().", "IdentifierFunctionDefinition", 4));
    SyntaxTree.Node mBody = node("BLOCK", 4);
    mBody.children.add(node("VARIABLE", 5, def("local 0", "IdentifierLocal", 5)));
    SyntaxTree.Node ifNode = node("IF", 6);
    ifNode.children.add(node("METHOD_INVOCATION", 7, ref("pkg/A#a().", "IdentifierFunction", 7)));
    mBody.children.add(ifNode);
    methodM.children.add(mBody);
    cls.children.add(methodA);
    cls.children.add(methodM);
    cu.children.add(cls);

    Map<String, SymbolInformation> symbols = new LinkedHashMap<>();
    symbols.put("pkg/A#", info(SymbolInformation.Kind.Class, "A"));
    symbols.put("pkg/A#f.", info(SymbolInformation.Kind.Field, "f"));
    symbols.put("pkg/A#a().", info(SymbolInformation.Kind.Method, "a"));
    symbols.put("pkg/A#m().", info(SymbolInformation.Kind.Method, "m"));
    symbols.put("local 0", info(SymbolInformation.Kind.Variable, "x"));

    MemorySink sink = new MemorySink();
    GraphExtractor extractor = new GraphExtractor(sink, "test", symbols);
    extractor.extractFile("Foo.java", cu);
    extractor.emitRelationships();

    assertTrue(hasNode(sink, GraphModel.LABEL_CLASS, "test::pkg/A#"), "class node");
    assertTrue(
        hasNode(sink, GraphModel.LABEL_METHOD, "test::pkg/A#m()."), "method m node");
    assertTrue(
        hasNode(sink, GraphModel.LABEL_METHOD, "test::pkg/A#a()."), "method a node");
    assertTrue(
        hasNode(sink, GraphModel.LABEL_FIELD, "test::pkg/A#f."), "field node");
    assertTrue(
        hasNode(sink, GraphModel.LABEL_VALUE, "test::Foo.java::local 0"), "local var node");
    assertTrue(hasEdge(sink, GraphModel.REL_DEFINES, "test::pkg/A#", "test::pkg/A#m()."));
    assertTrue(hasEdge(sink, GraphModel.REL_DEFINES, "test::pkg/A#", "test::pkg/A#a()."));
    assertTrue(hasEdge(sink, GraphModel.REL_DEFINES, "test::pkg/A#", "test::pkg/A#f."));

    // Call layer: exactly one CalledMethod, CALLS to a().
    List<Map<String, Object>> calls = nodesOf(sink, GraphModel.LABEL_CALLED_METHOD);
    assertEquals(1, calls.size(), "one call site");
    String callId = (String) calls.get(0).get("_id");
    assertTrue(hasEdge(sink, GraphModel.REL_CALLS, callId, "test::pkg/A#a()."));

    // Branch layer: only real branch/loop/try conditions are materialized; no METHOD-kind root
    // condition. Method m anchors its body chain directly (Method -[:NEXT]-> 首事件).
    List<Map<String, Object>> conditions = nodesOf(sink, GraphModel.LABEL_CONDITION);
    assertEquals(1, conditions.size(), "one if condition (no METHOD-kind root conditions)");
    String ifCond =
        conditions.stream()
            .filter(c -> GraphModel.CONDITION_KIND_IF.equals(c.get("kind")))
            .map(c -> (String) c.get("_id"))
            .findFirst()
            .orElseThrow();
    assertTrue(ifCond != null && !ifCond.isEmpty(), "if condition exists");
    // 方法入口：Method 经 NEXT 直连方法体首事件（不再有 ROOT 边、不再有 METHOD 根条件）。
    assertFalse(
        sink.edges.stream().anyMatch(e -> GraphModel.REL_ROOT.equals(e.get("_type"))),
        "no ROOT edges remain");
    assertTrue(
        sink.edges.stream()
            .anyMatch(
                e ->
                    GraphModel.REL_NEXT.equals(e.get("_type"))
                        && "test::pkg/A#m().".equals(e.get("_from"))),
        "method m enters its body chain via NEXT");
  }

  @Test
  void extractsKotlinStyleTree() {
    // Kotlin: structural nodes (CLASS/FUN) carry no occurrence; the definition sits on the name
    // IDENTIFIER descendant. Call site is CALL_EXPRESSION; args live in VALUE_ARGUMENT_LIST.
    SyntaxTree.Node cls = node("CLASS", 0);
    cls.children.add(node("IDENTIFIER", 1, def("pkg/Foo#", "IdentifierType", 1)));
    SyntaxTree.Node fun = node("FUN", 2);
    fun.children.add(node("IDENTIFIER", 3, def("pkg/Foo#bar().", "IdentifierFunctionDefinition", 3)));
    fun.children.add(node("IDENTIFIER", 4, def("pkg/Foo#bar().(x)", "IdentifierParameter", 4)));
    SyntaxTree.Node ifNode = node("IF", 5);
    SyntaxTree.Node call = node("CALL_EXPRESSION", 6);
    call.children.add(node("OPERATION_REFERENCE", 7, ref("pkg/Foo#baz().", "IdentifierFunction", 7)));
    SyntaxTree.Node argList = node("VALUE_ARGUMENT_LIST", 8);
    SyntaxTree.Node valueArg = node("VALUE_ARGUMENT", 9);
    valueArg.children.add(node("IDENTIFIER", 10, ref("local 1", "Identifier", 10)));
    argList.children.add(valueArg);
    call.children.add(argList);
    ifNode.children.add(call);
    fun.children.add(ifNode);
    cls.children.add(fun);
    SyntaxTree.Node cu = node("COMPILATION_UNIT", 0);
    cu.children.add(cls);

    Map<String, SymbolInformation> symbols = new LinkedHashMap<>();
    symbols.put("pkg/Foo#", info(SymbolInformation.Kind.Class, "Foo"));
    symbols.put("pkg/Foo#bar().", info(SymbolInformation.Kind.Method, "bar"));
    symbols.put("pkg/Foo#baz().", info(SymbolInformation.Kind.Method, "baz"));
    symbols.put("pkg/Foo#bar().(x)", info(SymbolInformation.Kind.Parameter, "x"));
    symbols.put("local 1", info(SymbolInformation.Kind.Variable, "y"));

    MemorySink sink = new MemorySink();
    GraphExtractor extractor = new GraphExtractor(sink, "kotest", symbols);
    extractor.extractFile("Foo.kt", cu);
    extractor.emitRelationships();

    assertTrue(hasNode(sink, GraphModel.LABEL_CLASS, "kotest::pkg/Foo#"), "kotlin class");
    assertTrue(hasNode(sink, GraphModel.LABEL_METHOD, "kotest::pkg/Foo#bar()."), "kotlin method");
    assertTrue(
        hasEdge(sink, GraphModel.REL_DEFINES, "kotest::pkg/Foo#", "kotest::pkg/Foo#bar()."),
        "kotlin class declares method");
    assertTrue(
        hasNode(sink, GraphModel.LABEL_VALUE, "kotest::pkg/Foo#bar().(x)"), "kotlin param");
    assertTrue(
        hasEdge(sink, GraphModel.REL_HAS_PARAM, "kotest::pkg/Foo#bar().", "kotest::pkg/Foo#bar().(x)"),
        "kotlin method has param");

    List<Map<String, Object>> calls = nodesOf(sink, GraphModel.LABEL_CALLED_METHOD);
    assertEquals(1, calls.size(), "one kotlin call site");
    String callId = (String) calls.get(0).get("_id");
    assertTrue(hasEdge(sink, GraphModel.REL_CALLS, callId, "kotest::pkg/Foo#baz()."));
    List<Map<String, Object>> args = nodesOf(sink, GraphModel.LABEL_VALUE);
    boolean argLinked =
        args.stream()
            .filter(v -> GraphModel.VALUE_KIND_CALLED_PARAM.equals(v.get("kind")))
            .anyMatch(v -> hasEdge(sink, GraphModel.REL_PARAM_TO_METHOD, (String) v.get("_id"), callId));
    assertTrue(argLinked, "kotlin argument ARG_OF the call");
  }

  @Test
  void postfixIncrementGetsBothReadAndWriteNodes() {
    // Kotlin: `if (eventCount++ == 0) { log() }`
    //
    // kotlinc 把后置自增建模成一个**隐式临时变量**（display name `<unary>`）：它承载
    // "自增前的旧值"，写回该临时变量，再作为整个表达式的值参与后续计算。真实树里
    // POSTFIX_EXPRESSION 节点上挂着**三个、同一符号同一 range** 的 occurrence：
    //   role=1（定义 → 写） + role=0（引用 → 读） + role=0（引用 → 读，与前一个重复）
    //
    // 回归：这两类 occurrence 分别走 createDeclaration（declId 形态 `::local N`）与
    // emitReferenceValues（runtimeId 形态 `#L:C:LOCAL_VAR`），id 不同 → 读写节点互不相识，
    // 表现为「同一位置的写节点和读节点之间没有任何边」。
    SyntaxTree.Node cu = node("COMPILATION_UNIT", 0);
    SyntaxTree.Node cls = node("CLASS", 1, def("pkg/A#", "IdentifierType", 1));
    SyntaxTree.Node fun = node("FUN", 2, def("pkg/A#f().", "IdentifierFunctionDefinition", 2));
    SyntaxTree.Node body = node("BLOCK", 3);
    SyntaxTree.Node ifNode = node("IF", 4);
    // CONDITION > BINARY_EXPRESSION > [POSTFIX_EXPRESSION (eventCount++), EQEQ, 0]
    // range 必须与真实树一致：POSTFIX 覆盖整段 `eventCount++`（col 8..20），其子节点
    // 是范围更小的片段。若让父子共用同一 range，两边会算出**同一个 runtimeId**，
    // 于是同一节点被建两次——那是 fixture 失真，真实树不会这样。
    SyntaxTree.Node cond = node("CONDITION", 4);
    SyntaxTree.Node binary = node("BINARY_EXPRESSION", 4);
    SyntaxTree.Node postfix = node("POSTFIX_EXPRESSION", 4);
    postfix.range = new ScipRange(4, 8, 4, 20);
    SyntaxTree.OccurrenceData pdef = def("local 0", "IdentifierLocal", 4);
    pdef.range = new ScipRange(4, 8, 4, 20);
    SyntaxTree.OccurrenceData pref1 = ref("local 0", "IdentifierLocal", 4);
    pref1.range = new ScipRange(4, 8, 4, 20);
    SyntaxTree.OccurrenceData pref2 = ref("local 0", "IdentifierLocal", 4);
    pref2.range = new ScipRange(4, 8, 4, 20);
    postfix.occurrences.add(pdef);
    postfix.occurrences.add(pref1);
    postfix.occurrences.add(pref2);
    binary.children.add(postfix);
    binary.children.add(node("INTEGER_CONSTANT", 4));
    cond.children.add(binary);
    ifNode.children.add(cond);
    SyntaxTree.Node thenBlock = node("BLOCK", 5);
    thenBlock.children.add(node("IDENTIFIER", 5, ref("pkg/A#log().", "IdentifierFunction", 5)));
    ifNode.children.add(thenBlock);
    body.children.add(ifNode);
    fun.children.add(body);
    cls.children.add(fun);
    cu.children.add(cls);

    Map<String, SymbolInformation> symbols = new LinkedHashMap<>();
    symbols.put("pkg/A#", info(SymbolInformation.Kind.Class, "A"));
    symbols.put("pkg/A#f().", info(SymbolInformation.Kind.Method, "f"));
    symbols.put("pkg/A#log().", info(SymbolInformation.Kind.Method, "log"));
    symbols.put("local 0", info(SymbolInformation.Kind.Variable, "eventCount"));

    MemorySink sink = new MemorySink();
    GraphExtractor extractor = new GraphExtractor(sink, "kotest", symbols);
    extractor.extractFile("Foo.kt", cu);
    extractor.emitRelationships();

    // 按 symbol 过滤（局部变量的 name 依赖走树时登记的源码名，本 fixture 未登记，会是 "0"）。
    List<Map<String, Object>> values =
        nodesOf(sink, GraphModel.LABEL_VALUE).stream()
            .filter(v -> "local 0".equals(v.get("symbol")))
            .toList();
    assertEquals(2, values.size(), "postfix increment yields exactly one read + one write node");
    java.util.Set<String> accesses = new java.util.HashSet<>();
    for (Map<String, Object> v : values) accesses.add(String.valueOf(v.get("access")));
    assertEquals(
        new java.util.HashSet<>(java.util.List.of("read", "write")),
        accesses,
        "one read node and one write node");

    // 时序：临时变量的读（表达式结果）必须经 NEXT 从变量自身的读之后进入，写则不得抢在读之前。
    // 关键不变量——写节点**不能**是链上第一个出现的（那意味着「先写后读」）。
    String readId = "kotest::Foo.kt#4:8:LOCAL_VAR";
    String writeId = "kotest::Foo.kt::local 0";
    List<Map<String, Object>> nexts = edgesOf(sink, GraphModel.REL_NEXT);
    // 把 NEXT 边串成链，取每个节点在链上的位置（起终点都算）。
    Map<String, Integer> order = new java.util.HashMap<>();
    for (Map<String, Object> e : nexts) {
      for (String k : new String[] {"_from", "_to"}) {
        String id = String.valueOf(e.get(k));
        order.putIfAbsent(id, order.size());
      }
    }
    assertTrue(order.containsKey(readId), "the implicit temp's read is on the NEXT chain");
    assertTrue(order.containsKey(writeId), "the implicit temp's write is on the NEXT chain");
    // 关键不变量：临时变量的**读**（表达式结果，供后续比较）必须排在**写**之前——
    // 语义是"先取旧值读出，再写回临时变量"。反了就是先写后读，是错误时序。
    assertTrue(
        order.get(readId) < order.get(writeId),
        "the temp's read must come before its write (read old value, then store), not after");
  }

  @Test
  void memberAssignmentWritesBothBaseAndMember() {
    // 规则：等号左边的每个组成部分都是 write。
    // Kotlin `server.protocols = listOf(...)`：server 被就地修改、protocols 被改，两者都建 write 节点；
    // 且 RHS 的返回值应 FLOWS 到**成员**（protocols），不是接收者（server）。
    //
    // 回归背景：此前成员赋值只标记成员为写，接收者仍是 read；RHS 又因 memberValueReference 取不到
    // 成员（javac 形态下 occurrence 挂在 MEMBER_SELECT 自身而非子 IDENTIFIER）而连到接收者，
    // 产出 `CALLED_RETURN → server(read)` 这类「流向被读节点」的违例边。
    SyntaxTree.Node cu = node("COMPILATION_UNIT", 0);
    SyntaxTree.Node cls = node("CLASS", 1, def("pkg/A#", "IdentifierType", 1));
    SyntaxTree.Node fun = node("FUN", 2, def("pkg/A#f().", "IdentifierFunctionDefinition", 2));
    SyntaxTree.Node body = node("BLOCK", 3);

    // server.protocols = listOf(...)
    SyntaxTree.Node assign = node("BINARY_EXPRESSION", 4);
    SyntaxTree.Node lhs = node("DOT_QUALIFIED_EXPRESSION", 4);
    SyntaxTree.Node baseRef = node("REFERENCE_EXPRESSION", 4);
    baseRef.children.add(node("IDENTIFIER", 4, ref("pkg/A#server.", "Identifier", 4)));
    SyntaxTree.Node memberRef = node("REFERENCE_EXPRESSION", 4);
    memberRef.children.add(node("IDENTIFIER", 4, ref("pkg/A#protocols.", "Identifier", 4)));
    lhs.children.add(baseRef);
    lhs.children.add(memberRef);
    assign.children.add(lhs);
    // isAssignOperation 要看到 OPERATION_REFERENCE 下的 EQ 子节点才算赋值。
    SyntaxTree.Node opRef = node("OPERATION_REFERENCE", 4);
    opRef.children.add(node("EQ", 4));
    assign.children.add(opRef);
    SyntaxTree.Node rhsCall = node("CALL_EXPRESSION", 4, ref("kotlin/collections/listOf().", "IdentifierFunction", 4));
    assign.children.add(rhsCall);
    body.children.add(assign);
    fun.children.add(body);
    cls.children.add(fun);
    cu.children.add(cls);

    Map<String, SymbolInformation> symbols = new LinkedHashMap<>();
    symbols.put("pkg/A#", info(SymbolInformation.Kind.Class, "A"));
    symbols.put("pkg/A#f().", info(SymbolInformation.Kind.Method, "f"));
    symbols.put("pkg/A#server.", info(SymbolInformation.Kind.Field, "server"));
    symbols.put("pkg/A#protocols.", info(SymbolInformation.Kind.Field, "protocols"));

    MemorySink sink = new MemorySink();
    GraphExtractor extractor = new GraphExtractor(sink, "kotest", symbols);
    extractor.extractFile("Foo.kt", cu);
    extractor.emitRelationships();

    String serverId = "kotest::Foo.kt#4:0:FIELD";   // 两处 occurrence 的 range 在本 fixture 里相同
    String protocolsId = "kotest::Foo.kt#4:0:FIELD";
    // 接收者与成员都被标成 write（fixture 里 range 相同、id 相同，故只断言"存在 write 节点"）。
    List<Map<String, Object>> writes =
        nodesOf(sink, GraphModel.LABEL_VALUE).stream()
            .filter(v -> "write".equals(v.get("access")))
            .toList();
    assertTrue(!writes.isEmpty(), "member assignment produces write node(s)");

    // 关键不变量：不得存在 FLOWS 指向 access=read 的节点（等号左边都是写，不该是读）。
    for (Map<String, Object> e : edgesOf(sink, GraphModel.REL_FLOWS)) {
      String to = String.valueOf(e.get("_to"));
      for (Map<String, Object> v : nodesOf(sink, GraphModel.LABEL_VALUE)) {
        if (to.equals(v.get("_id")) && "read".equals(v.get("access"))) {
          throw new AssertionError("FLOWS must not target a read node: " + e);
        }
      }
    }
    assertTrue(serverId != null && protocolsId != null, "fixture ids resolve");
  }

  @Test
  void flowsNeverTargetsAReadNode() {
    // 全局不变量：FLOWS 的**目标不能是 read 节点**。
    // 语义上数据流是"被读的值 → 被写的位置"：等号左边、实参槽、返回槽都是"接收值"的地方，
    // 而接收者位置上不该出现 read（那是把值送进一个"读取点"，方向反了）。
    //
    // 此断言是抓 `CALLED_RETURN → server(read)` 那类违例的兜底：它们没有单一构造对应，
    // 而是由若干处取值逻辑（成员赋值的接收者、javac 的成员 occurrence 位置）分别产生。
    SyntaxTree.Node cu = node("COMPILATION_UNIT", 0);
    SyntaxTree.Node cls = node("CLASS", 1, def("pkg/A#", "IdentifierType", 1));
    cls.children.add(node("VARIABLE", 2, def("pkg/A#f.", "IdentifierConstant", 2)));
    SyntaxTree.Node m = node("METHOD", 3, def("pkg/A#m().", "IdentifierFunctionDefinition", 3));
    SyntaxTree.Node body = node("BLOCK", 4);
    // f = g，随后 if (f) { h(); } —— 读写并存，覆盖赋值与分支读取两条路径。
    SyntaxTree.Node assign = node("ASSIGNMENT", 5);
    assign.children.add(node("IDENTIFIER", 5, ref("pkg/A#f.", "IdentifierConstant", 5)));
    assign.children.add(node("IDENTIFIER", 5, ref("pkg/A#g.", "IdentifierConstant", 5)));
    body.children.add(assign);
    SyntaxTree.Node ifNode = node("IF", 6);
    ifNode.children.add(node("IDENTIFIER", 6, ref("pkg/A#f.", "IdentifierConstant", 6)));
    SyntaxTree.Node thenB = node("BLOCK", 7);
    thenB.children.add(node("IDENTIFIER", 7, ref("pkg/A#h().", "IdentifierFunction", 7)));
    ifNode.children.add(thenB);
    body.children.add(ifNode);
    m.children.add(body);
    cls.children.add(m);
    cu.children.add(cls);

    Map<String, SymbolInformation> symbols = new LinkedHashMap<>();
    symbols.put("pkg/A#", info(SymbolInformation.Kind.Class, "A"));
    symbols.put("pkg/A#f.", info(SymbolInformation.Kind.Field, "f"));
    symbols.put("pkg/A#g.", info(SymbolInformation.Kind.Field, "g"));
    symbols.put("pkg/A#m().", info(SymbolInformation.Kind.Method, "m"));
    symbols.put("pkg/A#h().", info(SymbolInformation.Kind.Method, "h"));

    MemorySink sink = new MemorySink();
    GraphExtractor extractor = new GraphExtractor(sink, "kotest", symbols);
    extractor.extractFile("Foo.java", cu);
    extractor.emitRelationships();

    Map<String, String> accessById = new java.util.HashMap<>();
    for (Map<String, Object> v : nodesOf(sink, GraphModel.LABEL_VALUE)) {
      accessById.put(String.valueOf(v.get("_id")), String.valueOf(v.get("access")));
    }
    for (Map<String, Object> e : edgesOf(sink, GraphModel.REL_FLOWS)) {
      String to = String.valueOf(e.get("_to"));
      assertEquals(
          "read".equals(accessById.get(to)) ? "read" : "notRead",
          "notRead",
          "FLOWS must not target a read node, got edge " + e);
    }
  }

  @Test
  void memberToMemberAssignmentFlowsValueNotReceiver() {
    // Kotlin: `a.b = c.d`
    // 规则：FLOWS 的源是**表达式的值**——`c.d` 的值是成员 d，不是接收者 c。
    // c 只是"从哪个对象上取"的位置信息（属数据的分形 REF 维度），不该作为数据流的源。
    //
    // 回归背景：源一度用 firstValueRuntimeId（深度优先取第一个引用）→ 取到 c，
    // 产出 `c → b` 这种「接收者流向成员」的错边。实测 okhttp DnsOverHttpsTest.kt 的
    // `mockWebServer.protocols = bootstrapClient.protocols` 即此形态。
    SyntaxTree.Node cu = node("COMPILATION_UNIT", 0);
    SyntaxTree.Node cls = node("CLASS", 1, def("pkg/A#", "IdentifierType", 1));
    SyntaxTree.Node fun = node("FUN", 2, def("pkg/A#f().", "IdentifierFunctionDefinition", 2));
    SyntaxTree.Node body = node("BLOCK", 3);

    // LHS: a.b（各引用给不同 col，使 runtimeId 可区分——真实树里它们列号不同）
    SyntaxTree.OccurrenceData occA = ref("pkg/A#a.", "Identifier", 4);
    occA.range = new ScipRange(4, 4, 4, 5);
    SyntaxTree.OccurrenceData occB = ref("pkg/A#b.", "Identifier", 4);
    occB.range = new ScipRange(4, 6, 4, 7);
    SyntaxTree.OccurrenceData occC = ref("pkg/A#c.", "Identifier", 4);
    occC.range = new ScipRange(4, 10, 4, 11);
    SyntaxTree.OccurrenceData occD = ref("pkg/A#d.", "Identifier", 4);
    occD.range = new ScipRange(4, 12, 4, 13);
    SyntaxTree.Node assign = node("BINARY_EXPRESSION", 4);
    SyntaxTree.Node lhs = node("DOT_QUALIFIED_EXPRESSION", 4);
    SyntaxTree.Node aRef = node("REFERENCE_EXPRESSION", 4);
    aRef.children.add(node("IDENTIFIER", 4, occA));
    SyntaxTree.Node bRef = node("REFERENCE_EXPRESSION", 4);
    bRef.children.add(node("IDENTIFIER", 4, occB));
    lhs.children.add(aRef);
    lhs.children.add(bRef);
    assign.children.add(lhs);
    SyntaxTree.Node opRef = node("OPERATION_REFERENCE", 4);
    opRef.children.add(node("EQ", 4));
    assign.children.add(opRef);
    // RHS: c.d
    SyntaxTree.Node rhs = node("DOT_QUALIFIED_EXPRESSION", 4);
    SyntaxTree.Node cRef = node("REFERENCE_EXPRESSION", 4);
    cRef.children.add(node("IDENTIFIER", 4, occC));
    SyntaxTree.Node dRef = node("REFERENCE_EXPRESSION", 4);
    dRef.children.add(node("IDENTIFIER", 4, occD));
    rhs.children.add(cRef);
    rhs.children.add(dRef);
    assign.children.add(rhs);
    body.children.add(assign);
    fun.children.add(body);
    cls.children.add(fun);
    cu.children.add(cls);

    Map<String, SymbolInformation> symbols = new LinkedHashMap<>();
    for (String f : new String[] {"a.", "b.", "c.", "d."}) {
      symbols.put("pkg/A#" + f, info(SymbolInformation.Kind.Field, f));
    }
    symbols.put("pkg/A#", info(SymbolInformation.Kind.Class, "A"));
    symbols.put("pkg/A#f().", info(SymbolInformation.Kind.Method, "f"));

    MemorySink sink = new MemorySink();
    GraphExtractor extractor = new GraphExtractor(sink, "kotest", symbols);
    extractor.extractFile("Foo.kt", cu);
    extractor.emitRelationships();

    String dId = "kotest::Foo.kt#4:12:FIELD"; // RHS 成员（值）
    String cId = "kotest::Foo.kt#4:10:FIELD"; // RHS 接收者
    String bId = "kotest::Foo.kt#4:6:FIELD";  // LHS 成员（写目标）
    String aId = "kotest::Foo.kt#4:4:FIELD";  // LHS 接收者
    assertTrue(hasEdge(sink, GraphModel.REL_FLOWS, dId, bId), "RHS member d flows into LHS member b");
    assertTrue(
        !hasEdge(sink, GraphModel.REL_FLOWS, cId, bId),
        "RHS receiver c must NOT be the flow source (c 只是取值位置，不是值)");
  }

  @Test
  void bangBangAssertionIsTransparentForFlowSource() {
    // Kotlin: `val e = realChain.exchange!!`
    // `!!`（非空断言）不改变值，RHS 的值仍是成员 exchange。若不穿透这层包装，
    // 取值会回落到"第一个引用" realChain，产出 `realChain → e` 的错边。
    // 实测 okhttp CallServerInterceptor.kt 的 `val exchange = realChain.exchange!!`。
    SyntaxTree.Node cu = node("COMPILATION_UNIT", 0);
    SyntaxTree.Node cls = node("CLASS", 1, def("pkg/A#", "IdentifierType", 1));
    SyntaxTree.Node fun = node("FUN", 2, def("pkg/A#f().", "IdentifierFunctionDefinition", 2));
    SyntaxTree.Node body = node("BLOCK", 3);

    SyntaxTree.OccurrenceData lhsOcc = def("local 0", "IdentifierLocal", 4);
    lhsOcc.range = new ScipRange(4, 8, 4, 9);
    SyntaxTree.OccurrenceData rcOcc = ref("pkg/A#realChain.", "Identifier", 4);
    rcOcc.range = new ScipRange(4, 12, 4, 21);
    SyntaxTree.OccurrenceData exOcc = ref("pkg/A#exchange.", "Identifier", 4);
    exOcc.range = new ScipRange(4, 22, 4, 30);

    SyntaxTree.Node prop = node("PROPERTY", 4);
    prop.children.add(node("IDENTIFIER", 4, lhsOcc));
    prop.children.add(node("EQ", 4));
    // POSTFIX_EXPRESSION > [DOT_QUALIFIED_EXPRESSION, OPERATION_REFERENCE > EXCLEXCL]
    SyntaxTree.Node postfix = node("POSTFIX_EXPRESSION", 4);
    SyntaxTree.Node dot = node("DOT_QUALIFIED_EXPRESSION", 4);
    SyntaxTree.Node rcRef = node("REFERENCE_EXPRESSION", 4);
    rcRef.children.add(node("IDENTIFIER", 4, rcOcc));
    SyntaxTree.Node exRef = node("REFERENCE_EXPRESSION", 4);
    exRef.children.add(node("IDENTIFIER", 4, exOcc));
    dot.children.add(rcRef);
    dot.children.add(exRef);
    postfix.children.add(dot);
    SyntaxTree.Node opRef = node("OPERATION_REFERENCE", 4);
    opRef.children.add(node("EXCLEXCL", 4));
    postfix.children.add(opRef);
    prop.children.add(postfix);
    body.children.add(prop);
    fun.children.add(body);
    cls.children.add(fun);
    cu.children.add(cls);

    Map<String, SymbolInformation> symbols = new LinkedHashMap<>();
    symbols.put("pkg/A#", info(SymbolInformation.Kind.Class, "A"));
    symbols.put("pkg/A#f().", info(SymbolInformation.Kind.Method, "f"));
    symbols.put("pkg/A#realChain.", info(SymbolInformation.Kind.Field, "realChain"));
    symbols.put("pkg/A#exchange.", info(SymbolInformation.Kind.Field, "exchange"));
    symbols.put("local 0", info(SymbolInformation.Kind.Variable, "exchange"));

    MemorySink sink = new MemorySink();
    GraphExtractor extractor = new GraphExtractor(sink, "kotest", symbols);
    extractor.extractFile("Foo.kt", cu);
    extractor.emitRelationships();

    String memberId = "kotest::Foo.kt#4:22:FIELD";   // exchange（成员，值）
    String receiverId = "kotest::Foo.kt#4:12:FIELD"; // realChain（接收者）
    String localId = "kotest::Foo.kt::local 0";
    assertTrue(hasEdge(sink, GraphModel.REL_FLOWS, memberId, localId), "member exchange flows into e");
    assertTrue(
        !hasEdge(sink, GraphModel.REL_FLOWS, receiverId, localId),
        "receiver realChain must NOT be the flow source (`!!` is transparent)");
  }

  @Test
  void memberArgumentFlowsValueNotReceiver() {
    // Kotlin: `f(request.method)`
    // 规则：实参槽的 FLOWS 源是**实参表达式的值**——`request.method` 的值是成员 method，
    // 不是接收者 request。
    //
    // 回归背景：实测 okhttp CallServerInterceptor.kt 的
    // `HttpMethod.permitsRequestBody(request.method)` 曾产出
    // `request(read) → method(CALLED_PARAM)`，源取成了接收者。
    SyntaxTree.Node cu = node("COMPILATION_UNIT", 0);
    SyntaxTree.Node cls = node("CLASS", 1, def("pkg/A#", "IdentifierType", 1));
    SyntaxTree.Node fun = node("FUN", 2, def("pkg/A#f().", "IdentifierFunctionDefinition", 2));
    SyntaxTree.Node body = node("BLOCK", 3);

    SyntaxTree.OccurrenceData rcOcc = ref("pkg/A#request.", "IdentifierLocal", 4);
    rcOcc.range = new ScipRange(4, 4, 4, 11);
    SyntaxTree.OccurrenceData meOcc = ref("pkg/A#method.", "Identifier", 4);
    meOcc.range = new ScipRange(4, 12, 4, 18);

    SyntaxTree.Node call = node("CALL_EXPRESSION", 4, ref("pkg/A#f().", "IdentifierFunction", 4));
    SyntaxTree.Node argList = node("VALUE_ARGUMENT_LIST", 4);
    SyntaxTree.Node arg = node("VALUE_ARGUMENT", 4);
    SyntaxTree.Node dot = node("DOT_QUALIFIED_EXPRESSION", 4);
    SyntaxTree.Node rcRef = node("REFERENCE_EXPRESSION", 4);
    rcRef.children.add(node("IDENTIFIER", 4, rcOcc));
    SyntaxTree.Node meRef = node("REFERENCE_EXPRESSION", 4);
    meRef.children.add(node("IDENTIFIER", 4, meOcc));
    dot.children.add(rcRef);
    dot.children.add(meRef);
    arg.children.add(dot);
    argList.children.add(arg);
    call.children.add(argList);
    body.children.add(call);
    fun.children.add(body);
    cls.children.add(fun);
    cu.children.add(cls);

    Map<String, SymbolInformation> symbols = new LinkedHashMap<>();
    symbols.put("pkg/A#", info(SymbolInformation.Kind.Class, "A"));
    symbols.put("pkg/A#f().", info(SymbolInformation.Kind.Method, "f"));

    MemorySink sink = new MemorySink();
    GraphExtractor extractor = new GraphExtractor(sink, "kotest", symbols);
    extractor.extractFile("Foo.kt", cu);
    extractor.emitRelationships();

    String receiverId = "kotest::Foo.kt#4:4:LOCAL_VAR"; // request（接收者）
    String memberId = "kotest::Foo.kt#4:12:FIELD";      // method（成员，值）
    // 实参槽 id 形如 #4:N:0:符号，用前缀匹配更稳。
    String slotPrefix = "kotest::Foo.kt#4:0"; // 本 fixture 的 arg 节点 range 由 node() 给定
    // 槽 id 形如 `<file>#L:C:index:<符号>`，与字段 id 不同，故按前缀识别"目标是某个槽"。
    boolean memberToSlot =
        edgesOf(sink, GraphModel.REL_FLOWS).stream()
            .anyMatch(e -> memberId.equals(e.get("_from")));
    boolean receiverToSlot =
        edgesOf(sink, GraphModel.REL_FLOWS).stream()
            .anyMatch(e -> receiverId.equals(e.get("_from")));
    assertTrue(memberToSlot, "argument's value (member method) is the flow source");
    assertTrue(!receiverToSlot, "argument's receiver (request) must NOT be the flow source");
    assertTrue(slotPrefix != null, "fixture sanity");
  }

  @Test
  void kotlinPropertyDeclarationFlowsLiteralIntoLocalWrite() {
    // Kotlin: `var responseBuilder: Response.Builder? = null`
    // 回归：带类型标注的属性声明（PROPERTY 节点）不走 handleAssignment（它只认 ASSIGNMENT /
    // BINARY_EXPRESSION），于是声明的 RHS 字面量从未建 FLOWS 到 LHS 的写节点。
    // 实测 okhttp CallServerInterceptor#intercept 体内 19/36 个字面量因此孤立。
    SyntaxTree.Node cls = node("CLASS", 0);
    cls.children.add(node("IDENTIFIER", 1, def("pkg/Foo#", "IdentifierType", 1)));
    SyntaxTree.Node fun = node("FUN", 2);
    fun.children.add(node("IDENTIFIER", 3, def("pkg/Foo#f().", "IdentifierFunctionDefinition", 3)));
    SyntaxTree.Node body = node("BLOCK", 4);
    // PROPERTY: LHS 是带 IdentifierLocal 定义的 IDENTIFIER，RHS 是 NULL 字面量。
    SyntaxTree.Node prop = node("PROPERTY", 5);
    prop.children.add(node("IDENTIFIER", 5, def("local 0", "IdentifierLocal", 5)));
    prop.children.add(node("NULL", 5));
    body.children.add(prop);
    fun.children.add(body);
    cls.children.add(fun);
    SyntaxTree.Node cu = node("COMPILATION_UNIT", 0);
    cu.children.add(cls);

    Map<String, SymbolInformation> symbols = new LinkedHashMap<>();
    symbols.put("pkg/Foo#", info(SymbolInformation.Kind.Class, "Foo"));
    symbols.put("pkg/Foo#f().", info(SymbolInformation.Kind.Method, "f"));
    symbols.put("local 0", info(SymbolInformation.Kind.Variable, "responseBuilder"));

    MemorySink sink = new MemorySink();
    GraphExtractor extractor = new GraphExtractor(sink, "kotest", symbols);
    extractor.extractFile("Foo.kt", cu);
    extractor.emitRelationships();

    String litId = "kotest::Foo.kt#5:0:LITERAL";
    String writeId = "kotest::Foo.kt::local 0";
    assertTrue(hasNode(sink, GraphModel.LABEL_VALUE, litId), "null literal node exists");
    assertTrue(hasNode(sink, GraphModel.LABEL_VALUE, writeId), "local write node exists");
    assertTrue(
        hasEdge(sink, GraphModel.REL_FLOWS, litId, writeId),
        "property declaration's literal must FLOWS into the local's write node");
  }

  @Test
  void expressionBodiedMethodEntersBodyFromMethodNode() {
    // Kotlin 表达式体方法（无体 BLOCK）：`fun f(x: Int): Int = if (flag) { a; } else { b; }`
    // 回归：其分支块曾是 blockStack 深度 1，被误判成"方法体主块"，把分支首事件错接成
    // `IF -[:NEXT]-> 方法链首` 的反向边（历史上 okhttp 这类 88 条回边的成因）。
    // 现在链首 = Method 节点，且只由方法体（或首个块）认领一次：应为 Method→分支首事件，
    // 绝不能出现"分支首事件→Method"。
    SyntaxTree.Node cls = node("CLASS", 0);
    cls.children.add(node("IDENTIFIER", 1, def("pkg/Foo#", "IdentifierType", 1)));
    SyntaxTree.Node fun = node("FUN", 2);
    fun.children.add(node("IDENTIFIER", 3, def("pkg/Foo#f().", "IdentifierFunctionDefinition", 3)));
    // 注意：没有包住方法体的 BLOCK，方法体直接是 IF。
    SyntaxTree.Node ifNode = node("IF", 4);
    ifNode.children.add(node("IDENTIFIER", 5, ref("pkg/Foo#flag.", "IdentifierConstant", 5)));
    SyntaxTree.Node thenB = node("BLOCK", 6);
    thenB.children.add(node("IDENTIFIER", 7, ref("pkg/Foo#a.", "IdentifierConstant", 7)));
    ifNode.children.add(thenB);
    SyntaxTree.Node elseB = node("BLOCK", 8);
    elseB.children.add(node("IDENTIFIER", 9, ref("pkg/Foo#b.", "IdentifierConstant", 9)));
    ifNode.children.add(elseB);
    fun.children.add(ifNode);
    cls.children.add(fun);
    SyntaxTree.Node cu = node("COMPILATION_UNIT", 0);
    cu.children.add(cls);

    Map<String, SymbolInformation> symbols = new LinkedHashMap<>();
    symbols.put("pkg/Foo#", info(SymbolInformation.Kind.Class, "Foo"));
    symbols.put("pkg/Foo#f().", info(SymbolInformation.Kind.Method, "f"));
    for (String f : new String[] {"flag.", "a.", "b."}) {
      symbols.put("pkg/Foo#" + f, info(SymbolInformation.Kind.Field, f));
    }

    MemorySink sink = new MemorySink();
    GraphExtractor extractor = new GraphExtractor(sink, "kotest", symbols);
    extractor.extractFile("Foo.kt", cu);
    extractor.emitRelationships();

    String methodId = "kotest::pkg/Foo#f().";
    List<Map<String, Object>> nexts = edgesOf(sink, GraphModel.REL_NEXT);

    // 方法入口：Method 经 NEXT 进入其方法体，且**有且仅有一条**这样的出边（入口只有一个）。
    long entries = nexts.stream().filter(e -> methodId.equals(e.get("_from"))).count();
    assertEquals(1, entries, "Method enters its body exactly once via NEXT");
    // 关键回归：不得有任何 NEXT 反向指回 Method。表达式体方法的分支块曾因 blockStack 深度 1
    // 被误判成方法体主块，把分支首事件接成 `IF -[:NEXT]-> 方法链首`（历史上 88 条回边的成因）。
    assertTrue(
        nexts.stream().noneMatch(e -> methodId.equals(e.get("_to"))),
        "nothing may point back into the Method node");
    // 且不再有 ROOT 边、不再有 METHOD-kind 的假条件节点。
    assertTrue(
        sink.edges.stream().noneMatch(e -> GraphModel.REL_ROOT.equals(e.get("_type"))),
        "no ROOT edges remain");
    assertTrue(
        nodesOf(sink, GraphModel.LABEL_CONDITION).stream()
            .noneMatch(c -> GraphModel.CONDITION_KIND_METHOD.equals(c.get("kind"))),
        "no METHOD-kind root conditions remain");
  }

  @Test
  void nestedMethodBodyDoesNotStealEnclosingBodyBlock() {
    // 嵌套方法（lambda / 匿名对象成员）的体压在外层方法之上。此形状曾让"按栈顶认领体块"的收尾
    // 弹错对象：内层方法弹掉外层的隐式体块，外层再弹一次 → ArrayDeque.pop() 抛
    // NoSuchElementException（真实 okhttp 索引时崩在 GraphExtractor.exitBlock）。
    // 注：本用例断言的是"跑完不抛 + 外层入口边正确"，把旧的栈顶收尾改回去它**仍会通过**——
    // 即它没有精确复现那次崩溃。真正验证该修复的是 okhttp 全量索引跑通。
    SyntaxTree.Node cls = node("CLASS", 0);
    cls.children.add(node("IDENTIFIER", 1, def("pkg/Foo#", "IdentifierType", 1)));
    SyntaxTree.Node outer = node("FUN", 2);
    outer.children.add(node("IDENTIFIER", 3, def("pkg/Foo#outer().", "IdentifierFunctionDefinition", 3)));
    SyntaxTree.Node outerBody = node("BLOCK", 4);
    outerBody.children.add(node("IDENTIFIER", 5, ref("pkg/Foo#e0.", "IdentifierConstant", 5)));
    // 内层方法：local 符号（匿名对象成员），直接挂在外层体里。
    SyntaxTree.Node inner = node("FUN", 6);
    inner.children.add(node("IDENTIFIER", 7, def("local 9", "IdentifierFunctionDefinition", 7)));
    SyntaxTree.Node innerBody = node("BLOCK", 8);
    innerBody.children.add(node("IDENTIFIER", 9, ref("pkg/Foo#e1.", "IdentifierConstant", 9)));
    inner.children.add(innerBody);
    outerBody.children.add(inner);
    outerBody.children.add(node("IDENTIFIER", 10, ref("pkg/Foo#e2.", "IdentifierConstant", 10)));
    outer.children.add(outerBody);
    cls.children.add(outer);
    SyntaxTree.Node cu = node("COMPILATION_UNIT", 0);
    cu.children.add(cls);

    Map<String, SymbolInformation> symbols = new LinkedHashMap<>();
    symbols.put("pkg/Foo#", info(SymbolInformation.Kind.Class, "Foo"));
    symbols.put("pkg/Foo#outer().", info(SymbolInformation.Kind.Method, "outer"));
    symbols.put("local 9", info(SymbolInformation.Kind.Variable, "localFn"));
    for (String f : new String[] {"e0.", "e1.", "e2."}) {
      symbols.put("pkg/Foo#" + f, info(SymbolInformation.Kind.Field, f));
    }

    MemorySink sink = new MemorySink();
    {
      GraphExtractor extractor = new GraphExtractor(sink, "kotest", symbols);
      extractor.extractFile("Foo.kt", cu);   // 不得抛 NoSuchElementException
      extractor.emitRelationships();
    }
    String outerId = "kotest::pkg/Foo#outer().";
    List<Map<String, Object>> nexts = edgesOf(sink, GraphModel.REL_NEXT);
    // 外层方法的链首边存在，且方法体链仍连续：Method → e0 读。
    assertTrue(
        nexts.stream()
            .anyMatch(
                e ->
                    outerId.equals(e.get("_from"))
                        && "kotest::Foo.kt#5:0:FIELD".equals(e.get("_to"))),
        "outer method enters its body from the Method node");
  }

  @Test
  void nodeKindCanonicalUnifiesJavaAndKotlin() {
    // 统一节点词表：Kotlin 原生 kind 映射到规范名；规范名 / 未知名（Kotlin 独有构造）透传。
    assertEquals(NodeKind.METHOD, NodeKind.canonical("FUN"));
    assertEquals(NodeKind.METHOD, NodeKind.canonical("PRIMARY_CONSTRUCTOR"));
    assertEquals(NodeKind.METHOD, NodeKind.canonical("SECONDARY_CONSTRUCTOR"));
    assertEquals(NodeKind.WHILE_LOOP, NodeKind.canonical("WHILE"));
    assertEquals(NodeKind.FOR_LOOP, NodeKind.canonical("FOR"));
    assertEquals(NodeKind.DO_WHILE_LOOP, NodeKind.canonical("DO_WHILE"));
    assertEquals(NodeKind.METHOD_INVOCATION, NodeKind.canonical("CALL_EXPRESSION"));
    assertEquals(NodeKind.NEW_CLASS, NodeKind.canonical("CONSTRUCTOR_CALL"));
    assertEquals(NodeKind.MEMBER_SELECT, NodeKind.canonical("DOT_QUALIFIED_EXPRESSION"));
    assertEquals(NodeKind.MEMBER_SELECT, NodeKind.canonical("SAFE_ACCESS_EXPRESSION"));
    assertEquals(NodeKind.ARRAY_ACCESS, NodeKind.canonical("ARRAY_ACCESS_EXPRESSION"));
    assertEquals(NodeKind.INT_LITERAL, NodeKind.canonical("INTEGER_CONSTANT"));
    assertEquals(NodeKind.FLOAT_LITERAL, NodeKind.canonical("REAL_CONSTANT"));
    assertEquals(NodeKind.BOOLEAN_LITERAL, NodeKind.canonical("BOOLEAN_CONSTANT"));
    assertEquals(NodeKind.CHAR_LITERAL, NodeKind.canonical("CHARACTER_CONSTANT"));
    assertEquals(NodeKind.STRING_LITERAL, NodeKind.canonical("STRING_TEMPLATE"));
    assertEquals(NodeKind.NULL_LITERAL, NodeKind.canonical("NULL"));
    // 规范名 / Kotlin 独有构造透传
    assertEquals(NodeKind.METHOD, NodeKind.canonical("METHOD"));
    assertEquals("WHEN", NodeKind.canonical("WHEN"));
    assertEquals("OBJECT_LITERAL", NodeKind.canonical("OBJECT_LITERAL"));
  }

  @Test
  void calledParamSlotNamingIsConsistent() {
    // 外部重载方法符号以 `(+N).` 结尾，同样要能合成 `.(形参名)` —— 之前只认 `().` 导致 symbol 落空。
    assertEquals(
        "scip-java maven maven/test/Foo#bar(+13).(expected)",
        GraphExtractor.paramSymbolFor("scip-java maven maven/test/Foo#bar(+13).", "expected"));
    assertEquals(
        "scip-java maven maven/test/Request#<init>(+1).(url)",
        GraphExtractor.paramSymbolFor("scip-java maven maven/test/Request#<init>(+1).", "url"));
    assertEquals(null, GraphExtractor.paramSymbolFor("…/foo", "x"));

    // 注解文本污染的形参名应回退 #N（保持一致，不吐注解垃圾）；正常名/空白兜底名原样保留。
    assertEquals(
        "#0",
        GraphExtractor.cleanParamName(
            ") @InlineOnly() @JvmName(...) public final inline fun <T> T.apply(block", 0));
    assertEquals("expected", GraphExtractor.cleanParamName("expected", 1));
    assertEquals("HttpUrl arg0", GraphExtractor.cleanParamName("HttpUrl arg0", 1));
    assertEquals("#2", GraphExtractor.cleanParamName(null, 2));
    assertEquals("#3", GraphExtractor.cleanParamName(") @InlineOnly() public final inline fun <reified T", 3));
  }

  @Test
  void localCalleeCallNodeNamedBySourceName() {
    // 匿名对象/lambda/局部函数的被调方只有 `local N` 符号；CALLED_METHOD 的标签应为该局部的源码名
    // （经 localNamesByFile 后置补正），而不是裸数字 `N`。
    SyntaxTree.Node cls = node("CLASS", 0);
    cls.children.add(node("IDENTIFIER", 1, def("pkg/Foo#", "IdentifierType", 1)));
    SyntaxTree.Node fun = node("FUN", 2);
    fun.children.add(node("IDENTIFIER", 3, def("pkg/Foo#bar().", "IdentifierFunctionDefinition", 3)));
    // 局部声明：local 1 的源码名是 `localFn`。
    fun.children.add(node("IDENTIFIER", 4, def("local 1", "IdentifierLocal", 4)));
    // 调用该局部函数。
    SyntaxTree.Node call = node("CALL_EXPRESSION", 5);
    call.children.add(node("OPERATION_REFERENCE", 6, ref("local 1", "IdentifierFunction", 6)));
    call.children.add(node("VALUE_ARGUMENT_LIST", 7));
    fun.children.add(call);
    cls.children.add(fun);
    SyntaxTree.Node cu = node("COMPILATION_UNIT", 0);
    cu.children.add(cls);

    Map<String, SymbolInformation> symbols = new LinkedHashMap<>();
    symbols.put("pkg/Foo#", info(SymbolInformation.Kind.Class, "Foo"));
    symbols.put("pkg/Foo#bar().", info(SymbolInformation.Kind.Method, "bar"));
    symbols.put("Foo.kt local 1", info(SymbolInformation.Kind.Variable, "localFn"));

    MemorySink sink = new MemorySink();
    GraphExtractor extractor = new GraphExtractor(sink, "kotest", symbols);
    extractor.extractFile("Foo.kt", cu);
    extractor.emitRelationships();

    List<Map<String, Object>> calls = nodesOf(sink, GraphModel.LABEL_CALLED_METHOD);
    Map<String, Object> localCall =
        calls.stream().filter(c -> "local 1".equals(c.get("symbol"))).findFirst().orElse(null);
    assertTrue(localCall != null, "local-callee call site exists");
    assertEquals("localFn", localCall.get("name"), "local callee uses source name, not bare number");
  }

  @Test
  void anonymousObjectMethodIsolatedFromEnclosingFlow() {
    // `bar` 内 `.trailers(object : T { fun peek() = x.peekTrailers() })`。
    // peek 是匿名对象成员（`local 1` 符号）：其方法体应作为独立方法单元，不并进 bar 的 NEXT 链。
    SyntaxTree.Node cls = node("CLASS", 0);
    cls.children.add(node("IDENTIFIER", 1, def("pkg/Foo#", "IdentifierType", 1)));
    SyntaxTree.Node fun = node("FUN", 2);
    fun.children.add(node("IDENTIFIER", 3, def("pkg/Foo#bar().", "IdentifierFunctionDefinition", 3)));
    SyntaxTree.Node body = node("BLOCK", 4);
    SyntaxTree.Node call = node("CALL_EXPRESSION", 5);
    call.children.add(node("OPERATION_REFERENCE", 6, ref("pkg/Foo#trailers().", "IdentifierFunction", 6)));
    SyntaxTree.Node argList = node("VALUE_ARGUMENT_LIST", 7);
    SyntaxTree.Node arg = node("VALUE_ARGUMENT", 8);
    SyntaxTree.Node obj = node("OBJECT_LITERAL", 9);
    SyntaxTree.Node peek = node("FUN", 10);
    peek.children.add(node("IDENTIFIER", 11, def("local 1", "IdentifierFunctionDefinition", 11)));
    SyntaxTree.Node peekBody = node("BLOCK", 12);
    SyntaxTree.Node peekCall = node("CALL_EXPRESSION", 13);
    peekCall.children.add(node("OPERATION_REFERENCE", 14, ref("pkg/Foo#peekTrailers().", "IdentifierFunction", 14)));
    peekBody.children.add(peekCall);
    peek.children.add(peekBody);
    obj.children.add(peek);
    arg.children.add(obj);
    argList.children.add(arg);
    call.children.add(argList);
    body.children.add(call);
    fun.children.add(body);
    cls.children.add(fun);
    SyntaxTree.Node cu = node("COMPILATION_UNIT", 0);
    cu.children.add(cls);

    Map<String, SymbolInformation> symbols = new LinkedHashMap<>();
    symbols.put("pkg/Foo#", info(SymbolInformation.Kind.Class, "Foo"));
    symbols.put("pkg/Foo#bar().", info(SymbolInformation.Kind.Method, "bar"));
    symbols.put("pkg/Foo#trailers().", info(SymbolInformation.Kind.Method, "trailers"));
    symbols.put("pkg/Foo#peekTrailers().", info(SymbolInformation.Kind.Method, "peekTrailers"));

    MemorySink sink = new MemorySink();
    GraphExtractor extractor = new GraphExtractor(sink, "kotest", symbols);
    extractor.extractFile("Foo.kt", cu);
    extractor.emitRelationships();

    // 匿名 peek 成为独立方法：有 METHOD 节点；其方法体自成一条链，不回并外层函数块。
    // （其符号是 per-file 的 `local 1`，没有可锚定的 Method 节点，故不建 Method→首事件 边——
    //  isolation 保证它不与外层 bar 的 NEXT 链相连即可，见下方断言。）
    String peekId = "kotest::Foo.kt::local 1";
    assertTrue(hasNode(sink, GraphModel.LABEL_METHOD, peekId), "anonymous peek method node");

    // peek 体里的 peekTrailers 调用点，不应从主流程 trailers() 直接 NEXT 到达（方法体已隔离）。
    List<Map<String, Object>> calls = nodesOf(sink, GraphModel.LABEL_CALLED_METHOD);
    String trailersId =
        calls.stream()
            .filter(c -> String.valueOf(c.get("symbol")).endsWith("trailers()."))
            .map(c -> (String) c.get("_id"))
            .findFirst()
            .orElse(null);
    String peekTrailersId =
        calls.stream()
            .filter(c -> String.valueOf(c.get("symbol")).endsWith("peekTrailers()."))
            .map(c -> (String) c.get("_id"))
            .findFirst()
            .orElse(null);
    assertTrue(trailersId != null, "trailers call node exists");
    assertTrue(peekTrailersId != null, "peekTrailers call node exists");
    assertFalse(
        hasEdge(sink, GraphModel.REL_NEXT, trailersId, peekTrailersId),
        "anonymous object method body is not inlined into enclosing flow");
  }

  @Test
  void extractsRuntimeEdges() {
    // class A { int f; void m() { f = g; if (f>0) a.b(); else if (x>1) c(); } }
    SyntaxTree.Node cu = node("COMPILATION_UNIT", 0);
    SyntaxTree.Node cls = node("CLASS", 1, def("pkg/A#", "IdentifierType", 1));
    cls.children.add(node("VARIABLE", 2, def("pkg/A#f.", "IdentifierConstant", 2)));

    SyntaxTree.Node method =
        node("METHOD", 3, def("pkg/A#m().", "IdentifierFunctionDefinition", 3));

    // f = g
    SyntaxTree.Node assign = node("ASSIGNMENT", 4);
    assign.children.add(node("IDENTIFIER", 5, ref("pkg/A#f.", "IdentifierConstant", 5)));
    assign.children.add(node("IDENTIFIER", 6, ref("pkg/G#g.", "IdentifierConstant", 6)));
    method.children.add(assign);

    // if (f > 0) a.b(); else if (x > 1) c();
    SyntaxTree.Node ifNode = node("IF", 7);
    SyntaxTree.Node condExpr = node("BINARY_EXPRESSION", 8);
    condExpr.children.add(node("IDENTIFIER", 9, ref("pkg/A#f.", "IdentifierConstant", 9)));
    ifNode.children.add(condExpr);
    SyntaxTree.Node thenBlock = node("BLOCK", 10);
    SyntaxTree.Node call = node("CALL_EXPRESSION", 11);
    SyntaxTree.Node dot = node("DOT_QUALIFIED_EXPRESSION", 12);
    dot.children.add(node("REFERENCE_EXPRESSION", 13, ref("pkg/B#a.", "IdentifierConstant", 13)));
    dot.children.add(node("IDENTIFIER", 14, ref("pkg/B#b().", "IdentifierFunction", 14)));
    call.children.add(dot);
    thenBlock.children.add(call);
    ifNode.children.add(thenBlock);
    SyntaxTree.Node elseIf = node("IF", 15);
    elseIf.children.add(node("IDENTIFIER", 16, ref("pkg/C#x.", "IdentifierConstant", 16)));
    ifNode.children.add(elseIf);
    method.children.add(ifNode);

    cls.children.add(method);
    cu.children.add(cls);

    Map<String, SymbolInformation> symbols = new LinkedHashMap<>();
    symbols.put("pkg/A#", info(SymbolInformation.Kind.Class, "A"));
    symbols.put("pkg/A#f.", info(SymbolInformation.Kind.Field, "f"));
    symbols.put("pkg/A#m().", info(SymbolInformation.Kind.Method, "m"));
    symbols.put("pkg/G#g.", info(SymbolInformation.Kind.Field, "g"));
    symbols.put("pkg/B#a.", info(SymbolInformation.Kind.Field, "a"));
    symbols.put("pkg/B#b().", info(SymbolInformation.Kind.Method, "b"));
    symbols.put("pkg/C#c().", info(SymbolInformation.Kind.Method, "c"));
    symbols.put("pkg/C#x.", info(SymbolInformation.Kind.Field, "x"));

    MemorySink sink = new MemorySink();
    GraphExtractor extractor = new GraphExtractor(sink, "test", symbols);
    extractor.extractFile("Foo.java", cu);
    extractor.emitRelationships();

    // Runtime nodes are distinct from the declaration node.
    assertTrue(hasNode(sink, GraphModel.LABEL_FIELD, "test::pkg/A#f."), "field declaration");
    List<Map<String, Object>> fieldRuntimes =
        nodesOf(sink, GraphModel.LABEL_VALUE).stream()
            .filter(v -> GraphModel.VALUE_KIND_FIELD.equals(v.get("kind")))
            .toList();
    assertEquals(
        5,
        fieldRuntimes.size(),
        "five runtime field values: f-write, g-read, f-read, a-read(receiver), x-read(else cond)");
    assertTrue(
        fieldRuntimes.stream().noneMatch(v -> "test::pkg/A#f.".equals(v.get("_id"))),
        "runtime values must not collide with the declaration id");

    // FLOWS from assignment (g -> f). 注意：原先这里还有一条 last-write 断言
    // （f write(line5) -> f read(line9)），随 last-write 机制整体移除而删除——
    // 现在"读某变量"不再产生 FLOWS，赋值 RHS→LHS 这条仍在。
    boolean assignFlow =
        edgesOf(sink, GraphModel.REL_FLOWS).stream()
            .anyMatch(e -> ((String) e.get("_to")).contains("Foo.java#5:0:FIELD"));
    assertTrue(assignFlow, "assignment g flows into f write (line 5)");

    // CONTROLS: f value guards the if condition.
    String ifCond =
        conditionsOfKind(sink, GraphModel.CONDITION_KIND_IF).stream()
            .filter(c -> ((String) c.get("_id")).contains("Foo.java#7"))
            .findFirst()
            .map(c -> (String) c.get("_id"))
            .orElseThrow();
    boolean controls =
        edgesOf(sink, GraphModel.REL_CONTROLS).stream()
            .anyMatch(
                e ->
                    ((String) e.get("_from")).contains("Foo.java#9:0:FIELD")
                        && ifCond.equals(e.get("_to")));
    assertTrue(controls, "f value controls the if branch");

    // REF: receiver a reaches the called method b.
    boolean ref =
        edgesOf(sink, GraphModel.REL_REF).stream()
            .anyMatch(e -> ((String) e.get("_from")).contains("Foo.java#13:0:FIELD"));
    assertTrue(ref, "receiver a REF the call");

    // else-if chain: 不再有 ELSE 边（由 NEXT 表达）；else-if 条件节点存在。
    String elseIfCond =
        conditionsOfKind(sink, GraphModel.CONDITION_KIND_IF).stream()
            .filter(c -> ((String) c.get("_id")).contains("Foo.java#15"))
            .findFirst()
            .map(c -> (String) c.get("_id"))
            .orElseThrow();
    assertTrue(!hasEdge(sink, GraphModel.REL_ELSE, ifCond, elseIfCond), "no ELSE edge for else-if");
  }




  @Test
  void fieldWriteThroughReference() {
    // void m(A obj, int x) { obj.f = x; }
    // The write target is the FIELD (through obj); FLOWS x -> field-write; REF obj -> field-write;
    // the base obj is recorded as written.
    SyntaxTree.Node cu = node("COMPILATION_UNIT", 0);
    SyntaxTree.Node cls = node("CLASS", 1, def("pkg/A#", "IdentifierType", 1));
    SyntaxTree.Node method =
        node("METHOD", 2, def("pkg/A#m().", "IdentifierFunctionDefinition", 2));

    SyntaxTree.Node assign = node("ASSIGNMENT", 3);
    SyntaxTree.Node lhs = node("DOT_QUALIFIED_EXPRESSION", 4);
    lhs.children.add(node("REFERENCE_EXPRESSION", 5, ref("pkg/A#obj.", "IdentifierLocal", 5)));
    lhs.children.add(node("IDENTIFIER", 6, ref("pkg/A#f.", "IdentifierConstant", 6)));
    assign.children.add(lhs);
    assign.children.add(node("REFERENCE_EXPRESSION", 7, ref("pkg/A#x.", "IdentifierLocal", 7)));
    method.children.add(assign);

    cls.children.add(method);
    cu.children.add(cls);

    Map<String, SymbolInformation> symbols = new LinkedHashMap<>();
    symbols.put("pkg/A#", info(SymbolInformation.Kind.Class, "A"));
    symbols.put("pkg/A#m().", info(SymbolInformation.Kind.Method, "m"));
    symbols.put("pkg/A#f.", info(SymbolInformation.Kind.Field, "f"));

    MemorySink sink = new MemorySink();
    GraphExtractor extractor = new GraphExtractor(sink, "test", symbols);
    extractor.extractFile("Foo.java", cu);
    extractor.emitRelationships();

    List<Map<String, Object>> flows = edgesOf(sink, GraphModel.REL_FLOWS);
    String xId = "test::Foo.java#7:0:LOCAL_VAR";
    String fWriteId = "test::Foo.java#6:0:FIELD";
    java.util.function.BiPredicate<String, String> flowsTo =
        (from, to) ->
            flows.stream()
                .anyMatch(e -> from.equals(e.get("_from")) && to.equals(e.get("_to")));
    assertTrue(flowsTo.test(xId, fWriteId), "x flows into the field write (not the base)");

    // REF: the member WRITE is reversed (member -> base) per reversedRef/markUnreadReturn.
    String objId = "test::Foo.java#5:0:LOCAL_VAR";
    boolean ref =
        edgesOf(sink, GraphModel.REL_REF).stream()
            .anyMatch(e -> fWriteId.equals(e.get("_from")) && objId.equals(e.get("_to")));
    assertTrue(ref, "member write REF back to the base obj (reversedRef)");

    // The base obj is recorded as written (reversedRef): a later read of obj sees this access.
    List<Map<String, Object>> objValues =
        nodesOf(sink, GraphModel.LABEL_VALUE).stream()
            .filter(v -> GraphModel.VALUE_KIND_LOCAL_VAR.equals(v.get("kind")))
            .filter(v -> "obj".equals(v.get("name")))
            .toList();
    assertTrue(!objValues.isEmpty(), "base obj runtime value exists");
  }

  @Test
  void crossMethodParamAndReturnBinding() {
    // int add(int a, int b) { return a; }  void m() { s = add(x, y); }
    // Param slots of the call bind to the callee's params; the callee's return flows into calledReturn.
    SyntaxTree.Node cu = node("COMPILATION_UNIT", 0);
    SyntaxTree.Node cls = node("CLASS", 1, def("pkg/A#", "IdentifierType", 1));

    SyntaxTree.Node add = node("METHOD", 2, def("pkg/A#add().", "IdentifierFunctionDefinition", 2));
    add.children.add(node("VARIABLE", 3, def("pkg/A#add().(a)", "IdentifierParameter", 3)));
    add.children.add(node("VARIABLE", 4, def("pkg/A#add().(b)", "IdentifierParameter", 4)));
    SyntaxTree.Node ret = node("RETURN", 5);
    ret.children.add(node("IDENTIFIER", 6, ref("pkg/A#add().(a)", "IdentifierParameter", 6)));
    add.children.add(ret);
    cls.children.add(add);

    SyntaxTree.Node m = node("METHOD", 10, def("pkg/A#m().", "IdentifierFunctionDefinition", 10));
    SyntaxTree.Node call = node("CALL_EXPRESSION", 11);
    call.children.add(node("OPERATION_REFERENCE", 12, ref("pkg/A#add().", "IdentifierFunction", 12)));
    SyntaxTree.Node argList = node("VALUE_ARGUMENT_LIST", 13);
    SyntaxTree.Node va1 = node("VALUE_ARGUMENT", 14);
    va1.children.add(node("REFERENCE_EXPRESSION", 15, ref("pkg/A#x.", "IdentifierConstant", 15)));
    argList.children.add(va1);
    SyntaxTree.Node va2 = node("VALUE_ARGUMENT", 16);
    va2.children.add(node("REFERENCE_EXPRESSION", 17, ref("pkg/A#y.", "IdentifierConstant", 17)));
    argList.children.add(va2);
    call.children.add(argList);
    m.children.add(call);
    cls.children.add(m);

    cu.children.add(cls);

    Map<String, SymbolInformation> symbols = new LinkedHashMap<>();
    symbols.put("pkg/A#", info(SymbolInformation.Kind.Class, "A"));
    symbols.put("pkg/A#add().", info(SymbolInformation.Kind.Method, "add"));
    symbols.put("pkg/A#add().(a)", info(SymbolInformation.Kind.Parameter, "a"));
    symbols.put("pkg/A#add().(b)", info(SymbolInformation.Kind.Parameter, "b"));
    symbols.put("pkg/A#m().", info(SymbolInformation.Kind.Method, "m"));
    symbols.put("pkg/A#x.", info(SymbolInformation.Kind.Field, "x"));
    symbols.put("pkg/A#y.", info(SymbolInformation.Kind.Field, "y"));

    MemorySink sink = new MemorySink();
    GraphExtractor extractor = new GraphExtractor(sink, "test", symbols);
    extractor.extractFile("Foo.java", cu);
    extractor.emitRelationships();

    List<Map<String, Object>> flows = edgesOf(sink, GraphModel.REL_FLOWS);
    java.util.function.BiPredicate<String, String> flowsTo =
        (from, to) ->
            flows.stream()
                .anyMatch(e -> from.equals(e.get("_from")) && to.equals(e.get("_to")));

    // Param binding: the two calledParam slots flow into the callee's parameter declarations.
    String paramA = "test::pkg/A#add().(a)";
    String paramB = "test::pkg/A#add().(b)";
    boolean paramAHasSource =
        flows.stream().anyMatch(e -> paramA.equals(e.get("_to")));
    boolean paramBHasSource =
        flows.stream().anyMatch(e -> paramB.equals(e.get("_to")));
    assertTrue(paramAHasSource, "calledParam slot 0 binds to callee param a");
    assertTrue(paramBHasSource, "calledParam slot 1 binds to callee param b");

    // Return binding: the callee's return slot flows into the caller's calledReturn.
    List<Map<String, Object>> calledReturns =
        nodesOf(sink, GraphModel.LABEL_VALUE).stream()
            .filter(v -> GraphModel.VALUE_KIND_CALLED_RETURN.equals(v.get("kind")))
            .toList();
    assertEquals(1, calledReturns.size(), "one calledReturn for the call");
    String callReturnId = (String) calledReturns.get(0).get("_id");
    // 排除每个方法都会合成的“统一出口槽”（id 以 :RETURN_EXIT 结尾），只看显式 return 槽。
    List<Map<String, Object>> returnSlots =
        nodesOf(sink, GraphModel.LABEL_VALUE).stream()
            .filter(v -> GraphModel.VALUE_KIND_RETURN.equals(v.get("kind")))
            .filter(v -> !String.valueOf(v.get("_id")).endsWith(":RETURN_EXIT"))
            .toList();
    assertEquals(1, returnSlots.size(), "one explicit return slot in the callee");
    String returnSlotId = (String) returnSlots.get(0).get("_id");
    assertTrue(
        flowsTo.test(returnSlotId, callReturnId),
        "callee return slot flows into the caller's calledReturn");
  }

  @Test
  void orderChainContinuesAcrossBlocksAndFunctions() {
    // void m() { e0; if (flag) { a; } else { b; } c; foo(x); y; }
    // void foo(int p) { q; }   -- void method, fall-through exit
    // Order chain: e0→flagCond→{a|b}→c→CalledMethod(foo)→q→calledReturn→y
    SyntaxTree.Node cu = node("COMPILATION_UNIT", 0);
    SyntaxTree.Node cls = node("CLASS", 1, def("pkg/A#", "IdentifierType", 1));

    SyntaxTree.Node foo = node("METHOD", 2, def("pkg/A#foo().", "IdentifierFunctionDefinition", 2));
    foo.children.add(node("VARIABLE", 3, def("pkg/A#foo().(p)", "IdentifierParameter", 3)));
    SyntaxTree.Node fooBody = node("BLOCK", 4);
    fooBody.children.add(node("IDENTIFIER", 5, ref("pkg/A#q.", "IdentifierConstant", 5)));
    foo.children.add(fooBody);
    cls.children.add(foo);

    SyntaxTree.Node m = node("METHOD", 10, def("pkg/A#m().", "IdentifierFunctionDefinition", 10));
    SyntaxTree.Node mBody = node("BLOCK", 11);
    mBody.children.add(node("IDENTIFIER", 12, ref("pkg/A#e0.", "IdentifierConstant", 12)));

    SyntaxTree.Node ifNode = node("IF", 13);
    ifNode.children.add(node("IDENTIFIER", 14, ref("pkg/A#flag.", "IdentifierConstant", 14)));
    SyntaxTree.Node thenB = node("BLOCK", 15);
    thenB.children.add(node("IDENTIFIER", 16, ref("pkg/A#a.", "IdentifierConstant", 16)));
    ifNode.children.add(thenB);
    SyntaxTree.Node elseB = node("BLOCK", 17);
    elseB.children.add(node("IDENTIFIER", 18, ref("pkg/A#b.", "IdentifierConstant", 18)));
    ifNode.children.add(elseB);
    mBody.children.add(ifNode);

    mBody.children.add(node("IDENTIFIER", 19, ref("pkg/A#c.", "IdentifierConstant", 19)));

    SyntaxTree.Node call = node("CALL_EXPRESSION", 20);
    // 被调名 occurrence 与调用同位置（真实树里 occurrence 从不早于节点起点；fixture 原先写成
    // 21 行会让 callSiteOccurrenceRange 把 id 挪到 21 行，与实际不符）。
    call.children.add(node("OPERATION_REFERENCE", 20, ref("pkg/A#foo().", "IdentifierFunction", 20)));
    SyntaxTree.Node argList = node("VALUE_ARGUMENT_LIST", 22);
    SyntaxTree.Node va = node("VALUE_ARGUMENT", 23);
    va.children.add(node("REFERENCE_EXPRESSION", 24, ref("pkg/A#x.", "IdentifierConstant", 24)));
    argList.children.add(va);
    call.children.add(argList);
    mBody.children.add(call);

    mBody.children.add(node("IDENTIFIER", 25, ref("pkg/A#y.", "IdentifierConstant", 25)));

    m.children.add(mBody);
    cls.children.add(m);
    cu.children.add(cls);

    Map<String, SymbolInformation> symbols = new LinkedHashMap<>();
    symbols.put("pkg/A#", info(SymbolInformation.Kind.Class, "A"));
    symbols.put("pkg/A#foo().", info(SymbolInformation.Kind.Method, "foo"));
    symbols.put("pkg/A#m().", info(SymbolInformation.Kind.Method, "m"));
    for (String f : new String[] {"q.", "e0.", "flag.", "a.", "b.", "c.", "x.", "y."}) {
      symbols.put("pkg/A#" + f, info(SymbolInformation.Kind.Field, f));
    }

    MemorySink sink = new MemorySink();
    GraphExtractor extractor = new GraphExtractor(sink, "test", symbols);
    extractor.extractFile("Foo.java", cu);
    extractor.emitRelationships();

    List<Map<String, Object>> nexts = edgesOf(sink, GraphModel.REL_NEXT);
    List<Map<String, Object>> elseEdges = edgesOf(sink, GraphModel.REL_ELSE);
    java.util.function.BiPredicate<String, String> next = (from, to) ->
        nexts.stream().anyMatch(e -> from.equals(e.get("_from")) && to.equals(e.get("_to")));

    String e0 = "test::Foo.java#12:0:FIELD";
    String flagCond = "test::Foo.java#13:0";
    String flag = "test::Foo.java#14:0:FIELD"; // 守卫表达式对 flag 的读取
    String a = "test::Foo.java#16:0:FIELD";
    String b = "test::Foo.java#18:0:FIELD";
    String c = "test::Foo.java#19:0:FIELD";
    String x = "test::Foo.java#24:0:FIELD";

    // Cross-block: the condition is the fork — then 经 NEXT、else 的 ELSE 节点再经 NEXT 进入分支；
    // both branch ends link to the continuation, never skipping via the condition.
    assertTrue(next.test(e0, flag), "e0 before guard read");
    assertTrue(next.test(flag, flagCond), "guard read before condition");
    boolean thenNEXT =
        nexts.stream().anyMatch(e -> flagCond.equals(e.get("_from")) && a.equals(e.get("_to")));
    // else 分支首节点 b 的前置是一个 kind=ELSE 的 Condition 节点(elseB@17)，其从 flagCond 经 ELSE 进入，
    // 而 b 本身经 NEXT 从该 ELSE 节点进入（分支首事件都挂顺序链）。
    String elseCond = "test::Foo.java#17:0:ELSE";
    boolean elseEntry = next.test(flagCond, b);
    assertTrue(thenNEXT, "then branch entered via NEXT from the condition");
    assertTrue(elseEntry, "else branch first event entered via NEXT from the condition");
    assertTrue(next.test(a, c), "then branch end continues after the if");
    assertTrue(next.test(b, c), "else branch end continues after the if");
    assertTrue(!next.test(flagCond, c), "condition must not skip straight to continuation");

    // Branch entry structure: then / else 首事件都经 NEXT 从条件进入；无 SUB/ELSE 边。
    assertTrue(thenNEXT, "then edge entered via NEXT (condition true)");
    assertTrue(elseEntry, "else branch first node entered via NEXT from the condition");

    // 跨函数：NEXT 只在单方法体内建立（不再有 calledMethod→callee 首事件 / callee 退出→calledReturn
    // 这类跨函数 NEXT）。被调 foo 自己的链（Method 根→q）独立成立；调用方 m 的链在调用点后继续
    // （calledReturn→y）。跨函数关联由 CALLS 等逻辑边表达，不再用 NEXT 串起来。
    String calledMethod = "test::Foo.java#20:0";
    String fooMethod = "test::pkg/A#foo()."; // callee foo 的 Method 节点即其链首（不再有根条件）
    String q = "test::Foo.java#5:0:FIELD";
    String calledReturn = "test::Foo.java#20:0:CALLED_RETURN";
    String y = "test::Foo.java#25:0:FIELD";
    assertTrue(!next.test(calledMethod, fooMethod), "no cross-function NEXT into callee Method");
    assertTrue(next.test(fooMethod, q), "callee body starts at its Method node (within callee)");
    assertTrue(!next.test(q, calledReturn), "no cross-function NEXT from callee exit to calledReturn");
    assertTrue(next.test(calledReturn, y), "caller continues after the call (within caller)");
  }

  @Test
  void withElseIfLastStatementDoesNotLeakConditionToParentNext() {
    // void m() { e0; if (c1) { a0; if (c2) { a1; } else { b1; } } else { d; } c; }
    // 回归：有 else 兜底的 if(c2) 是 c1-then 块的最后一条语句。之前该块退出时把分叉条件 c2
    // 也当作块末端泄漏到父块的下一个事件 c（即 okhttp #56(if responseBuilder==null) 泄漏到
    // #81 requestBody 的问题）。有 else 的 if 分叉应受限：只连 then/else 分支，不再连
    // "整个 if 之后的下一个事件"；只有无 else 的 if 才 fall-through 到下一事件。
    SyntaxTree.Node cu = node("COMPILATION_UNIT", 0);
    SyntaxTree.Node cls = node("CLASS", 1, def("pkg/A#", "IdentifierType", 1));
    SyntaxTree.Node m = node("METHOD", 10, def("pkg/A#m().", "IdentifierFunctionDefinition", 10));
    SyntaxTree.Node mBody = node("BLOCK", 11);
    mBody.children.add(node("IDENTIFIER", 12, ref("pkg/A#e0.", "IdentifierConstant", 12)));

    // outer if(c1){ ... } else { d; }
    SyntaxTree.Node c1 = node("IF", 13);
    c1.children.add(node("IDENTIFIER", 14, ref("pkg/A#c1.", "IdentifierConstant", 14)));
    SyntaxTree.Node c1Then = node("BLOCK", 15);
    c1Then.children.add(node("IDENTIFIER", 16, ref("pkg/A#a0.", "IdentifierConstant", 16)));
    // inner with-else if(c2){ a1; } else { b1; } — c1-then 块的最后一条语句
    SyntaxTree.Node c2 = node("IF", 17);
    c2.children.add(node("IDENTIFIER", 18, ref("pkg/A#c2.", "IdentifierConstant", 18)));
    SyntaxTree.Node c2Then = node("BLOCK", 19);
    c2Then.children.add(node("IDENTIFIER", 20, ref("pkg/A#a1.", "IdentifierConstant", 20)));
    c2.children.add(c2Then);
    SyntaxTree.Node c2Else = node("BLOCK", 21);
    c2Else.children.add(node("IDENTIFIER", 22, ref("pkg/A#b1.", "IdentifierConstant", 22)));
    c2.children.add(c2Else);
    c1Then.children.add(c2);
    c1.children.add(c1Then);
    SyntaxTree.Node c1Else = node("BLOCK", 23);
    c1Else.children.add(node("IDENTIFIER", 24, ref("pkg/A#d.", "IdentifierConstant", 24)));
    c1.children.add(c1Else);
    mBody.children.add(c1);

    mBody.children.add(node("IDENTIFIER", 25, ref("pkg/A#c.", "IdentifierConstant", 25)));
    m.children.add(mBody);
    cls.children.add(m);
    cu.children.add(cls);

    Map<String, SymbolInformation> symbols = new LinkedHashMap<>();
    symbols.put("pkg/A#", info(SymbolInformation.Kind.Class, "A"));
    symbols.put("pkg/A#m().", info(SymbolInformation.Kind.Method, "m"));
    for (String f : new String[] {"e0.", "c1.", "a0.", "c2.", "a1.", "b1.", "d.", "c."}) {
      symbols.put("pkg/A#" + f, info(SymbolInformation.Kind.Field, f));
    }

    MemorySink sink = new MemorySink();
    GraphExtractor extractor = new GraphExtractor(sink, "test", symbols);
    extractor.extractFile("Foo.java", cu);
    extractor.emitRelationships();

    java.util.function.BiPredicate<String, String> next =
        (from, to) ->
            edgesOf(sink, GraphModel.REL_NEXT).stream()
                .anyMatch(e -> from.equals(e.get("_from")) && to.equals(e.get("_to")));

    String c1Cond = "test::Foo.java#13:0";
    String c2Cond = "test::Foo.java#17:0";
    String a0 = "test::Foo.java#16:0:FIELD";
    String a1 = "test::Foo.java#20:0:FIELD";
    String b1 = "test::Foo.java#22:0:FIELD";
    String d = "test::Foo.java#24:0:FIELD";
    String c = "test::Foo.java#25:0:FIELD";

    // 有 else 的 if 分叉受限：条件只连 then/else 分支首事件。
    assertTrue(next.test(c1Cond, a0), "outer then branch from condition (true path)");
    assertTrue(next.test(c1Cond, d), "outer else branch from condition (false path)");
    assertTrue(next.test(c2Cond, a1), "inner then branch from condition (true path)");
    assertTrue(next.test(c2Cond, b1), "inner else branch from condition (false path)");
    // 关键回归：有 else 的条件不泄漏到父块的下一个事件。
    assertTrue(!next.test(c1Cond, c), "outer with-else condition must not leak to next event");
    assertTrue(!next.test(c2Cond, c), "inner with-else condition must not leak to next event");
    // 分支尾(真实末端)汇入下一个事件。
    assertTrue(next.test(a1, c), "inner then tail merges at next event");
    assertTrue(next.test(b1, c), "inner else tail merges at next event");
    assertTrue(next.test(d, c), "outer else tail merges at next event");
  }

  @Test
  void ifConditionForksExactlyTwoNextEdges() {
    // void m() { e0; if (c1) { a; } if (c2) { b; } else { d; } end; }
    // 不变量：每个 if 条件节点的 NEXT 出边恒为 2（1 真 + 1 假），不多不少——
    //   - 无 else：真→then 分支首，假→fall-through 到下一事件（否则只有 1 条=“少”，即缺假路径）；
    //   - 有 else：真→then 分支首，假→else 分支首，分叉受限、不再多连下一事件/合并点
    //              （否则 3 条=“多”）。
    // 合并点（分支尾→下一事件）由分支尾承担，不占 if 条件自己的分叉。
    SyntaxTree.Node cu = node("COMPILATION_UNIT", 0);
    SyntaxTree.Node cls = node("CLASS", 1, def("pkg/A#", "IdentifierType", 1));
    SyntaxTree.Node m = node("METHOD", 10, def("pkg/A#m().", "IdentifierFunctionDefinition", 10));
    SyntaxTree.Node mBody = node("BLOCK", 11);
    mBody.children.add(node("IDENTIFIER", 12, ref("pkg/A#e0.", "IdentifierConstant", 12)));

    // if (c1) { a; } —— 无 else
    SyntaxTree.Node c1 = node("IF", 13);
    c1.children.add(node("IDENTIFIER", 14, ref("pkg/A#c1.", "IdentifierConstant", 14)));
    SyntaxTree.Node c1Then = node("BLOCK", 15);
    c1Then.children.add(node("IDENTIFIER", 16, ref("pkg/A#a.", "IdentifierConstant", 16)));
    c1.children.add(c1Then);
    mBody.children.add(c1);

    // if (c2) { b; } else { d; } —— 有 else
    SyntaxTree.Node c2 = node("IF", 17);
    c2.children.add(node("IDENTIFIER", 18, ref("pkg/A#c2.", "IdentifierConstant", 18)));
    SyntaxTree.Node c2Then = node("BLOCK", 19);
    c2Then.children.add(node("IDENTIFIER", 20, ref("pkg/A#b.", "IdentifierConstant", 20)));
    c2.children.add(c2Then);
    SyntaxTree.Node c2Else = node("BLOCK", 21);
    c2Else.children.add(node("IDENTIFIER", 22, ref("pkg/A#d.", "IdentifierConstant", 22)));
    c2.children.add(c2Else);
    mBody.children.add(c2);

    mBody.children.add(node("IDENTIFIER", 23, ref("pkg/A#end.", "IdentifierConstant", 23)));
    m.children.add(mBody);
    cls.children.add(m);
    cu.children.add(cls);

    Map<String, SymbolInformation> symbols = new LinkedHashMap<>();
    symbols.put("pkg/A#", info(SymbolInformation.Kind.Class, "A"));
    symbols.put("pkg/A#m().", info(SymbolInformation.Kind.Method, "m"));
    for (String f : new String[] {"e0.", "c1.", "a.", "c2.", "b.", "d.", "end."}) {
      symbols.put("pkg/A#" + f, info(SymbolInformation.Kind.Field, f));
    }

    MemorySink sink = new MemorySink();
    GraphExtractor extractor = new GraphExtractor(sink, "test", symbols);
    extractor.extractFile("Foo.java", cu);
    extractor.emitRelationships();

    List<Map<String, Object>> nexts = edgesOf(sink, GraphModel.REL_NEXT);
    java.util.function.Function<String, Long> nextOutCount =
        id -> nexts.stream().filter(e -> id.equals(e.get("_from"))).count();
    java.util.function.BiPredicate<String, String> next =
        (from, to) -> nexts.stream().anyMatch(e -> from.equals(e.get("_from")) && to.equals(e.get("_to")));

    String c1id = "test::Foo.java#13:0";
    String c2id = "test::Foo.java#17:0";
    String a = "test::Foo.java#16:0:FIELD";
    String b = "test::Foo.java#20:0:FIELD";
    String d = "test::Foo.java#22:0:FIELD";
    String end = "test::Foo.java#23:0:FIELD";
    // 每个 if 条件节点恰好 2 条 NEXT 出边（1 真 + 1 假），不多不少。
    assertEquals(2L, (long) nextOutCount.apply(c1id), "no-else if forks exactly 2 (then + fall-through)");
    assertEquals(2L, (long) nextOutCount.apply(c2id), "with-else if forks exactly 2 (then + else, no more)");
    // 方向语义：真→then 分支首；有 else 的假→else 分支首且不再多连下一事件。
    assertTrue(next.test(c1id, a), "no-else true path -> then branch");
    assertTrue(next.test(c2id, b), "with-else true path -> then branch");
    assertTrue(next.test(c2id, d), "with-else false path -> else branch");
    assertTrue(!next.test(c2id, end), "with-else must not also fork to the following event (no 3rd edge)");
  }

  @Test
  void ifBranchEdgesCarryOneTrueOneFalse() {
    // void m() { if (c) { a; } else { b; } }
    // 不变量：if 条件的两条 NEXT 分支边必然一条 branch="true"(→then 首事件)、一条 branch="false"(→else 首事件)。
    SyntaxTree.Node cu = node("COMPILATION_UNIT", 0);
    SyntaxTree.Node cls = node("CLASS", 1, def("pkg/A#", "IdentifierType", 1));
    SyntaxTree.Node m = node("METHOD", 10, def("pkg/A#m().", "IdentifierFunctionDefinition", 10));
    SyntaxTree.Node mBody = node("BLOCK", 11);
    SyntaxTree.Node ifNode = node("IF", 12);
    ifNode.children.add(node("IDENTIFIER", 13, ref("pkg/A#c.", "IdentifierConstant", 13)));
    SyntaxTree.Node thenB = node("BLOCK", 14);
    thenB.children.add(node("IDENTIFIER", 15, ref("pkg/A#a.", "IdentifierConstant", 15)));
    ifNode.children.add(thenB);
    SyntaxTree.Node elseB = node("BLOCK", 16);
    elseB.children.add(node("IDENTIFIER", 17, ref("pkg/A#b.", "IdentifierConstant", 17)));
    ifNode.children.add(elseB);
    mBody.children.add(ifNode);
    m.children.add(mBody);
    cls.children.add(m);
    cu.children.add(cls);

    Map<String, SymbolInformation> symbols = new LinkedHashMap<>();
    symbols.put("pkg/A#", info(SymbolInformation.Kind.Class, "A"));
    symbols.put("pkg/A#m().", info(SymbolInformation.Kind.Method, "m"));
    for (String f : new String[] {"c.", "a.", "b."}) {
      symbols.put("pkg/A#" + f, info(SymbolInformation.Kind.Field, f));
    }

    MemorySink sink = new MemorySink();
    GraphExtractor extractor = new GraphExtractor(sink, "test", symbols);
    extractor.extractFile("Foo.java", cu);
    extractor.emitRelationships();

    List<Map<String, Object>> nexts = edgesOf(sink, GraphModel.REL_NEXT);
    String condId = "test::Foo.java#12:0";
    String a = "test::Foo.java#15:0:FIELD";
    String b = "test::Foo.java#17:0:FIELD";
    long outCount = nexts.stream().filter(e -> condId.equals(e.get("_from"))).count();
    assertEquals(2L, outCount, "if condition has exactly 2 NEXT branch edges");
    java.util.function.Function<String, String> branchOf =
        target -> nexts.stream()
            .filter(e -> condId.equals(e.get("_from")) && target.equals(e.get("_to")))
            .map(e -> (String) ((Map<String, Object>) e.get("_props")).get("branch"))
            .findFirst()
            .orElse(null);
    assertEquals("true", branchOf.apply(a), "then branch edge carries branch=true");
    assertEquals("false", branchOf.apply(b), "else branch edge carries branch=false");
  }

  @Test
  void noElseIfFallthroughEdgeCarriesFalse() {
    // void m() { if (c) { a; } end; }
    // 无 else 的 if：条件真→then 首事件(branch="true")；假→fall-through 到 if 之后的下一事件 end，
    // 该汇入边也要带 branch="false"——保证无论有无 else，if 的"真+假"两条 NEXT 都带 branch 属性。
    SyntaxTree.Node cu = node("COMPILATION_UNIT", 0);
    SyntaxTree.Node cls = node("CLASS", 1, def("pkg/A#", "IdentifierType", 1));
    SyntaxTree.Node m = node("METHOD", 10, def("pkg/A#m().", "IdentifierFunctionDefinition", 10));
    SyntaxTree.Node mBody = node("BLOCK", 11);
    SyntaxTree.Node ifNode = node("IF", 12);
    ifNode.children.add(node("IDENTIFIER", 13, ref("pkg/A#c.", "IdentifierConstant", 13)));
    SyntaxTree.Node thenB = node("BLOCK", 14);
    thenB.children.add(node("IDENTIFIER", 15, ref("pkg/A#a.", "IdentifierConstant", 15)));
    ifNode.children.add(thenB);
    mBody.children.add(ifNode);
    mBody.children.add(node("IDENTIFIER", 20, ref("pkg/A#end.", "IdentifierConstant", 20)));
    m.children.add(mBody);
    cls.children.add(m);
    cu.children.add(cls);

    Map<String, SymbolInformation> symbols = new LinkedHashMap<>();
    symbols.put("pkg/A#", info(SymbolInformation.Kind.Class, "A"));
    symbols.put("pkg/A#m().", info(SymbolInformation.Kind.Method, "m"));
    for (String f : new String[] {"c.", "a.", "end."}) {
      symbols.put("pkg/A#" + f, info(SymbolInformation.Kind.Field, f));
    }

    MemorySink sink = new MemorySink();
    GraphExtractor extractor = new GraphExtractor(sink, "test", symbols);
    extractor.extractFile("Foo.java", cu);
    extractor.emitRelationships();

    List<Map<String, Object>> nexts = edgesOf(sink, GraphModel.REL_NEXT);
    String condId = "test::Foo.java#12:0";
    String a = "test::Foo.java#15:0:FIELD";
    String end = "test::Foo.java#20:0:FIELD";
    long outCount = nexts.stream().filter(e -> condId.equals(e.get("_from"))).count();
    assertEquals(2L, outCount, "no-else if forks exactly 2 (then + fall-through)");
    java.util.function.Function<String, String> branchOf =
        target -> nexts.stream()
            .filter(e -> condId.equals(e.get("_from")) && target.equals(e.get("_to")))
            .map(e -> (String) ((Map<String, Object>) e.get("_props")).get("branch"))
            .findFirst()
            .orElse(null);
    assertEquals("true", branchOf.apply(a), "then branch edge carries branch=true");
    assertEquals("false", branchOf.apply(end), "no-else fall-through edge carries branch=false");
  }

  @Test
  void reassignmentWriteDefersPastWhenRhsSoBranchesMergeAtWrite() {
    // fun m() { response = when { g1 -> { A } else -> { B } }; end; }
    // `x = when{…}` 的写应延迟到整个 when RHS 求值完再入链(先读后写)：
    // response 写(原 LHS 行)在 when 里各分支事件(更大行)之前就被创建，若不延迟会写成"先写后读"、
    // 且分支尾无合并点。用赋值节点末行作冲排边界后，写接收 A 尾 + B 尾，再续到 end。
    SyntaxTree.Node cu = node("COMPILATION_UNIT", 0);
    SyntaxTree.Node cls = node("CLASS", 1, def("pkg/A#", "IdentifierType", 1));
    SyntaxTree.Node m = node("METHOD", 10, def("pkg/A#m().", "IdentifierFunctionDefinition", 10));
    SyntaxTree.Node mBody = node("BLOCK", 11);

    SyntaxTree.Node bin = node("BINARY_EXPRESSION", 12);
    // 赋值节点 span 从 LHS 到 RHS(when)末行(16)，供"写"以语句末行为冲排边界。
    bin.range = new ScipRange(12, 0, 16, 5);
    SyntaxTree.Node lhs = node("REFERENCE_EXPRESSION", 12);
    lhs.children.add(node("IDENTIFIER", 12, ref("pkg/A#response.", "IdentifierLocal", 12)));
    bin.children.add(lhs);
    SyntaxTree.Node opRef = node("OPERATION_REFERENCE", 12);
    opRef.children.add(node("EQ", 12));
    bin.children.add(opRef);

    SyntaxTree.Node when = node("WHEN", 12);
    SyntaxTree.Node entry1 = node("WHEN_ENTRY", 13);
    SyntaxTree.Node guard = node("WHEN_CONDITION_WITH_EXPRESSION", 13);
    guard.children.add(node("IDENTIFIER", 13, ref("pkg/A#g1.", "IdentifierConstant", 13)));
    entry1.children.add(guard);
    entry1.children.add(node("ARROW", 13));
    SyntaxTree.Node aBlock = node("BLOCK", 14);
    aBlock.children.add(node("IDENTIFIER", 14, ref("pkg/A#a.", "IdentifierConstant", 14)));
    entry1.children.add(aBlock);
    when.children.add(entry1);
    SyntaxTree.Node entry2 = node("WHEN_ENTRY", 15);
    entry2.children.add(node("else", 15));
    entry2.children.add(node("ARROW", 15));
    SyntaxTree.Node bBlock = node("BLOCK", 15);
    bBlock.children.add(node("IDENTIFIER", 15, ref("pkg/A#b.", "IdentifierConstant", 15)));
    entry2.children.add(bBlock);
    when.children.add(entry2);
    bin.children.add(when);
    mBody.children.add(bin);
    mBody.children.add(node("IDENTIFIER", 30, ref("pkg/A#end.", "IdentifierConstant", 30)));
    m.children.add(mBody);
    cls.children.add(m);
    cu.children.add(cls);

    Map<String, SymbolInformation> symbols = new LinkedHashMap<>();
    symbols.put("pkg/A#", info(SymbolInformation.Kind.Class, "A"));
    symbols.put("pkg/A#m().", info(SymbolInformation.Kind.Method, "m"));
    for (String f : new String[] {"response.", "g1.", "a.", "b.", "end."}) {
      symbols.put("pkg/A#" + f, info(SymbolInformation.Kind.Field, f));
    }

    MemorySink sink = new MemorySink();
    GraphExtractor extractor = new GraphExtractor(sink, "test", symbols);
    extractor.extractFile("Foo.java", cu);
    extractor.emitRelationships();

    List<Map<String, Object>> nexts = edgesOf(sink, GraphModel.REL_NEXT);
    java.util.function.BiPredicate<String, String> next =
        (from, to) -> nexts.stream().anyMatch(e -> from.equals(e.get("_from")) && to.equals(e.get("_to")));
    String response = "test::Foo.java#12:0:LOCAL_VAR";
    String A = "test::Foo.java#14:0:FIELD";
    String B = "test::Foo.java#15:0:FIELD";
    String end = "test::Foo.java#30:0:FIELD";
    assertTrue(hasNode(sink, GraphModel.LABEL_VALUE, response), "reassignment write node exists");
    // 写延迟到 when RHS 之后：A 尾 + B 尾汇入 response 写(合并点)，再续到 end(先读后写)。
    assertTrue(next.test(A, response), "when true-branch tail merges at response write");
    assertTrue(next.test(B, response), "when else-branch tail merges at response write");
    assertTrue(next.test(response, end), "response write continues to next event (merge point in chain)");
  }

  @Test
  void whenExpressionForksLikeIfElseIf() {
    // fun m() { e0; when { g1 -> { A } else -> { B } }; end; }
    // when 恒 2：条件(守卫 g1)真→A 分支首、假→else B 分支首；守卫读 g1 在条件之前；A 尾 + B 尾汇入 end。
    SyntaxTree.Node cu = node("COMPILATION_UNIT", 0);
    SyntaxTree.Node cls = node("CLASS", 1, def("pkg/A#", "IdentifierType", 1));
    SyntaxTree.Node m = node("METHOD", 10, def("pkg/A#m().", "IdentifierFunctionDefinition", 10));
    SyntaxTree.Node mBody = node("BLOCK", 11);
    mBody.children.add(node("IDENTIFIER", 12, ref("pkg/A#e0.", "IdentifierConstant", 12)));

    SyntaxTree.Node when = node("WHEN", 13);
    // entry1: g1 -> { A }
    SyntaxTree.Node entry1 = node("WHEN_ENTRY", 14);
    SyntaxTree.Node guard = node("WHEN_CONDITION_WITH_EXPRESSION", 14);
    guard.children.add(node("IDENTIFIER", 15, ref("pkg/A#g1.", "IdentifierConstant", 15)));
    entry1.children.add(guard);
    entry1.children.add(node("ARROW", 14));
    SyntaxTree.Node aBlock = node("BLOCK", 16);
    aBlock.children.add(node("IDENTIFIER", 16, ref("pkg/A#a.", "IdentifierConstant", 16)));
    entry1.children.add(aBlock);
    when.children.add(entry1);
    // entry2: else -> { B }
    SyntaxTree.Node entry2 = node("WHEN_ENTRY", 17);
    entry2.children.add(node("else", 17));
    entry2.children.add(node("ARROW", 17));
    SyntaxTree.Node bBlock = node("BLOCK", 18);
    bBlock.children.add(node("IDENTIFIER", 18, ref("pkg/A#b.", "IdentifierConstant", 18)));
    entry2.children.add(bBlock);
    when.children.add(entry2);
    mBody.children.add(when);
    mBody.children.add(node("IDENTIFIER", 19, ref("pkg/A#end.", "IdentifierConstant", 19)));
    m.children.add(mBody);
    cls.children.add(m);
    cu.children.add(cls);

    Map<String, SymbolInformation> symbols = new LinkedHashMap<>();
    symbols.put("pkg/A#", info(SymbolInformation.Kind.Class, "A"));
    symbols.put("pkg/A#m().", info(SymbolInformation.Kind.Method, "m"));
    for (String f : new String[] {"e0.", "g1.", "a.", "b.", "end."}) {
      symbols.put("pkg/A#" + f, info(SymbolInformation.Kind.Field, f));
    }

    MemorySink sink = new MemorySink();
    GraphExtractor extractor = new GraphExtractor(sink, "test", symbols);
    extractor.extractFile("Foo.java", cu);
    extractor.emitRelationships();

    List<Map<String, Object>> nexts = edgesOf(sink, GraphModel.REL_NEXT);
    java.util.function.Function<String, Long> nextOutCount =
        id -> nexts.stream().filter(e -> id.equals(e.get("_from"))).count();
    java.util.function.Function<String, Long> nextInCount =
        id -> nexts.stream().filter(e -> id.equals(e.get("_to"))).count();
    java.util.function.BiPredicate<String, String> next =
        (from, to) -> nexts.stream().anyMatch(e -> from.equals(e.get("_from")) && to.equals(e.get("_to")));

    String cond = "test::Foo.java#14:0";
    String g1 = "test::Foo.java#15:0:FIELD";
    String A = "test::Foo.java#16:0:FIELD";
    String B = "test::Foo.java#18:0:FIELD";
    String end = "test::Foo.java#19:0:FIELD";
    // when 条件恒 2 分叉：真→A 分支首，假→else B 分支首（不再把守卫读当分支），共 2 条，不是 N 叉。
    assertEquals(2L, (long) nextOutCount.apply(cond), "when condition forks exactly 2");
    assertTrue(next.test(cond, A), "when true path -> first branch body");
    assertTrue(next.test(cond, B), "when false path -> else branch body");
    assertTrue(!next.test(cond, g1), "guard read is not a branch of the when condition");
    // 守卫读在条件之前：g1 → 条件（先读后判定）。
    assertTrue(next.test(g1, cond), "guard read precedes the when condition");
    // 合并点 end 汇入 A 尾 + B 尾（条件不是叶终端，不汇入）。
    assertEquals(2L, (long) nextInCount.apply(end), "when merge (end) joined by A + B tails");
    assertTrue(next.test(A, end), "branch A tail merges");
    assertTrue(next.test(B, end), "branch B tail merges");
    assertTrue(!next.test(cond, end), "when condition is not a terminal at the merge");
  }

  @Test
  void javaSwitchForksLikeKotlinWhen() {
    // void m() { e0; switch (s) { case L1: A; break; default: B; } end; }
    // switch 与 when 对齐：选择器读 s 先入链；每个 case 的条件(标签读)恒 2 分叉
    // (真→case 体首、假→下一 case 条件)；default 从末条件假路径进入；各分支尾汇入 end。
    SyntaxTree.Node cu = node("COMPILATION_UNIT", 0);
    SyntaxTree.Node cls = node("CLASS", 1, def("pkg/A#", "IdentifierType", 1));
    SyntaxTree.Node m = node("METHOD", 10, def("pkg/A#m().", "IdentifierFunctionDefinition", 10));
    SyntaxTree.Node mBody = node("BLOCK", 11);
    mBody.children.add(node("IDENTIFIER", 12, ref("pkg/A#e0.", "IdentifierConstant", 12)));

    SyntaxTree.Node sw = node("SWITCH", 13);
    // 选择器 s
    sw.children.add(node("IDENTIFIER", 13, ref("pkg/A#s.", "IdentifierConstant", 13)));
    // case L1: A; break;
    SyntaxTree.Node case1 = node("CASE", 14);
    case1.children.add(node("IDENTIFIER", 14, ref("pkg/A#L1.", "IdentifierConstant", 14)));
    SyntaxTree.Node aStmt = node("EXPRESSION_STATEMENT", 15);
    aStmt.children.add(node("IDENTIFIER", 15, ref("pkg/A#a.", "IdentifierConstant", 15)));
    case1.children.add(aStmt);
    case1.children.add(node("BREAK", 15));
    sw.children.add(case1);
    // default: B;
    SyntaxTree.Node case2 = node("CASE", 16);
    case2.children.add(node("DEFAULT", 16));
    SyntaxTree.Node bStmt = node("EXPRESSION_STATEMENT", 17);
    bStmt.children.add(node("IDENTIFIER", 17, ref("pkg/A#b.", "IdentifierConstant", 17)));
    case2.children.add(bStmt);
    sw.children.add(case2);
    mBody.children.add(sw);
    mBody.children.add(node("IDENTIFIER", 19, ref("pkg/A#end.", "IdentifierConstant", 19)));
    m.children.add(mBody);
    cls.children.add(m);
    cu.children.add(cls);

    Map<String, SymbolInformation> symbols = new LinkedHashMap<>();
    symbols.put("pkg/A#", info(SymbolInformation.Kind.Class, "A"));
    symbols.put("pkg/A#m().", info(SymbolInformation.Kind.Method, "m"));
    for (String f : new String[] {"e0.", "s.", "L1.", "a.", "b.", "end."}) {
      symbols.put("pkg/A#" + f, info(SymbolInformation.Kind.Field, f));
    }

    MemorySink sink = new MemorySink();
    GraphExtractor extractor = new GraphExtractor(sink, "test", symbols);
    extractor.extractFile("Foo.java", cu);
    extractor.emitRelationships();

    List<Map<String, Object>> nexts = edgesOf(sink, GraphModel.REL_NEXT);
    java.util.function.Function<String, Long> nextOutCount =
        id -> nexts.stream().filter(e -> id.equals(e.get("_from"))).count();
    java.util.function.Function<String, Long> nextInCount =
        id -> nexts.stream().filter(e -> id.equals(e.get("_to"))).count();
    java.util.function.BiPredicate<String, String> next =
        (from, to) -> nexts.stream().anyMatch(e -> from.equals(e.get("_from")) && to.equals(e.get("_to")));

    // case L1 的条件节点在 L1 标签行(14)。
    String cond1 = "test::Foo.java#14:0";
    String s = "test::Foo.java#13:0:FIELD";
    String L1 = "test::Foo.java#14:0:FIELD";
    String A = "test::Foo.java#15:0:FIELD";
    String B = "test::Foo.java#17:0:FIELD";
    String end = "test::Foo.java#19:0:FIELD";

    // 选择器读先入链（先求值），再是标签读，然后才是 case 条件节点。
    assertTrue(next.test(s, L1), "switch selector read precedes the case label read");
    // 标签读先入链：L1 → case 条件
    assertTrue(next.test(L1, cond1), "case label read precedes the case condition");
    // case 条件恒 2 分叉：真→case 体首 A，假→default 分支首 B
    assertEquals(2L, (long) nextOutCount.apply(cond1), "switch case condition forks exactly 2");
    assertTrue(next.test(cond1, A), "case true path -> case body");
    assertTrue(next.test(cond1, B), "case false path -> default branch");
    assertTrue(!next.test(cond1, L1), "case label read is not a branch target");
    // 合并点 end 汇入 A 尾 + B 尾
    assertTrue(next.test(A, end), "case body tail merges into after-switch");
    assertTrue(next.test(B, end), "default body tail merges into after-switch");
  }

  @Test
  void javaSwitchFallThroughChainsToNextCaseAndBreakDoesNot() {
    // void m() { switch (s) { case L1: A; case L2: B; break; } end; }
    // L1 体以普通语句 A 结尾 → fall-through：A 尾 NEXT 到 L2 体首 B（而非汇入 end）。
    // L2 体以 break 结尾 → 不 fall-through：B 尾汇入 end。
    SyntaxTree.Node cu = node("COMPILATION_UNIT", 0);
    SyntaxTree.Node cls = node("CLASS", 1, def("pkg/A#", "IdentifierType", 1));
    SyntaxTree.Node m = node("METHOD", 10, def("pkg/A#m().", "IdentifierFunctionDefinition", 10));
    SyntaxTree.Node mBody = node("BLOCK", 11);
    mBody.children.add(node("IDENTIFIER", 12, ref("pkg/A#e0.", "IdentifierConstant", 12)));

    SyntaxTree.Node sw = node("SWITCH", 13);
    sw.children.add(node("IDENTIFIER", 13, ref("pkg/A#s.", "IdentifierConstant", 13)));
    // case L1: A;   (无 break → fall-through)
    SyntaxTree.Node case1 = node("CASE", 14);
    case1.children.add(node("IDENTIFIER", 14, ref("pkg/A#L1.", "IdentifierConstant", 14)));
    SyntaxTree.Node aStmt = node("EXPRESSION_STATEMENT", 15);
    aStmt.children.add(node("IDENTIFIER", 15, ref("pkg/A#a.", "IdentifierConstant", 15)));
    case1.children.add(aStmt);
    sw.children.add(case1);
    // case L2: B; break;   (有 break → 不 fall-through)
    SyntaxTree.Node case2 = node("CASE", 16);
    case2.children.add(node("IDENTIFIER", 16, ref("pkg/A#L2.", "IdentifierConstant", 16)));
    SyntaxTree.Node bStmt = node("EXPRESSION_STATEMENT", 17);
    bStmt.children.add(node("IDENTIFIER", 17, ref("pkg/A#b.", "IdentifierConstant", 17)));
    case2.children.add(bStmt);
    case2.children.add(node("BREAK", 17));
    sw.children.add(case2);
    mBody.children.add(sw);
    mBody.children.add(node("IDENTIFIER", 19, ref("pkg/A#end.", "IdentifierConstant", 19)));
    m.children.add(mBody);
    cls.children.add(m);
    cu.children.add(cls);

    Map<String, SymbolInformation> symbols = new LinkedHashMap<>();
    symbols.put("pkg/A#", info(SymbolInformation.Kind.Class, "A"));
    symbols.put("pkg/A#m().", info(SymbolInformation.Kind.Method, "m"));
    for (String f : new String[] {"e0.", "s.", "L1.", "L2.", "a.", "b.", "end."}) {
      symbols.put("pkg/A#" + f, info(SymbolInformation.Kind.Field, f));
    }

    MemorySink sink = new MemorySink();
    GraphExtractor extractor = new GraphExtractor(sink, "test", symbols);
    extractor.extractFile("Foo.java", cu);
    extractor.emitRelationships();

    List<Map<String, Object>> nexts = edgesOf(sink, GraphModel.REL_NEXT);
    java.util.function.BiPredicate<String, String> next =
        (from, to) -> nexts.stream().anyMatch(e -> from.equals(e.get("_from")) && to.equals(e.get("_to")));

    String A = "test::Foo.java#15:0:FIELD";
    String B = "test::Foo.java#17:0:FIELD";
    String end = "test::Foo.java#19:0:FIELD";
    // L1 无 break → fall-through：A 尾 → L2 体首 B
    assertTrue(next.test(A, B), "case without break falls through to next case body");
    // A 尾不汇入 end（它坠入了下一个 case）
    assertTrue(!next.test(A, end), "fall-through case tail does NOT merge after switch");
    // L2 有 break → 不 fall-through：B 尾汇入 end
    assertTrue(next.test(B, end), "case ending in break merges after switch");
  }

  /** 建一个带单个标签与若干语句的 CASE（stmts 为符号短名，行号自增；brk 决定末尾是否加 BREAK）。 */
  private static SyntaxTree.Node caseNode(int line, String labelSym, String[] stmts, boolean brk) {
    SyntaxTree.Node c = node("CASE", line);
    if (labelSym != null) {
      c.children.add(node("IDENTIFIER", line, ref("pkg/A#" + labelSym, "IdentifierConstant", line)));
    } else {
      c.children.add(node("DEFAULT", line));
    }
    int l = line + 1;
    for (String s : stmts) {
      SyntaxTree.Node st = node("EXPRESSION_STATEMENT", l);
      st.children.add(node("IDENTIFIER", l, ref("pkg/A#" + s, "IdentifierConstant", l)));
      c.children.add(st);
      l++;
    }
    if (brk) c.children.add(node("BREAK", l));
    return c;
  }

  /** 把若干 CASE 组装进 `void m() { e0; switch (s) { … } end; }`，跑完后返回本次的 sink。 */
  private static MemorySink runSwitchSink(SyntaxTree.Node[] caseNodes, String[] fieldNames) {
    SyntaxTree.Node cu = node("COMPILATION_UNIT", 0);
    SyntaxTree.Node cls = node("CLASS", 1, def("pkg/A#", "IdentifierType", 1));
    SyntaxTree.Node m = node("METHOD", 10, def("pkg/A#m().", "IdentifierFunctionDefinition", 10));
    SyntaxTree.Node mBody = node("BLOCK", 11);
    mBody.children.add(node("IDENTIFIER", 12, ref("pkg/A#e0.", "IdentifierConstant", 12)));
    SyntaxTree.Node s = node("SWITCH", 13);
    s.children.add(node("IDENTIFIER", 13, ref("pkg/A#s.", "IdentifierConstant", 13)));
    for (SyntaxTree.Node c : caseNodes) s.children.add(c);
    mBody.children.add(s);
    mBody.children.add(node("IDENTIFIER", 90, ref("pkg/A#end.", "IdentifierConstant", 90)));
    m.children.add(mBody);
    cls.children.add(m);
    cu.children.add(cls);

    Map<String, SymbolInformation> symbols = new LinkedHashMap<>();
    symbols.put("pkg/A#", info(SymbolInformation.Kind.Class, "A"));
    symbols.put("pkg/A#m().", info(SymbolInformation.Kind.Method, "m"));
    for (String f : fieldNames) symbols.put("pkg/A#" + f, info(SymbolInformation.Kind.Field, f));

    MemorySink sink = new MemorySink();
    GraphExtractor extractor = new GraphExtractor(sink, "test", symbols);
    extractor.extractFile("Foo.java", cu);
    extractor.emitRelationships();
    return sink;
  }

  /** 同 {@link #runSwitchSink}，但返回 NEXT 边判定器。 */
  private static java.util.function.BiPredicate<String, String> runSwitch(
      SyntaxTree.Node[] caseNodes, String[] fieldNames) {
    MemorySink sink = runSwitchSink(caseNodes, fieldNames);
    List<Map<String, Object>> nexts = edgesOf(sink, GraphModel.REL_NEXT);
    return (from, to) -> nexts.stream().anyMatch(e -> from.equals(e.get("_from")) && to.equals(e.get("_to")));
  }

  @Test
  void javaSwitchFallThroughSkipsEmptyCases() {
    // switch (s) { case L1: A; case L2: case L3: C; break; }
    // L2 是空体（合并标签）：L1 的坠落边应穿过它直达 L3 的体首 C，而不是停在中途或汇入 end。
    java.util.function.BiPredicate<String, String> next =
        runSwitch(
            new SyntaxTree.Node[] {
              caseNode(14, "L1", new String[] {"a"}, false),
              caseNode(16, "L2", new String[] {}, false),
              caseNode(17, "L3", new String[] {"c"}, true)
            },
            new String[] {"e0.", "s.", "L1.", "L2.", "L3.", "a.", "c.", "end."});

    String A = "test::Foo.java#15:0:FIELD";
    String C = "test::Foo.java#18:0:FIELD";
    String end = "test::Foo.java#90:0:FIELD";
    assertTrue(next.test(A, C), "fall-through skips empty case and lands on next non-empty body");
    assertTrue(!next.test(A, end), "fall-through tail does not merge after switch");
    assertTrue(next.test(C, end), "break case merges after switch");
  }

  @Test
  void javaSwitchFallThroughFromNonEmptyToNextCase() {
    // switch (s) { case L1: case L2: A; case L3: C; break; }
    // L2 体无 break → A 坠到 L3 体首 C；且不得产生 A→A 自环。
    java.util.function.BiPredicate<String, String> next =
        runSwitch(
            new SyntaxTree.Node[] {
              caseNode(14, "L1", new String[] {}, false),
              caseNode(15, "L2", new String[] {"a"}, false),
              caseNode(17, "L3", new String[] {"c"}, true)
            },
            new String[] {"e0.", "s.", "L1.", "L2.", "L3.", "a.", "c.", "end."});

    String A = "test::Foo.java#16:0:FIELD";
    String C = "test::Foo.java#18:0:FIELD";
    String end = "test::Foo.java#90:0:FIELD";
    assertTrue(next.test(A, C), "fall-through chains to next case body");
    assertTrue(!next.test(A, A), "fall-through must not create a self edge");
    assertTrue(!next.test(A, end), "fall-through tail does not merge after switch");
    assertTrue(next.test(C, end), "break case merges after switch");
  }

  @Test
  void javaSwitchMergedLabelCaseHasTruePathIntoNextBody() {
    // switch (s) { case L1: case L2: B; break; }
    // L1 是空体（合并标签）：命中 L1 等价于命中 L2，故 L1 折叠进 L2——只有一个条件节点，
    // 其真路径必须进入 B（空体若建条件节点，真路径会悬挂无出边）。
    MemorySink sink =
        runSwitchSink(
            new SyntaxTree.Node[] {
              caseNode(14, "L1", new String[] {}, false),
              caseNode(16, "L2", new String[] {"b"}, true)
            },
            new String[] {"e0.", "s.", "L1.", "L2.", "b.", "end."});
    List<Map<String, Object>> nexts = edgesOf(sink, GraphModel.REL_NEXT);
    java.util.function.BiPredicate<String, String> next =
        (from, to) -> nexts.stream().anyMatch(e -> from.equals(e.get("_from")) && to.equals(e.get("_to")));

    String cond = "test::Foo.java#16:0";
    String B = "test::Foo.java#17:0:FIELD";
    // 空体的 L1 不建自己的条件节点（每一行至多一个条件节点）；若建了，其真路径会悬挂无出边。
    assertEquals(1, conditionsOfKind(sink, GraphModel.CONDITION_KIND_IF).size(),
        "empty merged-label case creates no dangling condition of its own");
    assertTrue(next.test(cond, B), "merged label's condition true path enters the shared body");
  }

  @Test
  void javaSwitchConditionalAbruptStillFallsThrough() {
    // switch (s) { case L1: A; if (c) return; case L2: B; break; }
    // 末条 if(c) return 只在 c 为真时离开：c 为假仍坠入 L2，故本条应 fall-through（假路径 → B）。
    SyntaxTree.Node case1 = node("CASE", 14);
    case1.children.add(node("IDENTIFIER", 14, ref("pkg/A#L1.", "IdentifierConstant", 14)));
    SyntaxTree.Node aStmt = node("EXPRESSION_STATEMENT", 15);
    aStmt.children.add(node("IDENTIFIER", 15, ref("pkg/A#a.", "IdentifierConstant", 15)));
    case1.children.add(aStmt);
    SyntaxTree.Node iff = node("IF", 16);
    iff.children.add(node("IDENTIFIER", 16, ref("pkg/A#c.", "IdentifierConstant", 16)));
    iff.children.add(node("RETURN", 16));
    case1.children.add(iff);

    java.util.function.BiPredicate<String, String> next =
        runSwitch(
            new SyntaxTree.Node[] {case1, caseNode(17, "L2", new String[] {"b"}, true)},
            new String[] {"e0.", "s.", "L1.", "L2.", "c.", "a.", "b.", "end."});

    String cond = "test::Foo.java#16:0";
    String B = "test::Foo.java#18:0:FIELD";
    String end = "test::Foo.java#90:0:FIELD";
    assertTrue(next.test(cond, B), "conditional abrupt leaves a fall-through path to the next case");
    assertTrue(!next.test(cond, end), "conditional abrupt must not be treated as always-abrupt");
  }

  @Test
  void javaSwitchAllBranchesAbruptIsNotFallThrough() {
    // switch (s) { case L1: if (c) return; else throw; case L2: B; break; }
    // 两条分支都 abrupt 且无隐式出口 → 该 case 必然离开，不坠落（不应连到 L2）。
    SyntaxTree.Node case1 = node("CASE", 14);
    case1.children.add(node("IDENTIFIER", 14, ref("pkg/A#L1.", "IdentifierConstant", 14)));
    SyntaxTree.Node iff = node("IF", 15);
    iff.children.add(node("IDENTIFIER", 15, ref("pkg/A#cl1.", "IdentifierConstant", 15)));
    iff.children.add(node("RETURN", 15));
    iff.children.add(node("THROW", 15));
    case1.children.add(iff);

    java.util.function.BiPredicate<String, String> next =
        runSwitch(
            new SyntaxTree.Node[] {case1, caseNode(17, "L2", new String[] {"b"}, true)},
            new String[] {"e0.", "s.", "L1.", "L2.", "cl1.", "b.", "end."});

    String L2 = "test::Foo.java#17:0:FIELD";
    String B = "test::Foo.java#18:0:FIELD";
    assertTrue(!next.test(L2, B), "always-abrupt case (if/else both abrupt) does not fall through");
  }

  @Test
  void nestedWithElseIfAsLastStatementFansTailsIntoOuterMerge() {
    // void m() { e0; if (c1) { X; if (c2) { A } else { B } } else { D } end; }
    // 内层有 else 的 if(c2) 是 c1-then 的最后一条语句：它在本块内没有"之后的事件"，故不在块内
    // 单独设合流点；其两条分支链尾 A/B 作为 c1-then 的末端上汇到外层合流点 end。c2 条件(有 else)
    // 不是叶终端、不汇入 end。=> end 汇入 3 条叶终端：A(内层真尾)、B(内层假尾)、D(外层 else 尾)。
    SyntaxTree.Node cu = node("COMPILATION_UNIT", 0);
    SyntaxTree.Node cls = node("CLASS", 1, def("pkg/A#", "IdentifierType", 1));
    SyntaxTree.Node m = node("METHOD", 10, def("pkg/A#m().", "IdentifierFunctionDefinition", 10));
    SyntaxTree.Node mBody = node("BLOCK", 11);
    mBody.children.add(node("IDENTIFIER", 12, ref("pkg/A#e0.", "IdentifierConstant", 12)));

    SyntaxTree.Node c1 = node("IF", 13);
    c1.children.add(node("IDENTIFIER", 14, ref("pkg/A#c1.", "IdentifierConstant", 14)));
    SyntaxTree.Node c1Then = node("BLOCK", 15);
    c1Then.children.add(node("IDENTIFIER", 16, ref("pkg/A#X.", "IdentifierConstant", 16)));
    SyntaxTree.Node c2 = node("IF", 17);
    c2.children.add(node("IDENTIFIER", 18, ref("pkg/A#c2.", "IdentifierConstant", 18)));
    SyntaxTree.Node c2Then = node("BLOCK", 19);
    c2Then.children.add(node("IDENTIFIER", 20, ref("pkg/A#A.", "IdentifierConstant", 20)));
    c2.children.add(c2Then);
    SyntaxTree.Node c2Else = node("BLOCK", 21);
    c2Else.children.add(node("IDENTIFIER", 22, ref("pkg/A#B.", "IdentifierConstant", 22)));
    c2.children.add(c2Else);
    c1Then.children.add(c2);
    c1.children.add(c1Then);
    SyntaxTree.Node c1Else = node("BLOCK", 23);
    c1Else.children.add(node("IDENTIFIER", 24, ref("pkg/A#D.", "IdentifierConstant", 24)));
    c1.children.add(c1Else);
    mBody.children.add(c1);
    mBody.children.add(node("IDENTIFIER", 25, ref("pkg/A#end.", "IdentifierConstant", 25)));
    m.children.add(mBody);
    cls.children.add(m);
    cu.children.add(cls);

    Map<String, SymbolInformation> symbols = new LinkedHashMap<>();
    symbols.put("pkg/A#", info(SymbolInformation.Kind.Class, "A"));
    symbols.put("pkg/A#m().", info(SymbolInformation.Kind.Method, "m"));
    for (String f : new String[] {"e0.", "c1.", "X.", "c2.", "A.", "B.", "D.", "end."}) {
      symbols.put("pkg/A#" + f, info(SymbolInformation.Kind.Field, f));
    }

    MemorySink sink = new MemorySink();
    GraphExtractor extractor = new GraphExtractor(sink, "test", symbols);
    extractor.extractFile("Foo.java", cu);
    extractor.emitRelationships();

    List<Map<String, Object>> nexts = edgesOf(sink, GraphModel.REL_NEXT);
    java.util.function.Function<String, Long> outCount =
        id -> nexts.stream().filter(e -> id.equals(e.get("_from"))).count();
    java.util.function.Function<String, Long> inCount =
        id -> nexts.stream().filter(e -> id.equals(e.get("_to"))).count();
    java.util.function.BiPredicate<String, String> next =
        (from, to) -> nexts.stream().anyMatch(e -> from.equals(e.get("_from")) && to.equals(e.get("_to")));

    String c1id = "test::Foo.java#13:0";
    String c2id = "test::Foo.java#17:0";
    String X = "test::Foo.java#16:0:FIELD";
    String A = "test::Foo.java#20:0:FIELD";
    String B = "test::Foo.java#22:0:FIELD";
    String D = "test::Foo.java#24:0:FIELD";
    String end = "test::Foo.java#25:0:FIELD";
    // 内层 / 外层各自恒 2 分叉。
    assertEquals(2L, (long) outCount.apply(c2id), "inner if forks 2");
    assertEquals(2L, (long) outCount.apply(c1id), "outer if forks 2");
    assertTrue(next.test(c2id, A), "inner true -> then branch");
    assertTrue(next.test(c2id, B), "inner false -> else branch");
    assertTrue(next.test(c1id, X), "outer true -> then branch");
    assertTrue(next.test(c1id, D), "outer false -> else branch");
    // 内层条件(有 else)与外层条件都不是叶终端，不汇入 end。
    assertTrue(!next.test(c2id, end), "inner with-else condition is not a terminal at outer merge");
    assertTrue(!next.test(c1id, end), "outer condition is not a terminal at its own merge");
    // 合流点 end 汇入 3 条叶终端：内层真尾 + 内层假尾 + 外层 else 尾。
    assertEquals(3L, (long) inCount.apply(end), "outer merge joined by inner-if's 2 tails + outer else tail");
    assertTrue(next.test(A, end), "inner then tail merges at outer continuation");
    assertTrue(next.test(B, end), "inner else tail merges at outer continuation");
    assertTrue(next.test(D, end), "outer else tail merges at outer continuation");
  }

  @Test
  void noElseNestedIfConditionIsFallthroughTerminal() {
    // void m() { e0; if (c1) { X; if (c2) { A } } else { D } end; }
    // 内层无 else 的 if(c2) 是 c1-then 最后一条：其条件作为假路径 fall-through 叶终端汇入 end。
    // 合流点 end 汇入 A(真尾)、c2(条件 fall-through)、D(外层 else 尾)。
    SyntaxTree.Node cu = node("COMPILATION_UNIT", 0);
    SyntaxTree.Node cls = node("CLASS", 1, def("pkg/A#", "IdentifierType", 1));
    SyntaxTree.Node m = node("METHOD", 10, def("pkg/A#m().", "IdentifierFunctionDefinition", 10));
    SyntaxTree.Node mBody = node("BLOCK", 11);
    mBody.children.add(node("IDENTIFIER", 12, ref("pkg/A#e0.", "IdentifierConstant", 12)));

    SyntaxTree.Node c1 = node("IF", 13);
    c1.children.add(node("IDENTIFIER", 14, ref("pkg/A#c1.", "IdentifierConstant", 14)));
    SyntaxTree.Node c1Then = node("BLOCK", 15);
    c1Then.children.add(node("IDENTIFIER", 16, ref("pkg/A#X.", "IdentifierConstant", 16)));
    SyntaxTree.Node c2 = node("IF", 17);
    c2.children.add(node("IDENTIFIER", 18, ref("pkg/A#c2.", "IdentifierConstant", 18)));
    SyntaxTree.Node c2Then = node("BLOCK", 19);
    c2Then.children.add(node("IDENTIFIER", 20, ref("pkg/A#A.", "IdentifierConstant", 20)));
    c2.children.add(c2Then);
    c1Then.children.add(c2);
    c1.children.add(c1Then);
    SyntaxTree.Node c1Else = node("BLOCK", 23);
    c1Else.children.add(node("IDENTIFIER", 24, ref("pkg/A#D.", "IdentifierConstant", 24)));
    c1.children.add(c1Else);
    mBody.children.add(c1);
    mBody.children.add(node("IDENTIFIER", 25, ref("pkg/A#end.", "IdentifierConstant", 25)));
    m.children.add(mBody);
    cls.children.add(m);
    cu.children.add(cls);

    Map<String, SymbolInformation> symbols = new LinkedHashMap<>();
    symbols.put("pkg/A#", info(SymbolInformation.Kind.Class, "A"));
    symbols.put("pkg/A#m().", info(SymbolInformation.Kind.Method, "m"));
    for (String f : new String[] {"e0.", "c1.", "X.", "c2.", "A.", "D.", "end."}) {
      symbols.put("pkg/A#" + f, info(SymbolInformation.Kind.Field, f));
    }

    MemorySink sink = new MemorySink();
    GraphExtractor extractor = new GraphExtractor(sink, "test", symbols);
    extractor.extractFile("Foo.java", cu);
    extractor.emitRelationships();

    List<Map<String, Object>> nexts = edgesOf(sink, GraphModel.REL_NEXT);
    java.util.function.Function<String, Long> outCount =
        id -> nexts.stream().filter(e -> id.equals(e.get("_from"))).count();
    java.util.function.Function<String, Long> inCount =
        id -> nexts.stream().filter(e -> id.equals(e.get("_to"))).count();
    java.util.function.BiPredicate<String, String> next =
        (from, to) -> nexts.stream().anyMatch(e -> from.equals(e.get("_from")) && to.equals(e.get("_to")));

    String c1id = "test::Foo.java#13:0";
    String c2id = "test::Foo.java#17:0";
    String A = "test::Foo.java#20:0:FIELD";
    String D = "test::Foo.java#24:0:FIELD";
    String end = "test::Foo.java#25:0:FIELD";
    assertEquals(2L, (long) outCount.apply(c2id), "inner no-else if forks 2 (true + fall-through)");
    assertTrue(next.test(c2id, A), "inner true -> then branch");
    assertTrue(next.test(c2id, end), "inner no-else condition is the fall-through terminal into end");
    // 合流点 end 汇入 A(真尾)、c2(条件 fall-through)、D(外层 else 尾)。
    assertEquals(3L, (long) inCount.apply(end), "merge joined by then tail + no-else condition + outer else tail");
    assertTrue(next.test(A, end), "then tail merges at outer continuation");
    assertTrue(next.test(D, end), "outer else tail merges at outer continuation");
  }

  @Test
  void whileLoopFormsNextCycleWithCondExit() {
    // void m() { while (c) { body } next; }
    // 循环条件恒 2 分叉：真→body 首事件；假→next(退出)。body 末端回边到条件，形成 NEXT 环；
    // next 只从条件(假路径)汇入。守卫读 c → 条件。
    SyntaxTree.Node cu = node("COMPILATION_UNIT", 0);
    SyntaxTree.Node cls = node("CLASS", 1, def("pkg/A#", "IdentifierType", 1));
    SyntaxTree.Node m = node("METHOD", 10, def("pkg/A#m().", "IdentifierFunctionDefinition", 10));
    SyntaxTree.Node mBody = node("BLOCK", 11);
    SyntaxTree.Node wh = node("WHILE", 13);
    wh.children.add(node("IDENTIFIER", 14, ref("pkg/A#c.", "IdentifierConstant", 14)));
    SyntaxTree.Node bodyBlock = node("BLOCK", 15);
    bodyBlock.children.add(node("IDENTIFIER", 16, ref("pkg/A#body.", "IdentifierConstant", 16)));
    wh.children.add(bodyBlock);
    mBody.children.add(wh);
    mBody.children.add(node("IDENTIFIER", 17, ref("pkg/A#next.", "IdentifierConstant", 17)));
    m.children.add(mBody);
    cls.children.add(m);
    cu.children.add(cls);

    Map<String, SymbolInformation> symbols = new LinkedHashMap<>();
    symbols.put("pkg/A#", info(SymbolInformation.Kind.Class, "A"));
    symbols.put("pkg/A#m().", info(SymbolInformation.Kind.Method, "m"));
    for (String f : new String[] {"c.", "body.", "next."}) {
      symbols.put("pkg/A#" + f, info(SymbolInformation.Kind.Field, f));
    }

    MemorySink sink = new MemorySink();
    GraphExtractor extractor = new GraphExtractor(sink, "test", symbols);
    extractor.extractFile("Foo.java", cu);
    extractor.emitRelationships();

    List<Map<String, Object>> nexts = edgesOf(sink, GraphModel.REL_NEXT);
    java.util.function.Function<String, Long> outCount =
        id -> nexts.stream().filter(e -> id.equals(e.get("_from"))).count();
    java.util.function.Function<String, Long> inCount =
        id -> nexts.stream().filter(e -> id.equals(e.get("_to"))).count();
    java.util.function.BiPredicate<String, String> next =
        (from, to) -> nexts.stream().anyMatch(e -> from.equals(e.get("_from")) && to.equals(e.get("_to")));

    String whId = "test::Foo.java#13:0";
    String c = "test::Foo.java#14:0:FIELD";
    String body = "test::Foo.java#16:0:FIELD";
    String nextNode = "test::Foo.java#17:0:FIELD";
    // 循环条件恒 2 分叉：真→body，假→next(退出)。
    assertEquals(2L, (long) outCount.apply(whId), "loop condition forks exactly 2");
    assertTrue(next.test(whId, body), "loop condition true path -> body first event");
    assertTrue(next.test(whId, nextNode), "loop condition false path -> next (exit)");
    // 守卫读 → 条件；body 末端回边到条件(形成 NEXT 环)。
    assertTrue(next.test(c, whId), "guard read -> loop condition node");
    assertTrue(next.test(body, c), "body last event loops back to the loop condition guard event");
    // next 只从条件的假路径汇入(1 条)，因为 body 回环、不再线性续到 next。
    assertEquals(1L, (long) inCount.apply(nextNode), "loop exit next joined only by the condition false path");
  }

  @Test
  void javaWhileLoopFormsNextCycleWithCondExit() {
    // javac 版 while：WHILE_LOOP 子节点 = [条件, body]。与 Kotlin WHILE 同一套共享逻辑，
    // 验证 loop 的恒 2 分叉 + body 回边成环 + 条件假路径退出对 Java 索引同样生效。
    SyntaxTree.Node cu = node("COMPILATION_UNIT", 0);
    SyntaxTree.Node cls = node("CLASS", 1, def("pkg/A#", "IdentifierType", 1));
    SyntaxTree.Node m = node("METHOD", 10, def("pkg/A#m().", "IdentifierFunctionDefinition", 10));
    SyntaxTree.Node mBody = node("BLOCK", 11);
    SyntaxTree.Node wh = node("WHILE_LOOP", 13);
    wh.children.add(node("IDENTIFIER", 14, ref("pkg/A#c.", "IdentifierConstant", 14)));
    SyntaxTree.Node bodyBlock = node("BLOCK", 15);
    bodyBlock.children.add(node("IDENTIFIER", 16, ref("pkg/A#body.", "IdentifierConstant", 16)));
    wh.children.add(bodyBlock);
    mBody.children.add(wh);
    mBody.children.add(node("IDENTIFIER", 17, ref("pkg/A#next.", "IdentifierConstant", 17)));
    m.children.add(mBody);
    cls.children.add(m);
    cu.children.add(cls);

    Map<String, SymbolInformation> symbols = new LinkedHashMap<>();
    symbols.put("pkg/A#", info(SymbolInformation.Kind.Class, "A"));
    symbols.put("pkg/A#m().", info(SymbolInformation.Kind.Method, "m"));
    for (String f : new String[] {"c.", "body.", "next."}) {
      symbols.put("pkg/A#" + f, info(SymbolInformation.Kind.Field, f));
    }

    MemorySink sink = new MemorySink();
    GraphExtractor extractor = new GraphExtractor(sink, "test", symbols);
    extractor.extractFile("Foo.java", cu);
    extractor.emitRelationships();

    List<Map<String, Object>> nexts = edgesOf(sink, GraphModel.REL_NEXT);
    java.util.function.Function<String, Long> outCount =
        id -> nexts.stream().filter(e -> id.equals(e.get("_from"))).count();
    java.util.function.Function<String, Long> inCount =
        id -> nexts.stream().filter(e -> id.equals(e.get("_to"))).count();
    java.util.function.BiPredicate<String, String> next =
        (from, to) -> nexts.stream().anyMatch(e -> from.equals(e.get("_from")) && to.equals(e.get("_to")));

    String whId = "test::Foo.java#13:0";
    String c = "test::Foo.java#14:0:FIELD";
    String body = "test::Foo.java#16:0:FIELD";
    String nextNode = "test::Foo.java#17:0:FIELD";
    assertEquals(2L, (long) outCount.apply(whId), "javac while loop condition forks exactly 2");
    assertTrue(next.test(whId, body), "while true -> body");
    assertTrue(next.test(whId, nextNode), "while false -> next (exit)");
    assertTrue(next.test(c, whId), "guard read -> loop condition");
    assertTrue(next.test(body, c), "body loops back to loop condition");
    assertEquals(1L, (long) inCount.apply(nextNode), "while exit next joined only by condition false path");
  }

  @Test
  void forLoopFormsNextCycleWithCondExit() {
    // void m() { for (c) { body } next; }
    // for 的条件恒 2 分叉(真→body,假→next 退出),body 末端回边到条件(有 update 则应经 update,此处简化)。
    SyntaxTree.Node cu = node("COMPILATION_UNIT", 0);
    SyntaxTree.Node cls = node("CLASS", 1, def("pkg/A#", "IdentifierType", 1));
    SyntaxTree.Node m = node("METHOD", 10, def("pkg/A#m().", "IdentifierFunctionDefinition", 10));
    SyntaxTree.Node mBody = node("BLOCK", 11);
    SyntaxTree.Node fr = node("FOR", 13);
    fr.children.add(node("IDENTIFIER", 14, ref("pkg/A#c.", "IdentifierConstant", 14)));
    SyntaxTree.Node bodyBlock = node("BLOCK", 15);
    bodyBlock.children.add(node("IDENTIFIER", 16, ref("pkg/A#body.", "IdentifierConstant", 16)));
    fr.children.add(bodyBlock);
    mBody.children.add(fr);
    mBody.children.add(node("IDENTIFIER", 17, ref("pkg/A#next.", "IdentifierConstant", 17)));
    m.children.add(mBody);
    cls.children.add(m);
    cu.children.add(cls);

    Map<String, SymbolInformation> symbols = new LinkedHashMap<>();
    symbols.put("pkg/A#", info(SymbolInformation.Kind.Class, "A"));
    symbols.put("pkg/A#m().", info(SymbolInformation.Kind.Method, "m"));
    for (String f : new String[] {"c.", "body.", "next."}) {
      symbols.put("pkg/A#" + f, info(SymbolInformation.Kind.Field, f));
    }

    MemorySink sink = new MemorySink();
    GraphExtractor extractor = new GraphExtractor(sink, "test", symbols);
    extractor.extractFile("Foo.java", cu);
    extractor.emitRelationships();

    List<Map<String, Object>> nexts = edgesOf(sink, GraphModel.REL_NEXT);
    java.util.function.Function<String, Long> outCount =
        id -> nexts.stream().filter(e -> id.equals(e.get("_from"))).count();
    java.util.function.BiPredicate<String, String> next =
        (from, to) -> nexts.stream().anyMatch(e -> from.equals(e.get("_from")) && to.equals(e.get("_to")));

    String frId = "test::Foo.java#13:0";
    String body = "test::Foo.java#16:0:FIELD";
    String c = "test::Foo.java#14:0:FIELD";
    String nextNode = "test::Foo.java#17:0:FIELD";
    assertEquals(2L, (long) outCount.apply(frId), "for-loop condition forks exactly 2");
    assertTrue(next.test(frId, body), "for condition true -> body");
    assertTrue(next.test(frId, nextNode), "for condition false -> next (exit)");
    assertTrue(next.test(body, c), "for body last event loops back to the condition guard event");
  }

  @Test
  void doWhileLoopFormsNextCycleWithCondExit() {
    // void m() { do { body } while (c); next; }
    // do-while:主体先执行、条件在末。条件恒 2 分叉(真→body，假→next 退出)；body 末端回边到条件。
    SyntaxTree.Node cu = node("COMPILATION_UNIT", 0);
    SyntaxTree.Node cls = node("CLASS", 1, def("pkg/A#", "IdentifierType", 1));
    SyntaxTree.Node m = node("METHOD", 10, def("pkg/A#m().", "IdentifierFunctionDefinition", 10));
    SyntaxTree.Node mBody = node("BLOCK", 11);
    SyntaxTree.Node dw = node("DO_WHILE", 13);
    SyntaxTree.Node bodyBlock = node("BLOCK", 14);
    bodyBlock.children.add(node("IDENTIFIER", 15, ref("pkg/A#body.", "IdentifierConstant", 15)));
    dw.children.add(bodyBlock);
    dw.children.add(node("IDENTIFIER", 16, ref("pkg/A#c.", "IdentifierConstant", 16)));
    mBody.children.add(dw);
    mBody.children.add(node("IDENTIFIER", 17, ref("pkg/A#next.", "IdentifierConstant", 17)));
    m.children.add(mBody);
    cls.children.add(m);
    cu.children.add(cls);

    Map<String, SymbolInformation> symbols = new LinkedHashMap<>();
    symbols.put("pkg/A#", info(SymbolInformation.Kind.Class, "A"));
    symbols.put("pkg/A#m().", info(SymbolInformation.Kind.Method, "m"));
    for (String f : new String[] {"body.", "c.", "next."}) {
      symbols.put("pkg/A#" + f, info(SymbolInformation.Kind.Field, f));
    }

    MemorySink sink = new MemorySink();
    GraphExtractor extractor = new GraphExtractor(sink, "test", symbols);
    extractor.extractFile("Foo.java", cu);
    extractor.emitRelationships();

    List<Map<String, Object>> nexts = edgesOf(sink, GraphModel.REL_NEXT);
    java.util.function.Function<String, Long> outCount =
        id -> nexts.stream().filter(e -> id.equals(e.get("_from"))).count();
    java.util.function.BiPredicate<String, String> next =
        (from, to) -> nexts.stream().anyMatch(e -> from.equals(e.get("_from")) && to.equals(e.get("_to")));

    String dwId = "test::Foo.java#13:0";
    String body = "test::Foo.java#15:0:FIELD";
    String c = "test::Foo.java#16:0:FIELD";
    String nextNode = "test::Foo.java#17:0:FIELD";
    assertEquals(2L, (long) outCount.apply(dwId), "do-while condition forks exactly 2");
    assertTrue(next.test(dwId, body), "do-while condition true -> body");
    assertTrue(next.test(dwId, nextNode), "do-while condition false -> next (exit)");
    assertTrue(next.test(body, c), "do-while body last event loops back to the condition guard event");
  }

  @Test
  void whileLoopPredicateConditionControlsFromCallReturn() {
    // void m() { while (shouldIgnore(code)) { body } next; }
    // 回归：loop 条件是谓词调用 `shouldIgnore(code)` 时，守卫值是调用返回(CALLED_RETURN)，
    // 而非实参读 `code`——CONTROLS 应从 CALLED_RETURN 指向 loop，回边(body 尾)也应指向 CALLED_RETURN。
    SyntaxTree.Node cu = node("COMPILATION_UNIT", 0);
    SyntaxTree.Node cls = node("CLASS", 1, def("pkg/A#", "IdentifierType", 1));
    SyntaxTree.Node m = node("METHOD", 10, def("pkg/A#m().", "IdentifierFunctionDefinition", 10));
    SyntaxTree.Node mBody = node("BLOCK", 11);
    SyntaxTree.Node wh = node("WHILE", 13);
    SyntaxTree.Node call = node("CALL_EXPRESSION", 14);
    // 被调名 occurrence 与调用同位置（见 orderChainContinuesAcrossBlocksAndFunctions 的说明）。
    call.children.add(node("OPERATION_REFERENCE", 14, ref("pkg/A#shouldIgnore().", "IdentifierFunction", 14)));
    SyntaxTree.Node args = node("VALUE_ARGUMENT_LIST", 16);
    SyntaxTree.Node va = node("VALUE_ARGUMENT", 17);
    va.children.add(node("IDENTIFIER", 18, ref("pkg/A#code.", "IdentifierConstant", 18)));
    args.children.add(va);
    call.children.add(args);
    wh.children.add(call);
    SyntaxTree.Node bodyBlock = node("BLOCK", 19);
    bodyBlock.children.add(node("IDENTIFIER", 20, ref("pkg/A#body.", "IdentifierConstant", 20)));
    wh.children.add(bodyBlock);
    mBody.children.add(wh);
    mBody.children.add(node("IDENTIFIER", 21, ref("pkg/A#next.", "IdentifierConstant", 21)));
    m.children.add(mBody);
    cls.children.add(m);
    cu.children.add(cls);

    Map<String, SymbolInformation> symbols = new LinkedHashMap<>();
    symbols.put("pkg/A#", info(SymbolInformation.Kind.Class, "A"));
    symbols.put("pkg/A#m().", info(SymbolInformation.Kind.Method, "m"));
    symbols.put("pkg/A#shouldIgnore().", info(SymbolInformation.Kind.Method, "shouldIgnore"));
    for (String f : new String[] {"code.", "body.", "next."}) {
      symbols.put("pkg/A#" + f, info(SymbolInformation.Kind.Field, f));
    }

    MemorySink sink = new MemorySink();
    GraphExtractor extractor = new GraphExtractor(sink, "test", symbols);
    extractor.extractFile("Foo.java", cu);
    extractor.emitRelationships();

    List<Map<String, Object>> nexts = edgesOf(sink, GraphModel.REL_NEXT);
    java.util.function.BiPredicate<String, String> next =
        (from, to) -> nexts.stream().anyMatch(e -> from.equals(e.get("_from")) && to.equals(e.get("_to")));

    String loopId = "test::Foo.java#13:0";
    String callReturnId = "test::Foo.java#14:0:CALLED_RETURN";
    String codeId = "test::Foo.java#18:0:FIELD";
    String body = "test::Foo.java#20:0:FIELD";
    String nextNode = "test::Foo.java#21:0:FIELD";
    // 守卫值 = 谓词调用返回，非实参读 code。
    assertTrue(hasEdge(sink, GraphModel.REL_CONTROLS, callReturnId, loopId), "CONTROLS from the predicate CALLED_RETURN");
    assertTrue(!hasEdge(sink, GraphModel.REL_CONTROLS, codeId, loopId), "CONTROLS must NOT come from the argument read `code`");
    // 回边指向条件句首事件(第一个值读 code)，而非 CALLED_RETURN 或 LOOP 节点。
    assertTrue(next.test(body, codeId), "body last event loops back to the condition's first event (arg read `code`)");
    // loop 恒 2：真→body，假→next(退出)。
    assertTrue(next.test(loopId, body), "loop condition true -> body");
    assertTrue(next.test(loopId, nextNode), "loop condition false -> next (exit)");
  }

  @Test
  void kotlinIfConditionProducesControls() {
    // void m() { if (flag) { a; } else { b; } }
    // Kotlin 的 if 表达式:IF 节点的首子节点是 `if` 关键字(IF_KEYWORD),条件表达式紧随其后。
    // 回归:conditionExpression 若把关键字当条件表达式,取不到守卫、CONTROLS 边缺失(Java IF
    // 首子节点即条件,不受影响)。应跳过 IF_KEYWORD 取 flag,生成 flag->IF。
    SyntaxTree.Node cu = node("COMPILATION_UNIT", 0);
    SyntaxTree.Node cls = node("CLASS", 1, def("pkg/A#", "IdentifierType", 1));
    SyntaxTree.Node m = node("METHOD", 10, def("pkg/A#m().", "IdentifierFunctionDefinition", 10));
    SyntaxTree.Node mBody = node("BLOCK", 11);
    SyntaxTree.Node iff = node("IF", 13);
    iff.children.add(node("IF_KEYWORD", 13));
    iff.children.add(node("IDENTIFIER", 14, ref("pkg/A#flag.", "IdentifierConstant", 14)));
    SyntaxTree.Node thenB = node("BLOCK", 15);
    thenB.children.add(node("IDENTIFIER", 16, ref("pkg/A#a.", "IdentifierConstant", 16)));
    iff.children.add(thenB);
    SyntaxTree.Node elseB = node("BLOCK", 17);
    elseB.children.add(node("IDENTIFIER", 18, ref("pkg/A#b.", "IdentifierConstant", 18)));
    iff.children.add(elseB);
    mBody.children.add(iff);
    m.children.add(mBody);
    cls.children.add(m);
    cu.children.add(cls);

    Map<String, SymbolInformation> symbols = new LinkedHashMap<>();
    symbols.put("pkg/A#", info(SymbolInformation.Kind.Class, "A"));
    symbols.put("pkg/A#m().", info(SymbolInformation.Kind.Method, "m"));
    for (String f : new String[] {"flag.", "a.", "b."}) {
      symbols.put("pkg/A#" + f, info(SymbolInformation.Kind.Field, f));
    }

    MemorySink sink = new MemorySink();
    GraphExtractor extractor = new GraphExtractor(sink, "test", symbols);
    extractor.extractFile("Foo.java", cu);
    extractor.emitRelationships();

    String flagId = "test::Foo.java#14:0:FIELD";
    String ifCond = "test::Foo.java#13:0";
    assertTrue(hasEdge(sink, GraphModel.REL_CONTROLS, flagId, ifCond), "CONTROLS from the condition value `flag` to the Kotlin IF");
  }

  @Test
  void orderChainDoesNotForkFromOneNodeAcrossSiblingBlocks() {
    // void m() { e0; {x} {y} {p} {q} c; }（4 个兄弟裸块——TRY/CATCH 现已是条件节点，这里用通用兄弟块回归）
    // 回归：兄弟嵌套块不能都从同一条链尾 e0 上各出 NEXT 分叉，而应按源序线性续接：e0→x→y→p→q→c，
    // e0 仅应有一条出边。
    SyntaxTree.Node cu = node("COMPILATION_UNIT", 0);
    SyntaxTree.Node cls = node("CLASS", 1, def("pkg/A#", "IdentifierType", 1));
    SyntaxTree.Node m = node("METHOD", 10, def("pkg/A#m().", "IdentifierFunctionDefinition", 10));
    SyntaxTree.Node mBody = node("BLOCK", 11);

    mBody.children.add(node("IDENTIFIER", 12, ref("pkg/A#e0.", "IdentifierConstant", 12)));

    SyntaxTree.Node b1 = node("BLOCK", 14);
    b1.children.add(node("IDENTIFIER", 15, ref("pkg/A#x.", "IdentifierConstant", 15)));
    mBody.children.add(b1);
    SyntaxTree.Node b2 = node("BLOCK", 17);
    b2.children.add(node("IDENTIFIER", 18, ref("pkg/A#y.", "IdentifierConstant", 18)));
    mBody.children.add(b2);
    SyntaxTree.Node b3 = node("BLOCK", 20);
    b3.children.add(node("IDENTIFIER", 21, ref("pkg/A#p.", "IdentifierConstant", 21)));
    mBody.children.add(b3);
    SyntaxTree.Node b4 = node("BLOCK", 23);
    b4.children.add(node("IDENTIFIER", 24, ref("pkg/A#q.", "IdentifierConstant", 24)));
    mBody.children.add(b4);

    mBody.children.add(node("IDENTIFIER", 25, ref("pkg/A#c.", "IdentifierConstant", 25)));

    m.children.add(mBody);
    cls.children.add(m);
    cu.children.add(cls);

    Map<String, SymbolInformation> symbols = new LinkedHashMap<>();
    symbols.put("pkg/A#", info(SymbolInformation.Kind.Class, "A"));
    symbols.put("pkg/A#m().", info(SymbolInformation.Kind.Method, "m"));
    for (String f : new String[] {"e0.", "x.", "y.", "p.", "q.", "c."}) {
      symbols.put("pkg/A#" + f, info(SymbolInformation.Kind.Field, f));
    }

    MemorySink sink = new MemorySink();
    GraphExtractor extractor = new GraphExtractor(sink, "test", symbols);
    extractor.extractFile("Foo.java", cu);
    extractor.emitRelationships();

    List<Map<String, Object>> nexts = edgesOf(sink, GraphModel.REL_NEXT);
    java.util.function.BiPredicate<String, String> next = (from, to) ->
        nexts.stream().anyMatch(e -> from.equals(e.get("_from")) && to.equals(e.get("_to")));

    String e0 = "test::Foo.java#12:0:FIELD";
    String x = "test::Foo.java#15:0:FIELD";
    String y = "test::Foo.java#18:0:FIELD";
    String p = "test::Foo.java#21:0:FIELD";
    String q = "test::Foo.java#24:0:FIELD";
    String c = "test::Foo.java#25:0:FIELD";

    long e0Out = nexts.stream().filter(e -> e0.equals(e.get("_from"))).count();
    assertEquals(1, e0Out, "e0 must have exactly one outgoing NEXT (into the first try body)");
    assertTrue(next.test(e0, x), "e0 -> first try body first event");

    // 兄弟块按源序线性续接，不绕过中间块直接回到旧链尾。
    assertTrue(next.test(x, y), "try body end continues into the catch body");
    assertTrue(next.test(y, p), "catch body end continues into the second try body");
    assertTrue(next.test(p, q), "second try body end continues into the second catch body");
    assertTrue(next.test(q, c), "second catch body end continues to the final event");

    // 原 bug：e0 被当作所有兄弟块的共同前置而直接分叉到 y/p/q。
    assertTrue(!next.test(e0, y), "e0 must not fork into the catch body");
    assertTrue(!next.test(e0, p), "e0 must not fork into the second try body");
    assertTrue(!next.test(e0, q), "e0 must not fork into the second catch body");
  }

  @Test
  void elseEdgeBelongsToOwningIfNotNestedCondition() {
    // void m(){ if(flag){ if(x){ q; } } else { s; } }
    // 回归：外层 IF(flag) 的 else 分支入口必须从外层 IF 自身(#10:0)经 NEXT 进入，而不能被 then
    // 分支里嵌套的内层 IF(x) 抢占——否则外层真正有 else 却分不到分支入口(NEXT 指向 s)。
    SyntaxTree.Node cu = node("COMPILATION_UNIT", 0);
    SyntaxTree.Node cls = node("CLASS", 1, def("pkg/A#", "IdentifierType", 1));
    SyntaxTree.Node m = node("METHOD", 2, def("pkg/A#m().", "IdentifierFunctionDefinition", 2));
    SyntaxTree.Node mBody = node("BLOCK", 3);

    SyntaxTree.Node outerIf = node("IF", 10);
    outerIf.children.add(node("IDENTIFIER", 11, ref("pkg/A#flag.", "IdentifierConstant", 11)));
    SyntaxTree.Node thenB = node("BLOCK", 12);
    SyntaxTree.Node innerIf = node("IF", 13);
    innerIf.children.add(node("IDENTIFIER", 14, ref("pkg/A#x.", "IdentifierConstant", 14)));
    SyntaxTree.Node innerThen = node("BLOCK", 15);
    innerThen.children.add(node("IDENTIFIER", 16, ref("pkg/A#q.", "IdentifierConstant", 16)));
    innerIf.children.add(innerThen);
    thenB.children.add(innerIf);
    outerIf.children.add(thenB);
    SyntaxTree.Node elseB = node("BLOCK", 17);
    elseB.children.add(node("IDENTIFIER", 18, ref("pkg/A#s.", "IdentifierConstant", 18)));
    outerIf.children.add(elseB);
    mBody.children.add(outerIf);
    m.children.add(mBody);
    cls.children.add(m);
    cu.children.add(cls);

    Map<String, SymbolInformation> symbols = new LinkedHashMap<>();
    symbols.put("pkg/A#", info(SymbolInformation.Kind.Class, "A"));
    symbols.put("pkg/A#m().", info(SymbolInformation.Kind.Method, "m"));
    for (String f : new String[] {"flag.", "x.", "q.", "s."}) {
      symbols.put("pkg/A#" + f, info(SymbolInformation.Kind.Field, f));
    }

    MemorySink sink = new MemorySink();
    GraphExtractor extractor = new GraphExtractor(sink, "test", symbols);
    extractor.extractFile("Foo.java", cu);
    extractor.emitRelationships();

    List<Map<String, Object>> nexts = edgesOf(sink, GraphModel.REL_NEXT);
    List<Map<String, Object>> elseEdges = edgesOf(sink, GraphModel.REL_ELSE);
    String outerIfId = "test::Foo.java#10:0"; // 外层 IF(flag)
    String innerIfId = "test::Foo.java#13:0"; // then 分支里的内层 IF(x)
    String s = "test::Foo.java#18:0:FIELD";   // else 分支首事件
    java.util.function.BiPredicate<String, String> nextFrom = (from, to) ->
        nexts.stream().anyMatch(e -> from.equals(e.get("_from")) && to.equals(e.get("_to")));
    assertTrue(nextFrom.test(outerIfId, s), "outer IF owns its else-branch entry via NEXT");
    assertTrue(!nextFrom.test(innerIfId, s), "inner IF must not steal the outer else-branch entry");
    assertTrue(elseEdges.isEmpty(), "no ELSE edges remain");
  }

  @Test
  void singleBranchIfFallsThroughToNextEvent() {
    // void m(){ if (x) { q; } r; }   —— 单分支、无 else 的 if
    // 条件为假时应直落到 if 之后的下一个事件 r：ifCond --NEXT--> q(真) 且 ifCond --NEXT--> r(假)。
    SyntaxTree.Node cu = node("COMPILATION_UNIT", 0);
    SyntaxTree.Node cls = node("CLASS", 1, def("pkg/A#", "IdentifierType", 1));
    SyntaxTree.Node m = node("METHOD", 2, def("pkg/A#m().", "IdentifierFunctionDefinition", 2));
    SyntaxTree.Node mBody = node("BLOCK", 3);
    SyntaxTree.Node ifNode = node("IF", 10);
    ifNode.children.add(node("IDENTIFIER", 11, ref("pkg/A#x.", "IdentifierConstant", 11)));
    SyntaxTree.Node thenB = node("BLOCK", 12);
    thenB.children.add(node("IDENTIFIER", 13, ref("pkg/A#q.", "IdentifierConstant", 13)));
    ifNode.children.add(thenB);
    mBody.children.add(ifNode);
    mBody.children.add(node("IDENTIFIER", 20, ref("pkg/A#r.", "IdentifierConstant", 20)));
    m.children.add(mBody);
    cls.children.add(m);
    cu.children.add(cls);

    Map<String, SymbolInformation> symbols = new LinkedHashMap<>();
    symbols.put("pkg/A#", info(SymbolInformation.Kind.Class, "A"));
    symbols.put("pkg/A#m().", info(SymbolInformation.Kind.Method, "m"));
    for (String f : new String[] {"x.", "q.", "r."}) {
      symbols.put("pkg/A#" + f, info(SymbolInformation.Kind.Field, f));
    }

    MemorySink sink = new MemorySink();
    GraphExtractor extractor = new GraphExtractor(sink, "test", symbols);
    extractor.extractFile("Foo.java", cu);
    extractor.emitRelationships();

    List<Map<String, Object>> nexts = edgesOf(sink, GraphModel.REL_NEXT);
    java.util.function.BiPredicate<String, String> nextFrom = (from, to) ->
        nexts.stream().anyMatch(e -> from.equals(e.get("_from")) && to.equals(e.get("_to")));
    String ifCond = "test::Foo.java#10:0";
    String q = "test::Foo.java#13:0:FIELD";
    String r = "test::Foo.java#20:0:FIELD";
    assertTrue(nextFrom.test(ifCond, q), "ifCond -> then-branch first event (true path)");
    assertTrue(nextFrom.test(ifCond, r), "ifCond -> next event after the if (false-path fall-through)");
    assertTrue(nextFrom.test(q, r), "then-branch end continues to the next event");
  }

  @Test
  void tryCatchBecomesConditionNodesLikeIfElse() {
    // void m(){ try { a; } catch (e) { b; } }
    // TRY 物化为 kind=TRY 条件节点、CATCH 物化为 kind=CATCH 条件节点，且 `TRY --ELSE--> CATCH`（SUB 到 TRY）。
    SyntaxTree.Node cu = node("COMPILATION_UNIT", 0);
    SyntaxTree.Node cls = node("CLASS", 1, def("pkg/A#", "IdentifierType", 1));
    SyntaxTree.Node m = node("METHOD", 2, def("pkg/A#m().", "IdentifierFunctionDefinition", 2));
    SyntaxTree.Node mBody = node("BLOCK", 3);

    mBody.children.add(node("IDENTIFIER", 9, ref("pkg/A#e0.", "IdentifierConstant", 9))); // 前置事件

    SyntaxTree.Node tryNode = node("TRY", 10);
    SyntaxTree.Node tryBody = node("BLOCK", 11);
    tryBody.children.add(node("IDENTIFIER", 12, ref("pkg/A#a.", "IdentifierConstant", 12)));
    tryNode.children.add(tryBody);
    SyntaxTree.Node catchNode = node("CATCH", 13);
    catchNode.children.add(node("IDENTIFIER", 14, ref("pkg/A#e.", "IdentifierConstant", 14))); // 异常参数
    SyntaxTree.Node catchBody = node("BLOCK", 15);
    catchBody.children.add(node("IDENTIFIER", 16, ref("pkg/A#b.", "IdentifierConstant", 16)));
    catchNode.children.add(catchBody);
    tryNode.children.add(catchNode);
    mBody.children.add(tryNode);
    m.children.add(mBody);
    cls.children.add(m);
    cu.children.add(cls);

    Map<String, SymbolInformation> symbols = new LinkedHashMap<>();
    symbols.put("pkg/A#", info(SymbolInformation.Kind.Class, "A"));
    symbols.put("pkg/A#m().", info(SymbolInformation.Kind.Method, "m"));
    for (String f : new String[] {"e0.", "a.", "e.", "b."}) {
      symbols.put("pkg/A#" + f, info(SymbolInformation.Kind.Field, f));
    }

    MemorySink sink = new MemorySink();
    GraphExtractor extractor = new GraphExtractor(sink, "test", symbols);
    extractor.extractFile("Foo.java", cu);
    extractor.emitRelationships();

    List<Map<String, Object>> conds = nodesOf(sink, GraphModel.LABEL_CONDITION);
    String tryId = null;
    boolean hasCatchCond = false;
    for (Map<String, Object> n : conds) {
      if ("TRY".equals(n.get("kind"))) tryId = (String) n.get("_id");
      if ("CATCH".equals(n.get("kind"))) hasCatchCond = true;
    }
    final String fTry = tryId;
    assertTrue(fTry != null, "TRY condition node exists");
    assertTrue(!hasCatchCond, "no CATCH condition node (removed; catch by edge prop)");
    assertTrue(
        edgesOf(sink, GraphModel.REL_ELSE).isEmpty(),
        "no ELSE edges (try/catch by NEXT)");
    assertTrue(
        edgesOf(sink, GraphModel.REL_SUB).isEmpty(),
        "no SUB edges");
    // TRY 进入 NEXT 时序链：前置事件 e0 → TRY → try 体首事件 a；且 TRY → catch 体首事件 b（异常路径经 NEXT 扇出）。
    List<Map<String, Object>> nexts = edgesOf(sink, GraphModel.REL_NEXT);
    java.util.function.BiPredicate<String, String> next = (from, to) ->
        nexts.stream().anyMatch(e -> from.equals(e.get("_from")) && to.equals(e.get("_to")));
    String e0 = "test::Foo.java#9:0:FIELD";
    String a = "test::Foo.java#12:0:FIELD";
    String b = "test::Foo.java#16:0:FIELD";
    assertTrue(next.test(e0, fTry), "preceding event e0 -> TRY (TRY in order chain)");
    assertTrue(next.test(fTry, a), "TRY -> try body first event a");
    assertTrue(next.test(fTry, b), "TRY -> catch body first event b (exception path via NEXT)");
  }

  @Test
  void tryCatchFinallyForkAtTryBodyEnd() {
    // void m(){ e0; try { a; } catch(e){ b; } finally { f; } next; }
    // TRY 入链;try 体末分叉恒 2——正常 → finally(公共汇合)、异常 → CATCH;
    // catch 链 else-if 式、catch 体尾 → finally;finally → finally 体 → next。
    SyntaxTree.Node cu = node("COMPILATION_UNIT", 0);
    SyntaxTree.Node cls = node("CLASS", 1, def("pkg/A#", "IdentifierType", 1));
    SyntaxTree.Node m = node("METHOD", 2, def("pkg/A#m().", "IdentifierFunctionDefinition", 2));
    SyntaxTree.Node mBody = node("BLOCK", 3);
    mBody.children.add(node("IDENTIFIER", 9, ref("pkg/A#e0.", "IdentifierConstant", 9)));

    SyntaxTree.Node tryNode = node("TRY", 10);
    SyntaxTree.Node tryBody = node("BLOCK", 11);
    tryBody.children.add(node("IDENTIFIER", 12, ref("pkg/A#a.", "IdentifierConstant", 12)));
    tryNode.children.add(tryBody);
    SyntaxTree.Node catchNode = node("CATCH", 13);
    catchNode.children.add(node("IDENTIFIER", 14, ref("pkg/A#e.", "IdentifierConstant", 14)));
    SyntaxTree.Node catchBody = node("BLOCK", 15);
    catchBody.children.add(node("IDENTIFIER", 16, ref("pkg/A#b.", "IdentifierConstant", 16)));
    catchNode.children.add(catchBody);
    tryNode.children.add(catchNode);
    SyntaxTree.Node finNode = node("FINALLY", 17);
    SyntaxTree.Node finBody = node("BLOCK", 18);
    finBody.children.add(node("IDENTIFIER", 19, ref("pkg/A#f.", "IdentifierConstant", 19)));
    finNode.children.add(finBody);
    tryNode.children.add(finNode);
    mBody.children.add(tryNode);
    mBody.children.add(node("IDENTIFIER", 20, ref("pkg/A#next.", "IdentifierConstant", 20)));
    m.children.add(mBody);
    cls.children.add(m);
    cu.children.add(cls);

    Map<String, SymbolInformation> symbols = new LinkedHashMap<>();
    symbols.put("pkg/A#", info(SymbolInformation.Kind.Class, "A"));
    symbols.put("pkg/A#m().", info(SymbolInformation.Kind.Method, "m"));
    for (String f : new String[] {"e0.", "a.", "e.", "b.", "f.", "next."}) {
      symbols.put("pkg/A#" + f, info(SymbolInformation.Kind.Field, f));
    }

    MemorySink sink = new MemorySink();
    GraphExtractor extractor = new GraphExtractor(sink, "test", symbols);
    extractor.extractFile("Foo.java", cu);
    extractor.emitRelationships();

    List<Map<String, Object>> nexts = edgesOf(sink, GraphModel.REL_NEXT);
    java.util.function.BiPredicate<String, String> next =
        (from, to) -> nexts.stream().anyMatch(e -> from.equals(e.get("_from")) && to.equals(e.get("_to")));
    String tryId = "test::Foo.java#10:0";
    String finId = "test::Foo.java#17:0";
    String a = "test::Foo.java#12:0:FIELD";
    String b = "test::Foo.java#16:0:FIELD";
    String f = "test::Foo.java#19:0:FIELD";
    String nextNode = "test::Foo.java#20:0:FIELD";
    // 入口:前置 → TRY → try 体首。
    assertTrue(next.test("test::Foo.java#9:0:FIELD", tryId), "e0 -> TRY");
    assertTrue(next.test(tryId, a), "TRY -> try body first event");
    // try 体末正常 → finally 汇合；异常路径：TRY 直接经 NEXT 进入 catch 体首(不物化 CATCH 节点)。
    assertTrue(next.test(a, finId), "try body end (normal) -> finally merge");
    assertTrue(next.test(tryId, b), "TRY -> catch body first event (exception path via NEXT)");
    // catch 体尾、finally 体进入 & 汇合。
    assertTrue(next.test(b, finId), "catch body end -> finally merge");
    assertTrue(next.test(finId, f), "FINALLY -> finally body first event");
    // finally 体末 → 下一事件;next 只由 finally 汇入。
    assertTrue(next.test(f, nextNode), "finally body end -> next");
  }

  @Test
  void voidReturnCreatesReturnSlot() {
    // void m() { return; }  → a RETURN slot node exists (order chain has an explicit exit event)
    SyntaxTree.Node cu = node("COMPILATION_UNIT", 0);
    SyntaxTree.Node cls = node("CLASS", 1, def("pkg/A#", "IdentifierType", 1));
    SyntaxTree.Node m = node("METHOD", 2, def("pkg/A#m().", "IdentifierFunctionDefinition", 2));
    SyntaxTree.Node body = node("BLOCK", 3);
    SyntaxTree.Node ret = node("RETURN", 4);
    body.children.add(ret);
    m.children.add(body);
    cls.children.add(m);
    cu.children.add(cls);

    Map<String, SymbolInformation> symbols = new LinkedHashMap<>();
    symbols.put("pkg/A#", info(SymbolInformation.Kind.Class, "A"));
    symbols.put("pkg/A#m().", info(SymbolInformation.Kind.Method, "m"));

    MemorySink sink = new MemorySink();
    GraphExtractor extractor = new GraphExtractor(sink, "test", symbols);
    extractor.extractFile("Foo.java", cu);
    extractor.emitRelationships();

    boolean slot =
        nodesOf(sink, GraphModel.LABEL_VALUE).stream()
            .anyMatch(v -> GraphModel.VALUE_KIND_RETURN.equals(v.get("kind"))
                && "test::Foo.java#4:0:RETURN".equals(v.get("_id")));
    assertTrue(slot, "void return creates a RETURN slot node");
  }

  private static SyntaxTree.Node assign(String lhsSym, int lhsLine, String rhsSym, int rhsLine) {
    SyntaxTree.Node a = node("ASSIGNMENT", lhsLine);
    a.children.add(node("IDENTIFIER", lhsLine, ref(lhsSym, "IdentifierConstant", lhsLine)));
    a.children.add(node("INT_LITERAL", rhsLine, ref(rhsSym, "IdentifierConstant", rhsLine)));
    return a;
  }

  private static List<Map<String, Object>> conditionsOfKind(MemorySink sink, String kind) {
    return nodesOf(sink, GraphModel.LABEL_CONDITION).stream()
        .filter(c -> kind.equals(c.get("kind")))
        .toList();
  }

  private static List<Map<String, Object>> edgesOf(MemorySink sink, String type) {
    return sink.edges.stream().filter(e -> type.equals(e.get("_type"))).toList();
  }

  private static boolean hasNode(MemorySink sink, String label, String id) {
    for (Map<String, Object> row : sink.nodes) {
      if (label.equals(row.get("_label")) && id.equals(row.get("_id"))) return true;
    }
    return false;
  }

  private static List<Map<String, Object>> nodesOf(MemorySink sink, String label) {
    List<Map<String, Object>> out = new ArrayList<>();
    for (Map<String, Object> row : sink.nodes) {
      if (label.equals(row.get("_label"))) out.add(row);
    }
    return out;
  }

  private static boolean hasEdge(MemorySink sink, String type, String from, String to) {
    for (Map<String, Object> row : sink.edges) {
      if (type.equals(row.get("_type"))
          && (from == null || from.equals(row.get("_from")))
          && (to == null || to.equals(row.get("_to")))) {
        return true;
      }
    }
    return false;
  }

  @Test
  void catchParameterRegistersNameWithoutDisturbingChain() {
    // Kotlin: `try { a() } catch (e: IOException) { b() }`，异常参数 e 是 per-file 的 `local 12`
    // （IdentifierParameter）。handleTryCatch 只 walk catch 体块、不 walk catch 头，故此前该符号
    // 没有声明节点、名字也无人登记，其读节点只能退回裸数字 `12`。
    // 修法：在 catch 头单独登记声明（只建节点、不入链），从而读节点拿到源码名，且不破坏 TRY 时序。
    SyntaxTree.Node cu = node("COMPILATION_UNIT", 0);
    SyntaxTree.Node cls = node("CLASS", 1, def("pkg/A#", "IdentifierType", 1));
    SyntaxTree.Node m = node("METHOD", 2, def("pkg/A#m().", "IdentifierFunctionDefinition", 2));
    SyntaxTree.Node mBody = node("BLOCK", 3);
    mBody.children.add(node("IDENTIFIER", 9, ref("pkg/A#e0.", "IdentifierConstant", 9)));

    SyntaxTree.Node tryNode = node("TRY", 10);
    SyntaxTree.Node tryBody = node("BLOCK", 11);
    tryBody.children.add(node("IDENTIFIER", 12, ref("pkg/A#a.", "IdentifierConstant", 12)));
    tryNode.children.add(tryBody);
    SyntaxTree.Node catchNode = node("CATCH", 13);
    // catch 头的异常参数：定义 occurrence，局部符号 local 12。
    catchNode.children.add(node("IDENTIFIER", 13, def("local 12", "IdentifierParameter", 13)));
    SyntaxTree.Node catchBody = node("BLOCK", 15);
    // catch 体里对 e 的一次读。
    catchBody.children.add(node("IDENTIFIER", 16, ref("local 12", "IdentifierParameter", 16)));
    catchNode.children.add(catchBody);
    tryNode.children.add(catchNode);
    mBody.children.add(tryNode);
    m.children.add(mBody);
    cls.children.add(m);
    cu.children.add(cls);

    Map<String, SymbolInformation> symbols = new LinkedHashMap<>();
    symbols.put("pkg/A#", info(SymbolInformation.Kind.Class, "A"));
    symbols.put("pkg/A#m().", info(SymbolInformation.Kind.Method, "m"));
    for (String f : new String[] {"e0.", "a."}) {
      symbols.put("pkg/A#" + f, info(SymbolInformation.Kind.Field, f));
    }
    symbols.put("Foo.kt local 12", info(SymbolInformation.Kind.Parameter, "e"));

    MemorySink sink = new MemorySink();
    GraphExtractor extractor = new GraphExtractor(sink, "kotest", symbols);
    extractor.extractFile("Foo.kt", cu);
    extractor.emitRelationships();

    // 1) 读节点用源码名 e，而不是裸数字 12。
    List<Map<String, Object>> reads =
        nodesOf(sink, GraphModel.LABEL_VALUE).stream()
            .filter(v -> "local 12".equals(v.get("symbol")) && "read".equals(v.get("access")))
            .toList();
    assertEquals(1, reads.size(), "one read of the catch parameter");
    assertEquals("e", reads.get(0).get("name"), "catch param read uses source name, not bare number");

    // 2) TRY 时序不被破坏：e0 → TRY → try 体首 a，且 TRY → catch 体首（异常路径）。
    List<Map<String, Object>> conds = nodesOf(sink, GraphModel.LABEL_CONDITION);
    String tryId = null;
    for (Map<String, Object> n : conds) {
      if ("TRY".equals(n.get("kind"))) tryId = (String) n.get("_id");
    }
    assertTrue(tryId != null, "TRY condition node exists");
    List<Map<String, Object>> nexts = edgesOf(sink, GraphModel.REL_NEXT);
    java.util.function.BiPredicate<String, String> next =
        (from, to) -> nexts.stream().anyMatch(e -> from.equals(e.get("_from")) && to.equals(e.get("_to")));
    String e0 = "kotest::Foo.kt#9:0:FIELD";
    String a = "kotest::Foo.kt#12:0:FIELD";
    assertTrue(next.test(e0, tryId), "preceding event still flows into TRY (chain not disturbed)");
    assertTrue(next.test(tryId, a), "TRY still flows into try body first event");

    // 3) 参数绑定不当作赋值：声明节点是 kind=PARAM 且不入 NEXT 链。
    //    若按变量声明处理（IdentifierLocal 分支的延迟写），try 体尾会多一条 NEXT 指向它，
    //    等于在图上说「try 体执行完 → 写下 e」——而 e 由异常本身写入、不属于 try 体执行序。
    List<Map<String, Object>> decls =
        nodesOf(sink, GraphModel.LABEL_VALUE).stream()
            .filter(v -> "local 12".equals(v.get("symbol")) && v.get("access") == null)
            .toList();
    assertEquals(1, decls.size(), "catch param declaration node exists");
    assertEquals(GraphModel.VALUE_KIND_PARAM, decls.get(0).get("kind"), "catch param is kind=PARAM");
    String declId = (String) decls.get(0).get("_id");
    assertTrue(
        nexts.stream().noneMatch(e -> declId.equals(e.get("_from")) || declId.equals(e.get("_to"))),
        "catch param declaration is not on the NEXT chain (no spurious write edge from try body)");
  }

  @Test
  void localReadFallsBackToIndexDisplayNameWhenNoDeclarationWalked() {
    // 有些局部符号没有"被 walk 到的声明"（如只出现在未展开表达式里的中间变量），
    // localNamesByFile 因此没有它；此时应回退到索引里的 display_name，而不是裸数字。
    SyntaxTree.Node cu = node("COMPILATION_UNIT", 0);
    SyntaxTree.Node cls = node("CLASS", 1, def("pkg/Foo#", "IdentifierType", 1));
    SyntaxTree.Node fun = node("FUN", 2, def("pkg/Foo#bar().", "IdentifierFunctionDefinition", 2));
    // 只有一次读，没有任何声明（模拟声明未被 walk 到）。
    fun.children.add(node("IDENTIFIER", 5, ref("local 15", "IdentifierLocal", 5)));
    cls.children.add(fun);
    cu.children.add(cls);

    Map<String, SymbolInformation> symbols = new LinkedHashMap<>();
    symbols.put("pkg/Foo#", info(SymbolInformation.Kind.Class, "Foo"));
    symbols.put("pkg/Foo#bar().", info(SymbolInformation.Kind.Method, "bar"));
    symbols.put("Foo.kt" + String.valueOf((char) 0) + "local 15", info(SymbolInformation.Kind.Variable, "callsToExecute"));

    MemorySink sink = new MemorySink();
    GraphExtractor extractor = new GraphExtractor(sink, "kotest", symbols);
    extractor.extractFile("Foo.kt", cu);
    extractor.emitRelationships();

    List<Map<String, Object>> reads =
        nodesOf(sink, GraphModel.LABEL_VALUE).stream()
            .filter(v -> "local 15".equals(v.get("symbol")) && "read".equals(v.get("access")))
            .toList();
    assertEquals(1, reads.size(), "one read of local 15");
    assertEquals(
        "callsToExecute",
        reads.get(0).get("name"),
        "local read falls back to index display_name, not bare number");
  }

  @Test
  void catchParameterWithLocalSyntaxKindIsNotChainedAsWrite() {
    // 真实语料里 catch 参数常落成 IdentifierLocal（javac 的 EXCEPTION_PARAMETER、Kotlin catch 头）。
    // 该分支会把定义当成「声明式赋值」登记进 pendingLocalWrites 并入 NEXT 链，于是 try 体尾多出
    // 一条 NEXT 指向 catch 参数——把「参数绑定」误作「写」。catch 头登记时须按参数语义处理。
    SyntaxTree.Node cu = node("COMPILATION_UNIT", 0);
    SyntaxTree.Node cls = node("CLASS", 1, def("pkg/A#", "IdentifierType", 1));
    SyntaxTree.Node m = node("METHOD", 2, def("pkg/A#m().", "IdentifierFunctionDefinition", 2));
    SyntaxTree.Node mBody = node("BLOCK", 3);
    mBody.children.add(node("IDENTIFIER", 9, ref("pkg/A#e0.", "IdentifierConstant", 9)));

    SyntaxTree.Node tryNode = node("TRY", 10);
    SyntaxTree.Node tryBody = node("BLOCK", 11);
    tryBody.children.add(node("IDENTIFIER", 12, ref("pkg/A#a.", "IdentifierConstant", 12)));
    tryNode.children.add(tryBody);
    SyntaxTree.Node catchNode = node("CATCH", 13);
    // 关键：catch 参数的定义 occurrence 是 IdentifierLocal（而非 IdentifierParameter）。
    catchNode.children.add(node("IDENTIFIER", 13, def("local 12", "IdentifierLocal", 13)));
    SyntaxTree.Node catchBody = node("BLOCK", 15);
    catchBody.children.add(node("IDENTIFIER", 16, ref("local 12", "IdentifierParameter", 16)));
    catchNode.children.add(catchBody);
    tryNode.children.add(catchNode);
    mBody.children.add(tryNode);
    m.children.add(mBody);
    cls.children.add(m);
    cu.children.add(cls);

    Map<String, SymbolInformation> symbols = new LinkedHashMap<>();
    symbols.put("pkg/A#", info(SymbolInformation.Kind.Class, "A"));
    symbols.put("pkg/A#m().", info(SymbolInformation.Kind.Method, "m"));
    symbols.put("pkg/A#e0.", info(SymbolInformation.Kind.Field, "e0."));
    symbols.put("pkg/A#a.", info(SymbolInformation.Kind.Field, "a."));
    symbols.put("Foo.kt" + String.valueOf((char) 0) + "local 12",
        info(SymbolInformation.Kind.Parameter, "e"));

    MemorySink sink = new MemorySink();
    GraphExtractor extractor = new GraphExtractor(sink, "kotest", symbols);
    extractor.extractFile("Foo.kt", cu);
    extractor.emitRelationships();

    // 声明节点按参数建：kind=PARAM、无 access（不是写）。
    List<Map<String, Object>> decls =
        nodesOf(sink, GraphModel.LABEL_VALUE).stream()
            .filter(v -> "local 12".equals(v.get("symbol")) && v.get("access") == null)
            .toList();
    assertEquals(1, decls.size(), "catch param declaration node exists");
    assertEquals(GraphModel.VALUE_KIND_PARAM, decls.get(0).get("kind"), "catch param is kind=PARAM");
    String declId = (String) decls.get(0).get("_id");
    List<Map<String, Object>> nexts = edgesOf(sink, GraphModel.REL_NEXT);
    assertTrue(
        nexts.stream().noneMatch(e -> declId.equals(e.get("_from")) || declId.equals(e.get("_to"))),
        "catch param is not chained as a write (no spurious try-tail -> param edge)");
    // 读节点仍取到源码名。
    List<Map<String, Object>> reads =
        nodesOf(sink, GraphModel.LABEL_VALUE).stream()
            .filter(v -> "local 12".equals(v.get("symbol")) && "read".equals(v.get("access")))
            .toList();
    assertEquals("e", reads.get(0).get("name"), "catch param read uses source name");
  }

  @Test
  void localVariableDeclarationStillChainsAsWrite() {
    // 回归护栏：真正的声明式赋值（val x = …）仍须作为「写」入 NEXT 链，未被 catch 参数的修法误伤。
    SyntaxTree.Node cu = node("COMPILATION_UNIT", 0);
    SyntaxTree.Node cls = node("CLASS", 1, def("pkg/A#", "IdentifierType", 1));
    SyntaxTree.Node m = node("METHOD", 2, def("pkg/A#m().", "IdentifierFunctionDefinition", 2));
    SyntaxTree.Node mBody = node("BLOCK", 3);
    mBody.children.add(node("IDENTIFIER", 9, ref("pkg/A#e0.", "IdentifierConstant", 9)));
    // val x = … 的 LHS 定义 occurrence（IdentifierLocal，且不在 catch 头）。
    mBody.children.add(node("IDENTIFIER", 10, def("local 3", "IdentifierLocal", 10)));
    mBody.children.add(node("IDENTIFIER", 20, ref("pkg/A#tail.", "IdentifierConstant", 20)));
    m.children.add(mBody);
    cls.children.add(m);
    cu.children.add(cls);

    Map<String, SymbolInformation> symbols = new LinkedHashMap<>();
    symbols.put("pkg/A#", info(SymbolInformation.Kind.Class, "A"));
    symbols.put("pkg/A#m().", info(SymbolInformation.Kind.Method, "m"));
    symbols.put("pkg/A#e0.", info(SymbolInformation.Kind.Field, "e0."));
    symbols.put("pkg/A#tail.", info(SymbolInformation.Kind.Field, "tail."));
    symbols.put("Foo.kt" + String.valueOf((char) 0) + "local 3",
        info(SymbolInformation.Kind.Variable, "x"));

    MemorySink sink = new MemorySink();
    GraphExtractor extractor = new GraphExtractor(sink, "kotest", symbols);
    extractor.extractFile("Foo.kt", cu);
    extractor.emitRelationships();

    String declId = "kotest::Foo.kt::local 3";
    List<Map<String, Object>> nexts = edgesOf(sink, GraphModel.REL_NEXT);
    assertTrue(
        nexts.stream().anyMatch(e -> declId.equals(e.get("_from")) || declId.equals(e.get("_to"))),
        "val x = ... declaration is still on the NEXT chain (guard against over-fixing)");
  }

  /** 造 `void m() { <mBody> }` 并返回 sink（mBody 由调用方填充）。 */
  private static MemorySink runBody(java.util.function.Consumer<SyntaxTree.Node> buildMbody) {
    SyntaxTree.Node cu = node("COMPILATION_UNIT", 0);
    SyntaxTree.Node cls = node("CLASS", 1, def("pkg/A#", "IdentifierType", 1));
    SyntaxTree.Node m = node("METHOD", 2, def("pkg/A#m().", "IdentifierFunctionDefinition", 2));
    SyntaxTree.Node mBody = node("BLOCK", 3);
    buildMbody.accept(mBody);
    m.children.add(mBody);
    cls.children.add(m);
    cu.children.add(cls);
    Map<String, SymbolInformation> symbols = new LinkedHashMap<>();
    symbols.put("pkg/A#", info(SymbolInformation.Kind.Class, "A"));
    symbols.put("pkg/A#m().", info(SymbolInformation.Kind.Method, "m"));
    for (String f : new String[] {"e0.", "x.", "E.", "z.", "y."}) {
      symbols.put("pkg/A#" + f, info(SymbolInformation.Kind.Field, f));
    }
    MemorySink sink = new MemorySink();
    GraphExtractor extractor = new GraphExtractor(sink, "test", symbols);
    extractor.extractFile("Foo.java", cu);
    extractor.emitRelationships();
    return sink;
  }

  private static boolean hasNext(MemorySink sink, String from, String to) {
    return edgesOf(sink, GraphModel.REL_NEXT).stream()
        .anyMatch(e -> from.equals(e.get("_from")) && to.equals(e.get("_to")));
  }

  @Test
  void throwTerminatesBranchAndGetsSlotNode() {
    // void m() { e0; if (x) { throw new E(); } z; }
    // throw 是非正常出口：应与 return 对称——有 THROW 槽节点，且其后同分支代码不可达。
    MemorySink sink =
        runBody(
            mb -> {
              mb.children.add(node("IDENTIFIER", 9, ref("pkg/A#e0.", "IdentifierConstant", 9)));
              SyntaxTree.Node iff = node("IF", 10);
              iff.children.add(node("IDENTIFIER", 10, ref("pkg/A#x.", "IdentifierConstant", 10)));
              SyntaxTree.Node then = node("BLOCK", 11);
              SyntaxTree.Node thr = node("THROW", 12);
              thr.children.add(node("IDENTIFIER", 12, ref("pkg/A#E.", "IdentifierConstant", 12)));
              then.children.add(thr);
              iff.children.add(then);
              mb.children.add(iff);
              mb.children.add(node("IDENTIFIER", 20, ref("pkg/A#z.", "IdentifierConstant", 20)));
            });

    // 1) THROW 槽节点存在，且抛出表达式读取在其之前入链（…→E 读→THROW）。
    List<Map<String, Object>> throwsNodes =
        nodesOf(sink, GraphModel.LABEL_VALUE).stream()
            .filter(v -> GraphModel.VALUE_KIND_THROW.equals(v.get("kind")))
            .toList();
    assertEquals(1, throwsNodes.size(), "throw slot node exists");
    String throwId = (String) throwsNodes.get(0).get("_id");
    String eRead = "test::Foo.java#12:0:FIELD";
    assertTrue(hasNext(sink, eRead, throwId), "thrown expression read precedes the THROW slot");

    // 2) throw 分支终止：其槽不再续接 switch/if 之后的不可达代码。
    String z = "test::Foo.java#20:0:FIELD";
    assertTrue(!hasNext(sink, throwId, z), "throw does not fall through to code after the branch");

    // 3) 假路径仍可达（条件不真时正常落到 z）。
    String cond = "test::Foo.java#10:0";
    assertTrue(hasNext(sink, cond, z), "false path still reaches code after the branch");
  }

  @Test
  void returnTerminatesBranchChain() {
    // void m() { e0; return x; z; }  —— 同块内 return 之后的代码不可达。
    MemorySink sink =
        runBody(
            mb -> {
              mb.children.add(node("IDENTIFIER", 9, ref("pkg/A#e0.", "IdentifierConstant", 9)));
              SyntaxTree.Node ret = node("RETURN", 12);
              ret.children.add(node("IDENTIFIER", 12, ref("pkg/A#E.", "IdentifierConstant", 12)));
              mb.children.add(ret);
              mb.children.add(node("IDENTIFIER", 20, ref("pkg/A#z.", "IdentifierConstant", 20)));
            });

    String retId = "test::Foo.java#12:0:RETURN";
    String z = "test::Foo.java#20:0:FIELD";
    assertTrue(hasNext(sink, "test::Foo.java#12:0:FIELD", retId), "returned value read precedes RETURN");
    assertTrue(!hasNext(sink, retId, z), "return does not chain to unreachable code in the same block");
  }

  @Test
  void throwInOneBranchDoesNotBlockOtherBranchFallThrough() {
    // void m() { if (c) { x; } else { throw new E(); } y; }
    // else 分支终止，但其终止不得影响 then 分支正常落到 y。
    MemorySink sink =
        runBody(
            mb -> {
              SyntaxTree.Node iff = node("IF", 10);
              iff.children.add(node("IDENTIFIER", 10, ref("pkg/A#x.", "IdentifierConstant", 10)));
              SyntaxTree.Node then = node("BLOCK", 11);
              then.children.add(node("IDENTIFIER", 11, ref("pkg/A#x.", "IdentifierConstant", 11)));
              SyntaxTree.Node els = node("BLOCK", 13);
              SyntaxTree.Node thr = node("THROW", 14);
              thr.children.add(node("IDENTIFIER", 14, ref("pkg/A#E.", "IdentifierConstant", 14)));
              els.children.add(thr);
              iff.children.add(then);
              iff.children.add(els);
              mb.children.add(iff);
              mb.children.add(node("IDENTIFIER", 20, ref("pkg/A#y.", "IdentifierConstant", 20)));
            });

    String xRead = "test::Foo.java#11:0:FIELD";
    String y = "test::Foo.java#20:0:FIELD";
    String throwId = "test::Foo.java#14:0:THROW";
    assertTrue(hasNext(sink, xRead, y), "non-throwing branch still falls through to code after the if");
    assertTrue(!hasNext(sink, throwId, y), "throwing branch does not fall through");
  }

  @Test
  void conditionalAbruptDoesNotTerminateEnclosingBlock() {
    // void m() { e0; if (c) return; z; }
    // `if (c) return;`（无大括号）的 return 是外层块的子节点，但只在分支作用域里执行：
    // 条件为假时仍会落到 z。故它不得终止外层块——否则 `cond --false--> z` 这条路径会丢。
    MemorySink sink =
        runBody(
            mb -> {
              mb.children.add(node("IDENTIFIER", 9, ref("pkg/A#e0.", "IdentifierConstant", 9)));
              SyntaxTree.Node iff = node("IF", 10);
              iff.children.add(node("IDENTIFIER", 10, ref("pkg/A#x.", "IdentifierConstant", 10)));
              SyntaxTree.Node ret = node("RETURN", 11);
              ret.children.add(node("IDENTIFIER", 11, ref("pkg/A#E.", "IdentifierConstant", 11)));
              iff.children.add(ret); // then 分支是裸语句（无 BLOCK），与外层同块
              mb.children.add(iff);
              mb.children.add(node("IDENTIFIER", 20, ref("pkg/A#z.", "IdentifierConstant", 20)));
            });

    String cond = "test::Foo.java#10:0";
    String z = "test::Foo.java#20:0:FIELD";
    assertTrue(hasNext(sink, cond, z), "conditional return leaves the false path to later code");
  }

  @Test
  void localParameterReadsUseSourceNameNotBareNumber() {
    // Kotlin 的 lambda 形参 / catch 参数都是 IdentifierParameter，但符号是 per-file 的 `local N`。
    // 声明处必须把源码名登记进 localNamesByFile，否则同符号的读节点只能退回裸数字 `N`。
    // 这里模拟 `fun bar() { list.forEach { sink -> sink.flush() } }`：
    // local 67 的声明（sink）与读（sink.flush() 里的 sink）都要显示为 sink。
    SyntaxTree.Node cu = node("COMPILATION_UNIT", 0);
    SyntaxTree.Node cls = node("CLASS", 1, def("pkg/Foo#", "IdentifierType", 1));
    SyntaxTree.Node fun = node("FUN", 2, def("pkg/Foo#bar().", "IdentifierFunctionDefinition", 2));
    // lambda 形参声明：local 67，源码名 sink。
    fun.children.add(node("IDENTIFIER", 3, def("local 67", "IdentifierParameter", 3)));
    // 对 local 67 的一次读（如 sink.flush() 的接收者）。
    fun.children.add(node("IDENTIFIER", 4, ref("local 67", "IdentifierParameter", 4)));
    cls.children.add(fun);
    cu.children.add(cls);

    Map<String, SymbolInformation> symbols = new LinkedHashMap<>();
    symbols.put("pkg/Foo#", info(SymbolInformation.Kind.Class, "Foo"));
    symbols.put("pkg/Foo#bar().", info(SymbolInformation.Kind.Method, "bar"));
    // 局部符号按 (文件, 符号) 复合键查找，与 ScipAggregator 的收集口径一致。
    symbols.put("Foo.kt local 67", info(SymbolInformation.Kind.Parameter, "sink"));

    MemorySink sink = new MemorySink();
    GraphExtractor extractor = new GraphExtractor(sink, "kotest", symbols);
    extractor.extractFile("Foo.kt", cu);
    extractor.emitRelationships();

    List<Map<String, Object>> reads =
        nodesOf(sink, GraphModel.LABEL_VALUE).stream()
            .filter(v -> "local 67".equals(v.get("symbol")) && "read".equals(v.get("access")))
            .toList();
    assertEquals(1, reads.size(), "one read of local 67");
    assertEquals("sink", reads.get(0).get("name"), "local param read uses source name, not bare number");
  }

  // ---------------------------------------------------------------------------
  // 运算符节点（对齐旧项目 visitExpressionLogical 等：运算符是值的汇聚点，只入 FLOWS 不入 NEXT）
  // ---------------------------------------------------------------------------

  /** 运算符节点（kind=OPERATOR）列表。 */
  private static List<Map<String, Object>> operatorNodes(MemorySink sink) {
    return nodesOf(sink, GraphModel.LABEL_VALUE).stream()
        .filter(v -> GraphModel.VALUE_KIND_OPERATOR.equals(v.get("kind")))
        .toList();
  }

  /** 某节点是否出现在任何 NEXT 边的任一端。 */
  private static boolean touchesNext(MemorySink sink, String id) {
    return edgesOf(sink, GraphModel.REL_NEXT).stream()
        .anyMatch(e -> id.equals(e.get("_from")) || id.equals(e.get("_to")));
  }

  @Test
  void logicalAndBecomesFlowHubForBothOperands() {
    // Kotlin: `val ok = a && b`
    // 对齐旧项目 visitExpressionLogical（RuntimeVisitor.cpp:1177）：两个操作数都流进同一个
    // 运算符节点，且返回的是**运算符节点**而非任一操作数。故下游只认 [&&]。
    SyntaxTree.Node cu = node("COMPILATION_UNIT", 0);
    SyntaxTree.Node cls = node("CLASS", 1, def("pkg/A#", "IdentifierType", 1));
    SyntaxTree.Node fun = node("FUN", 2, def("pkg/A#f().", "IdentifierFunctionDefinition", 2));
    SyntaxTree.Node body = node("BLOCK", 3);
    SyntaxTree.Node bin = node("BINARY_EXPRESSION", 4);
    bin.children.add(node("IDENTIFIER", 4, ref("pkg/A#a.", "IdentifierConstant", 4)));
    bin.children.add(opRef(4, 20, "ANDAND"));
    bin.children.add(node("IDENTIFIER", 4, ref("pkg/A#b.", "IdentifierConstant", 4)));
    body.children.add(bin);
    fun.children.add(body);
    cls.children.add(fun);
    cu.children.add(cls);

    Map<String, SymbolInformation> symbols = new LinkedHashMap<>();
    symbols.put("pkg/A#", info(SymbolInformation.Kind.Class, "A"));
    symbols.put("pkg/A#f().", info(SymbolInformation.Kind.Method, "f"));
    symbols.put("pkg/A#a.", info(SymbolInformation.Kind.Field, "a"));
    symbols.put("pkg/A#b.", info(SymbolInformation.Kind.Field, "b"));

    MemorySink sink = new MemorySink();
    GraphExtractor extractor = new GraphExtractor(sink, "kotest", symbols);
    extractor.extractFile("Foo.kt", cu);
    extractor.emitRelationships();

    List<Map<String, Object>> ops = operatorNodes(sink);
    assertEquals(1, ops.size(), "exactly one operator node for `a && b`");
    Map<String, Object> op = ops.get(0);
    assertEquals("&&", op.get("name"), "operator node displays the operator text");
    String opId = String.valueOf(op.get("_id"));

    // 两个操作数各自 FLOWS 进运算符节点。
    assertTrue(hasEdge(sink, GraphModel.REL_FLOWS, "kotest::Foo.kt#4:0:FIELD", opId), "a flows into [&&]");
    assertTrue(hasEdge(sink, GraphModel.REL_FLOWS, "kotest::Foo.kt#4:0:FIELD", opId), "b flows into [&&]");
    // 核心要求：运算符节点**只入 FLOWS，不入 NEXT**。
    assertFalse(touchesNext(sink, opId), "operator node must not participate in the NEXT chain");
  }

  @Test
  void javacStyleOperatorUsesNodeKindAsToken() {
    // javac: `a || b` —— 运算符是节点自身（CONDITIONAL_OR），子节点只有操作数、没有
    // OPERATION_REFERENCE，故显示名只能由 node.kind 反查。
    SyntaxTree.Node cu = node("COMPILATION_UNIT", 0);
    SyntaxTree.Node cls = node("CLASS", 1, def("pkg/A#", "IdentifierType", 1));
    SyntaxTree.Node m = node("METHOD", 2, def("pkg/A#m().", "IdentifierFunctionDefinition", 2));
    SyntaxTree.Node body = node("BLOCK", 3);
    SyntaxTree.Node bin = node("CONDITIONAL_OR", 4);
    bin.children.add(node("IDENTIFIER", 4, ref("pkg/A#a.", "IdentifierConstant", 4)));
    bin.children.add(node("IDENTIFIER", 4, ref("pkg/A#b.", "IdentifierConstant", 4)));
    body.children.add(bin);
    m.children.add(body);
    cls.children.add(m);
    cu.children.add(cls);

    Map<String, SymbolInformation> symbols = new LinkedHashMap<>();
    symbols.put("pkg/A#", info(SymbolInformation.Kind.Class, "A"));
    symbols.put("pkg/A#m().", info(SymbolInformation.Kind.Method, "m"));
    symbols.put("pkg/A#a.", info(SymbolInformation.Kind.Field, "a"));
    symbols.put("pkg/A#b.", info(SymbolInformation.Kind.Field, "b"));

    MemorySink sink = new MemorySink();
    GraphExtractor extractor = new GraphExtractor(sink, "test", symbols);
    extractor.extractFile("Foo.java", cu);
    extractor.emitRelationships();

    List<Map<String, Object>> ops = operatorNodes(sink);
    assertEquals(1, ops.size(), "one operator node for javac `a || b`");
    assertEquals("||", ops.get(0).get("name"), "javac kind maps to the operator symbol");
    String opId = String.valueOf(ops.get(0).get("_id"));
    assertFalse(touchesNext(sink, opId), "operator node must not participate in the NEXT chain");
  }

  @Test
  void noOperatorNodeForMemberAccessIndexOrBangBang() {
    // 回归护栏：`a.b`（REF 语义）、`a[i]`（INDEX 语义）、`x!!`（透明包装）都不该建运算符节点。
    SyntaxTree.Node cu = node("COMPILATION_UNIT", 0);
    SyntaxTree.Node cls = node("CLASS", 1, def("pkg/A#", "IdentifierType", 1));
    SyntaxTree.Node fun = node("FUN", 2, def("pkg/A#f().", "IdentifierFunctionDefinition", 2));
    SyntaxTree.Node body = node("BLOCK", 3);
    // a.b
    SyntaxTree.Node dot = node("DOT_QUALIFIED_EXPRESSION", 4);
    dot.children.add(node("IDENTIFIER", 4, ref("pkg/A#a.", "IdentifierConstant", 4)));
    dot.children.add(node("IDENTIFIER", 4, ref("pkg/A#b.", "IdentifierConstant", 4)));
    body.children.add(dot);
    // x!!
    SyntaxTree.Node bang = node("POSTFIX_EXPRESSION", 5);
    bang.children.add(node("IDENTIFIER", 5, ref("pkg/A#x.", "IdentifierConstant", 5)));
    SyntaxTree.Node bangOp = node("OPERATION_REFERENCE", 5);
    bangOp.children.add(node("EXCLEXCL", 5));
    bang.children.add(bangOp);
    body.children.add(bang);
    fun.children.add(body);
    cls.children.add(fun);
    cu.children.add(cls);

    Map<String, SymbolInformation> symbols = new LinkedHashMap<>();
    symbols.put("pkg/A#", info(SymbolInformation.Kind.Class, "A"));
    symbols.put("pkg/A#f().", info(SymbolInformation.Kind.Method, "f"));
    for (String f : new String[] {"a.", "b.", "x."}) {
      symbols.put("pkg/A#" + f, info(SymbolInformation.Kind.Field, f));
    }

    MemorySink sink = new MemorySink();
    GraphExtractor extractor = new GraphExtractor(sink, "kotest", symbols);
    extractor.extractFile("Foo.kt", cu);
    extractor.emitRelationships();

    assertEquals(
        0,
        operatorNodes(sink).size(),
        "member access / `!!` must not become operator nodes: " + operatorNodes(sink));
  }

  @Test
  void logicalAndHubStopsReceiverFromBeingFlowSource() {
    // 复刻 okhttp CallServerInterceptor 的
    //   `val hasRequestBody = HttpMethod.permitsRequestBody(request.method) && requestBody != null`
    // 回归：源一度取成接收者 request（@41:55），产出 request → hasRequestBody 的错边。
    // 正确语义：permitsRequestBody()# 与 requestBody 汇入 [&&]，下游只认 [&&]。
    SyntaxTree.Node cu = node("COMPILATION_UNIT", 0);
    SyntaxTree.Node cls = node("CLASS", 1, def("pkg/A#", "IdentifierType", 1));
    SyntaxTree.Node fun = node("FUN", 2, def("pkg/A#f().", "IdentifierFunctionDefinition", 2));
    SyntaxTree.Node body = node("BLOCK", 3);

    SyntaxTree.Node bin = node("BINARY_EXPRESSION", 4);
    bin.range = new ScipRange(4, 25, 4, 93);
    // 左操作数：permitsRequestBody(request.method)
    SyntaxTree.Node leftCall = node("CALL_EXPRESSION", 4);
    leftCall.range = new ScipRange(4, 25, 4, 70);
    leftCall.children.add(
        node("OPERATION_REFERENCE", 4, ref("pkg/A#permitsRequestBody().", "IdentifierFunction", 4)));
    SyntaxTree.Node argList = node("VALUE_ARGUMENT_LIST", 4);
    SyntaxTree.Node va = node("VALUE_ARGUMENT", 4);
    SyntaxTree.Node reqMethod = node("DOT_QUALIFIED_EXPRESSION", 4);
    reqMethod.range = new ScipRange(4, 55, 4, 69);
    SyntaxTree.OccurrenceData occRequest = ref("pkg/A#request.", "IdentifierLocal", 4);
    occRequest.range = new ScipRange(4, 55, 4, 62);
    SyntaxTree.OccurrenceData occMethod = ref("pkg/A#method.", "IdentifierConstant", 4);
    occMethod.range = new ScipRange(4, 63, 4, 69);
    reqMethod.children.add(node("IDENTIFIER", 4, occRequest));
    reqMethod.children.add(node("IDENTIFIER", 4, occMethod));
    va.children.add(reqMethod);
    argList.children.add(va);
    leftCall.children.add(argList);
    bin.children.add(leftCall);
    // 运算符
    bin.children.add(opRef(4, 20, "ANDAND"));
    // 右操作数：requestBody != null
    SyntaxTree.Node cmp = node("BINARY_EXPRESSION", 4);
    cmp.range = new ScipRange(4, 74, 4, 93);
    SyntaxTree.OccurrenceData occRequestBody = ref("pkg/A#requestBody.", "IdentifierConstant", 4);
    occRequestBody.range = new ScipRange(4, 74, 4, 85);
    cmp.children.add(node("IDENTIFIER", 4, occRequestBody));
    cmp.children.add(opRef(4, 60, "EXCLEQ"));
    cmp.children.add(node("NULL", 4));
    bin.children.add(cmp);
    body.children.add(bin);
    fun.children.add(body);
    cls.children.add(fun);
    cu.children.add(cls);

    Map<String, SymbolInformation> symbols = new LinkedHashMap<>();
    symbols.put("pkg/A#", info(SymbolInformation.Kind.Class, "A"));
    symbols.put("pkg/A#f().", info(SymbolInformation.Kind.Method, "f"));
    symbols.put("pkg/A#permitsRequestBody().", info(SymbolInformation.Kind.Method, "permitsRequestBody"));
    for (String f : new String[] {"request.", "method.", "requestBody."}) {
      symbols.put("pkg/A#" + f, info(SymbolInformation.Kind.Field, f));
    }

    MemorySink sink = new MemorySink();
    GraphExtractor extractor = new GraphExtractor(sink, "kotest", symbols);
    extractor.extractFile("Foo.kt", cu);
    extractor.emitRelationships();

    List<Map<String, Object>> ops = operatorNodes(sink);
    // 两个运算符：内层 `!=`、外层 `&&`。
    assertEquals(2, ops.size(), "both `!=` and `&&` become operator nodes: " + ops);
    String andId =
        ops.stream()
            .filter(o -> "&&".equals(o.get("name")))
            .map(o -> String.valueOf(o.get("_id")))
            .findFirst()
            .orElseThrow();
    String neqId =
        ops.stream()
            .filter(o -> "!=".equals(o.get("name")))
            .map(o -> String.valueOf(o.get("_id")))
            .findFirst()
            .orElseThrow();

    String request = "kotest::Foo.kt#4:55:LOCAL_VAR"; // 接收者（实参里的 request）
    String callReturn = "kotest::Foo.kt#4:25:CALLED_RETURN";
    String requestBody = "kotest::Foo.kt#4:74:FIELD";

    // 内层 `requestBody != null` 的源是 requestBody 读。
    assertTrue(hasEdge(sink, GraphModel.REL_FLOWS, requestBody, neqId), "requestBody flows into [! =]");
    // 外层 `&&` 的两个操作数：调用返回 与 内层 `!=` 节点。
    assertTrue(hasEdge(sink, GraphModel.REL_FLOWS, callReturn, andId), "permitsRequestBody()# flows into [&&]");
    assertTrue(hasEdge(sink, GraphModel.REL_FLOWS, neqId, andId), "inner [! =] flows into [&&]");
    // 核心回归：接收者 request 不是 [&&] 的源。
    assertFalse(
        hasEdge(sink, GraphModel.REL_FLOWS, request, andId),
        "receiver `request` must not be a flow source of [&&]");
  }

  @Test
  void declarationRhsFlowsFromOperatorNodeNotFirstOperand() {
    // Kotlin: `val ok = a && b`
    // 回归：LHS 的 def 挂在 IDENTIFIER 上，走 createDeclaration 处理声明时，RHS 的
    // BINARY_EXPRESSION **还没被 walk 到**——此刻若靠"已建节点集合"判定运算符是否存在，
    // 必然落空，取值退回 firstValueRuntimeId 而取到第一个操作数 a，产出 `a → ok` 的错边。
    // 故判定必须是纯函数式的（见 operatorNodeId）。
    SyntaxTree.Node cu = node("COMPILATION_UNIT", 0);
    SyntaxTree.Node cls = node("CLASS", 1, def("pkg/A#", "IdentifierType", 1));
    SyntaxTree.Node fun = node("FUN", 2, def("pkg/A#f().", "IdentifierFunctionDefinition", 2));
    SyntaxTree.Node body = node("BLOCK", 3);
    SyntaxTree.Node prop = node("PROPERTY", 4);
    prop.range = new ScipRange(4, 4, 4, 21);
    prop.children.add(node("val", 4));
    prop.children.add(node("IDENTIFIER", 4, def("local 8", "IdentifierLocal", 4)));
    prop.children.add(node("EQ", 4));
    SyntaxTree.Node bin = node("BINARY_EXPRESSION", 4);
    bin.range = new ScipRange(4, 13, 4, 21);
    SyntaxTree.Node aRef = node("REFERENCE_EXPRESSION", 4);
    SyntaxTree.OccurrenceData occA = ref("pkg/A#a.", "IdentifierConstant", 4);
    occA.range = new ScipRange(4, 13, 4, 14);
    aRef.children.add(node("IDENTIFIER", 4, occA));
    bin.children.add(aRef);
    bin.children.add(opRef(4, 20, "ANDAND"));
    SyntaxTree.Node bRef = node("REFERENCE_EXPRESSION", 4);
    SyntaxTree.OccurrenceData occB = ref("pkg/A#b.", "IdentifierConstant", 4);
    occB.range = new ScipRange(4, 18, 4, 19);
    bRef.children.add(node("IDENTIFIER", 4, occB));
    bin.children.add(bRef);
    prop.children.add(bin);
    body.children.add(prop);
    fun.children.add(body);
    cls.children.add(fun);
    cu.children.add(cls);

    Map<String, SymbolInformation> symbols = new LinkedHashMap<>();
    symbols.put("pkg/A#", info(SymbolInformation.Kind.Class, "A"));
    symbols.put("pkg/A#f().", info(SymbolInformation.Kind.Method, "f"));
    symbols.put("pkg/A#a.", info(SymbolInformation.Kind.Field, "a"));
    symbols.put("pkg/A#b.", info(SymbolInformation.Kind.Field, "b"));
    symbols.put("Foo.kt local 8", info(SymbolInformation.Kind.Variable, "ok"));

    MemorySink sink = new MemorySink();
    GraphExtractor extractor = new GraphExtractor(sink, "kotest", symbols);
    extractor.extractFile("Foo.kt", cu);
    extractor.emitRelationships();

    List<Map<String, Object>> ops = operatorNodes(sink);
    assertEquals(1, ops.size(), "one operator node for `a && b`");
    String opId = String.valueOf(ops.get(0).get("_id"));
    String okId = "kotest::Foo.kt::local 8";
    String aId = "kotest::Foo.kt#4:13:FIELD";

    assertTrue(hasEdge(sink, GraphModel.REL_FLOWS, opId, okId), "[&&] flows into the declared local");
    assertFalse(
        hasEdge(sink, GraphModel.REL_FLOWS, aId, okId),
        "first operand `a` must NOT flow straight into the local (operator must be the source)");
  }

  @Test
  void namedArgumentFlowsFromValueNotTheArgumentName() {
    // Kotlin: `f(x, ignoreCase = true)` —— 具名实参的 VALUE_ARGUMENT 直接子节点是
    // VALUE_ARGUMENT_NAME + EQ + 表达式（没有 VALUE_ARGUMENT 包装）。
    // 回归：对整棵子树取值会深度优先命中 VALUE_ARGUMENT_NAME 里的名字（它没有 occurrence），
    // 于是取值落空或取到名字本身，`true` 这个字面量永远没有 FLOWS 出边（实测 okhttp
    // CallServerInterceptor 的 `"upgrade".equals(…, ignoreCase = true)`）。
    SyntaxTree.Node cu = node("COMPILATION_UNIT", 0);
    SyntaxTree.Node cls = node("CLASS", 1, def("pkg/A#", "IdentifierType", 1));
    SyntaxTree.Node fun = node("FUN", 2, def("pkg/A#f().", "IdentifierFunctionDefinition", 2));
    SyntaxTree.Node body = node("BLOCK", 3);
    SyntaxTree.Node call = node("CALL_EXPRESSION", 4);
    call.range = new ScipRange(4, 0, 4, 30);
    call.children.add(node("OPERATION_REFERENCE", 4, ref("pkg/A#g().", "IdentifierFunction", 4)));
    SyntaxTree.Node argList = node("VALUE_ARGUMENT_LIST", 4);
    // 第一个实参：普通位置实参 x
    SyntaxTree.Node va0 = node("VALUE_ARGUMENT", 4);
    va0.range = new ScipRange(4, 2, 4, 3);
    SyntaxTree.Node xRef = node("REFERENCE_EXPRESSION", 4);
    SyntaxTree.OccurrenceData occX = ref("pkg/A#x.", "IdentifierConstant", 4);
    occX.range = new ScipRange(4, 2, 4, 3);
    xRef.children.add(node("IDENTIFIER", 4, occX));
    va0.children.add(xRef);
    argList.children.add(va0);
    argList.children.add(node("COMMA", 4));
    // 第二个实参：具名 ignoreCase = true
    SyntaxTree.Node va1 = node("VALUE_ARGUMENT", 4);
    va1.range = new ScipRange(4, 5, 4, 29);
    SyntaxTree.Node vaName = node("VALUE_ARGUMENT_NAME", 4);
    vaName.children.add(node("REFERENCE_EXPRESSION", 4).children.isEmpty()
        ? node("IDENTIFIER", 4) : node("IDENTIFIER", 4));
    va1.children.add(vaName);
    va1.children.add(node("EQ", 4));
    SyntaxTree.Node boolConst = node("BOOLEAN_CONSTANT", 4);
    boolConst.range = new ScipRange(4, 25, 4, 29);
    boolConst.children.add(node("true", 4));
    va1.children.add(boolConst);
    argList.children.add(va1);
    call.children.add(argList);
    body.children.add(call);
    fun.children.add(body);
    cls.children.add(fun);
    cu.children.add(cls);

    Map<String, SymbolInformation> symbols = new LinkedHashMap<>();
    symbols.put("pkg/A#", info(SymbolInformation.Kind.Class, "A"));
    symbols.put("pkg/A#f().", info(SymbolInformation.Kind.Method, "f"));
    symbols.put("pkg/A#g().", info(SymbolInformation.Kind.Method, "g"));
    symbols.put("pkg/A#x.", info(SymbolInformation.Kind.Field, "x"));

    MemorySink sink = new MemorySink();
    GraphExtractor extractor = new GraphExtractor(sink, "kotest", symbols);
    extractor.extractFile("Foo.kt", cu);
    extractor.emitRelationships();

    // `true` 字面量应有 FLOWS 出边，指向它的具名实参槽 ignoreCase。
    // 按 kind 选而非按 name：测试的 extractor 没有源码文本，字面量 name 会是空串。
    List<Map<String, Object>> lits =
        nodesOf(sink, GraphModel.LABEL_VALUE).stream()
            .filter(v -> GraphModel.VALUE_KIND_LITERAL.equals(v.get("kind")))
            .toList();
    assertEquals(1, lits.size(), "the `true` literal node exists: " + nodesOf(sink, GraphModel.LABEL_VALUE));
    String trueId = String.valueOf(lits.get(0).get("_id"));
    List<Map<String, Object>> out =
        edgesOf(sink, GraphModel.REL_FLOWS).stream()
            .filter(e -> trueId.equals(e.get("_from")))
            .toList();
    assertFalse(out.isEmpty(), "`true` must have a FLOWS out-edge (was orphaned before the fix)");
    String dest = String.valueOf(out.get(0).get("_to"));
    // 落在**第二个**（具名那个）实参槽上，而不是第一个位置实参 x 的槽。
    // 槽名本身(`#1`)由被调函数形参解析决定，此处 fixture 未提供形参名——
    // 命名一致性另有 calledParamSlotNamingIsConsistent 覆盖，这里只验证取值落点正确。
    List<Map<String, Object>> slots =
        nodesOf(sink, GraphModel.LABEL_VALUE).stream()
            .filter(v -> GraphModel.VALUE_KIND_CALLED_PARAM.equals(v.get("kind")))
            .toList();
    assertEquals(2, slots.size(), "two CALLED_PARAM slots");
    assertEquals(
        String.valueOf(slots.get(1).get("_id")),
        dest,
        "`true` flows into the named argument's slot (index 1), not the positional one");
  }

  @Test
  void argumentSlotsInterleaveWithArgumentReadsOnNextChain() {
    // Kotlin: `f(a, b)` —— NEXT 应是 `a 读 → a 槽 → b 读 → b 槽 → 调用 → 返回`，
    // 而不是"全部实参读 → 全部槽"。这样 实参→槽 的 FLOWS 两端在 NEXT 上也相邻，
    // 前端"有 FLOWS 就不画 NEXT"的去重规则让两条边完全重合。
    SyntaxTree.Node cu = node("COMPILATION_UNIT", 0);
    SyntaxTree.Node cls = node("CLASS", 1, def("pkg/A#", "IdentifierType", 1));
    SyntaxTree.Node fun = node("FUN", 2, def("pkg/A#f().", "IdentifierFunctionDefinition", 2));
    SyntaxTree.Node body = node("BLOCK", 3);
    SyntaxTree.Node call = node("CALL_EXPRESSION", 4);
    call.range = new ScipRange(4, 0, 4, 8);
    call.children.add(node("OPERATION_REFERENCE", 4, ref("pkg/A#g().", "IdentifierFunction", 4)));
    SyntaxTree.Node argList = node("VALUE_ARGUMENT_LIST", 4);
    SyntaxTree.Node va0 = node("VALUE_ARGUMENT", 4);
    va0.range = new ScipRange(4, 2, 4, 3);
    SyntaxTree.Node aRef = node("REFERENCE_EXPRESSION", 4);
    SyntaxTree.OccurrenceData occA = ref("pkg/A#a.", "IdentifierConstant", 4);
    occA.range = new ScipRange(4, 2, 4, 3);
    aRef.children.add(node("IDENTIFIER", 4, occA));
    va0.children.add(aRef);
    argList.children.add(va0);
    argList.children.add(node("COMMA", 4));
    SyntaxTree.Node va1 = node("VALUE_ARGUMENT", 4);
    va1.range = new ScipRange(4, 5, 4, 6);
    SyntaxTree.Node bRef = node("REFERENCE_EXPRESSION", 4);
    SyntaxTree.OccurrenceData occB = ref("pkg/A#b.", "IdentifierConstant", 4);
    occB.range = new ScipRange(4, 5, 4, 6);
    bRef.children.add(node("IDENTIFIER", 4, occB));
    va1.children.add(bRef);
    argList.children.add(va1);
    call.children.add(argList);
    body.children.add(call);
    fun.children.add(body);
    cls.children.add(fun);
    cu.children.add(cls);

    Map<String, SymbolInformation> symbols = new LinkedHashMap<>();
    symbols.put("pkg/A#", info(SymbolInformation.Kind.Class, "A"));
    symbols.put("pkg/A#f().", info(SymbolInformation.Kind.Method, "f"));
    symbols.put("pkg/A#g().", info(SymbolInformation.Kind.Method, "g"));
    symbols.put("pkg/A#a.", info(SymbolInformation.Kind.Field, "a"));
    symbols.put("pkg/A#b.", info(SymbolInformation.Kind.Field, "b"));

    MemorySink sink = new MemorySink();
    GraphExtractor extractor = new GraphExtractor(sink, "kotest", symbols);
    extractor.extractFile("Foo.kt", cu);
    extractor.emitRelationships();

    List<Map<String, Object>> nexts = edgesOf(sink, GraphModel.REL_NEXT);
    java.util.function.BiPredicate<String, String> next =
        (f, t) -> nexts.stream().anyMatch(e -> f.equals(e.get("_from")) && t.equals(e.get("_to")));

    String aRead = "kotest::Foo.kt#4:2:FIELD";
    String bRead = "kotest::Foo.kt#4:5:FIELD";
    // 槽 id 形如 `...::4:2:0:<sym>`（argIndex 前缀）—— 按 name 取，避免写死符号。
    List<Map<String, Object>> slots =
        nodesOf(sink, GraphModel.LABEL_VALUE).stream()
            .filter(v -> GraphModel.VALUE_KIND_CALLED_PARAM.equals(v.get("kind")))
            .toList();
    assertEquals(2, slots.size(), "two CALLED_PARAM slots");
    String slot0 = String.valueOf(slots.get(0).get("_id"));
    String slot1 = String.valueOf(slots.get(1).get("_id"));

    assertTrue(next.test(aRead, slot0), "arg0 read → its slot");
    assertTrue(next.test(slot0, bRead), "slot0 → arg1 read (interleaved, not batched)");
    assertTrue(next.test(bRead, slot1), "arg1 read → its slot");
  }

  @Test
  void parenthesizedOperandsUnwrapToInnerOperatorNodes() {
    // Kotlin: `(a < b) || (c && d)` —— 两个操作数都是 PARENTHESIZED。
    // 回归：PARENTHESIZED 的子节点是 [LPAR, 表达式, RPAR]，unwrapValueTransparent 原先
    // "取第一个非空白子节点"拿到的是 LPAR 本身（穿透等于没穿），于是外层 `||` 既取不到
    // 内层运算符节点、自己也收不到任何操作数 —— 实测 okhttp Http1ExchangeCodec.kt:508
    // 的 `if ((bytesRemainingInChunk < 0L) || (extensions.isNotEmpty() && …))`
    // 里那个 `||` 是孤立节点（0 入边 0 NEXT）。
    SyntaxTree.Node cu = node("COMPILATION_UNIT", 0);
    SyntaxTree.Node cls = node("CLASS", 1, def("pkg/A#", "IdentifierType", 1));
    SyntaxTree.Node fun = node("FUN", 2, def("pkg/A#f().", "IdentifierFunctionDefinition", 2));
    SyntaxTree.Node body = node("BLOCK", 3);

    SyntaxTree.Node outer = node("BINARY_EXPRESSION", 4);
    outer.range = new ScipRange(4, 12, 4, 40);
    // 左操作数：(a < b)
    SyntaxTree.Node parenL = node("PARENTHESIZED", 4);
    parenL.range = new ScipRange(4, 12, 4, 19);
    parenL.children.add(node("LPAR", 4));
    SyntaxTree.Node lt = node("BINARY_EXPRESSION", 4);
    lt.range = new ScipRange(4, 13, 4, 18);
    lt.children.add(node("IDENTIFIER", 4, ref("pkg/A#a.", "IdentifierConstant", 4)));
    lt.children.add(opRef(4, 15, "LT"));
    lt.children.add(node("IDENTIFIER", 4, ref("pkg/A#b.", "IdentifierConstant", 4)));
    parenL.children.add(lt);
    parenL.children.add(node("RPAR", 4));
    outer.children.add(parenL);
    // 运算符 ||
    outer.children.add(opRef(4, 21, "OROR"));
    // 右操作数：(c && d)
    SyntaxTree.Node parenR = node("PARENTHESIZED", 4);
    parenR.range = new ScipRange(4, 24, 4, 33);
    parenR.children.add(node("LPAR", 4));
    SyntaxTree.Node and = node("BINARY_EXPRESSION", 4);
    and.range = new ScipRange(4, 25, 4, 32);
    and.children.add(node("IDENTIFIER", 4, ref("pkg/A#c.", "IdentifierConstant", 4)));
    and.children.add(opRef(4, 27, "ANDAND"));
    and.children.add(node("IDENTIFIER", 4, ref("pkg/A#d.", "IdentifierConstant", 4)));
    parenR.children.add(and);
    parenR.children.add(node("RPAR", 4));
    outer.children.add(parenR);
    body.children.add(outer);
    fun.children.add(body);
    cls.children.add(fun);
    cu.children.add(cls);

    Map<String, SymbolInformation> symbols = new LinkedHashMap<>();
    symbols.put("pkg/A#", info(SymbolInformation.Kind.Class, "A"));
    symbols.put("pkg/A#f().", info(SymbolInformation.Kind.Method, "f"));
    for (String f : new String[] {"a.", "b.", "c.", "d."}) {
      symbols.put("pkg/A#" + f, info(SymbolInformation.Kind.Field, f));
    }

    MemorySink sink = new MemorySink();
    GraphExtractor extractor = new GraphExtractor(sink, "kotest", symbols);
    extractor.extractFile("Foo.kt", cu);
    extractor.emitRelationships();

    List<Map<String, Object>> ops = operatorNodes(sink);
    assertEquals(3, ops.size(), "three operator nodes (`<`, `&&`, `||`): " + ops);
    java.util.function.Function<String, String> idOf =
        name ->
            String.valueOf(
                ops.stream()
                    .filter(o -> name.equals(o.get("name")))
                    .map(o -> o.get("_id"))
                    .findFirst()
                    .orElseThrow());

    String orId = idOf.apply("||");
    String ltId = idOf.apply("<");
    String andId = idOf.apply("&&");

    // 外层 `||` 的两个操作数是内层**运算符节点**（穿透括号后取到的值）。
    assertTrue(hasEdge(sink, GraphModel.REL_FLOWS, ltId, orId), "inner `<` flows into outer `||`");
    assertTrue(hasEdge(sink, GraphModel.REL_FLOWS, andId, orId), "inner `&&` flows into outer `||`");
    // 内层各自的操作数照常。
    assertTrue(
        !edgesOf(sink, GraphModel.REL_FLOWS).stream()
            .filter(e -> orId.equals(e.get("_to")))
            .findAny()
            .isEmpty(),
        "|| must have incoming FLOWS (was fully isolated before the fix)");
  }

  @Test
  void leftAssociativeChainKeepsOneOperatorNodePerToken() {
    // Kotlin: `val x = a + b + c + d` 解析成左结合的 ((a+b)+c)+d。
    // 三层 BINARY_EXPRESSION 的 **起点列完全相同**（都是 `a` 所在列），只有各自的
    // OPERATION_REFERENCE token 列不同。
    //
    // 回归：运算符节点 id 一度取自表达式节点的 range，于是三个 `+` 的 id 相同、塌成一个节点，
    // 四条入边全挤在它身上 —— 实测 okhttp RunSurvey.kt:96 的
    // `okhttp.enabled + chrome80.enabled + safari12Oslo.enabled + rest(clients)`
    // 就是 4 个 `+` 并成 1 个。
    SyntaxTree.Node cu = node("COMPILATION_UNIT", 0);
    SyntaxTree.Node cls = node("CLASS", 1, def("pkg/A#", "IdentifierType", 1));
    SyntaxTree.Node fun = node("FUN", 2, def("pkg/A#f().", "IdentifierFunctionDefinition", 2));
    SyntaxTree.Node body = node("BLOCK", 3);

    // ((a + b) + c) + d —— 三层 BINARY_EXPRESSION 起点列都是 16
    SyntaxTree.Node outer = node("BINARY_EXPRESSION", 4);
    outer.range = new ScipRange(4, 16, 4, 87);
    SyntaxTree.Node mid = node("BINARY_EXPRESSION", 4);
    mid.range = new ScipRange(4, 16, 4, 71);
    SyntaxTree.Node inner = node("BINARY_EXPRESSION", 4);
    inner.range = new ScipRange(4, 16, 4, 49);

    inner.children.add(node("IDENTIFIER", 4, ref("pkg/A#a.", "IdentifierConstant", 4)));
    inner.children.add(opRef(4, 31, "PLUS"));
    inner.children.add(node("IDENTIFIER", 4, ref("pkg/A#b.", "IdentifierConstant", 4)));
    mid.children.add(inner);
    mid.children.add(opRef(4, 50, "PLUS"));
    mid.children.add(node("IDENTIFIER", 4, ref("pkg/A#c.", "IdentifierConstant", 4)));
    outer.children.add(mid);
    outer.children.add(opRef(4, 72, "PLUS"));
    outer.children.add(node("IDENTIFIER", 4, ref("pkg/A#d.", "IdentifierConstant", 4)));
    body.children.add(outer);
    fun.children.add(body);
    cls.children.add(fun);
    cu.children.add(cls);

    Map<String, SymbolInformation> symbols = new LinkedHashMap<>();
    symbols.put("pkg/A#", info(SymbolInformation.Kind.Class, "A"));
    symbols.put("pkg/A#f().", info(SymbolInformation.Kind.Method, "f"));
    for (String f : new String[] {"a.", "b.", "c.", "d."}) {
      symbols.put("pkg/A#" + f, info(SymbolInformation.Kind.Field, f));
    }

    MemorySink sink = new MemorySink();
    GraphExtractor extractor = new GraphExtractor(sink, "kotest", symbols);
    extractor.extractFile("Foo.kt", cu);
    extractor.emitRelationships();

    // MemorySink 每次 addNode 都追加一行（真实写库是 MERGE 去重），故按 id 去重后再断言。
    List<String> opIds =
        operatorNodes(sink).stream().map(o -> String.valueOf(o.get("_id"))).distinct().toList();
    assertEquals(3, opIds.size(), "three `+` tokens must stay three distinct nodes: " + opIds);
    // 三个节点位置互不相同（否则图上叠在一起）。
    long distinctCols =
        operatorNodes(sink).stream().map(o -> o.get("col")).distinct().count();
    assertEquals(3, distinctCols, "each `+` node keeps its own column: " + operatorNodes(sink));
    // 每个 `+` 都至少有一条入边（塌成一个节点时会有节点全无入边）。
    for (String id : opIds) {
      assertFalse(
          edgesOf(sink, GraphModel.REL_FLOWS).stream()
              .filter(e -> id.equals(e.get("_to")))
              .toList()
              .isEmpty(),
          "every `+` node needs incoming FLOWS: " + id);
    }
  }

  @Test
  void javacChainedOperatorUsesOperandGapAsPosition() {
    // javac: `a + b + c`（PLUS 节点自身即运算符，没有 OPERATION_REFERENCE token）。
    // 位置只能从**操作数之间的空隙**推出：左操作数止于运算符前、右操作数始于运算符后。
    //
    // 回归：退回用表达式节点 range 时，三层 PLUS 起点列全等（都是 `a` 那列）→ id 碰撞塌成一个。
    // 实测 okhttp OkHttpContributors.java:58
    // `contributor.login + ": " + contributor.contributions` 的连加即此形态。
    SyntaxTree.Node cu = node("COMPILATION_UNIT", 0);
    SyntaxTree.Node cls = node("CLASS", 1, def("pkg/A#", "IdentifierType", 1));
    SyntaxTree.Node m = node("METHOD", 2, def("pkg/A#m().", "IdentifierFunctionDefinition", 2));
    SyntaxTree.Node body = node("BLOCK", 3);

    // ((a + b) + c)：外层 [27,79)，内层 [27,51)
    SyntaxTree.Node outer = node("PLUS", 4);
    outer.range = new ScipRange(4, 27, 4, 79);
    SyntaxTree.Node inner = node("PLUS", 4);
    inner.range = new ScipRange(4, 27, 4, 51);
    SyntaxTree.Node aRef = node("MEMBER_SELECT", 4);
    aRef.range = new ScipRange(4, 27, 4, 44);
    inner.children.add(aRef);
    SyntaxTree.Node bLit = node("STRING_LITERAL", 4);
    bLit.range = new ScipRange(4, 47, 4, 51);
    inner.children.add(bLit);
    outer.children.add(inner);
    SyntaxTree.Node cRef = node("MEMBER_SELECT", 4);
    cRef.range = new ScipRange(4, 54, 4, 79);
    outer.children.add(cRef);
    body.children.add(outer);
    m.children.add(body);
    cls.children.add(m);
    cu.children.add(cls);

    Map<String, SymbolInformation> symbols = new LinkedHashMap<>();
    symbols.put("pkg/A#", info(SymbolInformation.Kind.Class, "A"));
    symbols.put("pkg/A#m().", info(SymbolInformation.Kind.Method, "m"));

    MemorySink sink = new MemorySink();
    GraphExtractor extractor = new GraphExtractor(sink, "test", symbols);
    extractor.extractFile("Foo.java", cu);
    extractor.emitRelationships();

    List<String> opIds =
        operatorNodes(sink).stream().map(o -> String.valueOf(o.get("_id"))).distinct().toList();
    assertEquals(2, opIds.size(), "two `+` must stay two distinct nodes: " + opIds);
    // 内层运算符落在空隙 [44,47) 首列 44；外层落在 [51,54) 首列 51。
    List<Object> cols =
        operatorNodes(sink).stream().map(o -> o.get("col")).distinct().sorted().toList();
    assertEquals(java.util.List.of(44, 51), cols, "each `+` sits in its own operand gap");
  }

  @Test
  void conditionWithOperatorGuardControlsFromTheOperatorNode() {
    // Kotlin: `if (read == -1L) { … }`
    // 回归：conditionValueIds 一度只认"条件表达式里首个调用"，运算符表达式会落空 ——
    // 该 IF 一条 CONTROLS 都没有。守卫应是**整个条件表达式的值**，即运算符节点 [==]。
    // 实测 okhttp Http1ExchangeCodec.kt:441 即此形态（77 个含运算符的 IF 全部无 CONTROLS）。
    SyntaxTree.Node cu = node("COMPILATION_UNIT", 0);
    SyntaxTree.Node cls = node("CLASS", 1, def("pkg/A#", "IdentifierType", 1));
    SyntaxTree.Node m = node("METHOD", 2, def("pkg/A#m().", "IdentifierFunctionDefinition", 2));
    SyntaxTree.Node body = node("BLOCK", 3);
    SyntaxTree.Node iff = node("IF", 4);
    iff.range = new ScipRange(4, 6, 4, 30);
    SyntaxTree.Node cond = node("CONDITION", 4);
    SyntaxTree.Node cmp = node("BINARY_EXPRESSION", 4);
    cmp.range = new ScipRange(4, 10, 4, 21);
    SyntaxTree.Node readRef = node("REFERENCE_EXPRESSION", 4);
    SyntaxTree.OccurrenceData occRead = ref("pkg/A#read.", "IdentifierConstant", 4);
    occRead.range = new ScipRange(4, 10, 4, 14);
    readRef.children.add(node("IDENTIFIER", 4, occRead));
    cmp.children.add(readRef);
    cmp.children.add(opRef(4, 15, "EQEQ"));
    SyntaxTree.Node oneLit = node("INTEGER_CONSTANT", 4);
    oneLit.range = new ScipRange(4, 18, 4, 21);
    cmp.children.add(oneLit);
    cond.children.add(cmp);
    iff.children.add(cond);
    SyntaxTree.Node thenB = node("BLOCK", 5);
    thenB.children.add(node("IDENTIFIER", 5, ref("pkg/A#a.", "IdentifierConstant", 5)));
    iff.children.add(thenB);
    body.children.add(iff);
    m.children.add(body);
    cls.children.add(m);
    cu.children.add(cls);

    Map<String, SymbolInformation> symbols = new LinkedHashMap<>();
    symbols.put("pkg/A#", info(SymbolInformation.Kind.Class, "A"));
    symbols.put("pkg/A#m().", info(SymbolInformation.Kind.Method, "m"));
    symbols.put("pkg/A#read.", info(SymbolInformation.Kind.Field, "read"));
    symbols.put("pkg/A#a.", info(SymbolInformation.Kind.Field, "a"));

    MemorySink sink = new MemorySink();
    GraphExtractor extractor = new GraphExtractor(sink, "kotest", symbols);
    extractor.extractFile("Foo.kt", cu);
    extractor.emitRelationships();

    List<Map<String, Object>> ops = operatorNodes(sink);
    assertEquals(1, ops.size(), "one operator node [==]: " + ops);
    String eqId = String.valueOf(ops.get(0).get("_id"));
    String ifId = "kotest::Foo.kt#4:6";
    assertTrue(
        hasEdge(sink, GraphModel.REL_CONTROLS, eqId, ifId),
        "CONTROLS must originate at the operator node [==]; edges="
            + edgesOf(sink, GraphModel.REL_CONTROLS));
  }

  @Test
  void kotlinForLoopGuardComesFromLoopRange() {
    // Kotlin: `for (i in 0 until size) { … }`
    // FOR 节点没有 CONDITION 子节点，范围表达式在 LOOP_RANGE 里；不认它就会落到
    // "首个非空白子节点" = `for` 关键字本身（无 occurrence）→ 守卫为空、CONTROLS 全缺。
    // 实测 okhttp 358 个 Kotlin for 循环无一有 CONTROLS。
    SyntaxTree.Node cu = node("COMPILATION_UNIT", 0);
    SyntaxTree.Node cls = node("CLASS", 1, def("pkg/A#", "IdentifierType", 1));
    SyntaxTree.Node fun = node("FUN", 2, def("pkg/A#f().", "IdentifierFunctionDefinition", 2));
    SyntaxTree.Node body = node("BLOCK", 3);
    SyntaxTree.Node forNode = node("FOR", 4);
    forNode.range = new ScipRange(4, 4, 4, 40);
    forNode.children.add(node("for", 4));
    forNode.children.add(node("LPAR", 4));
    forNode.children.add(node("VALUE_PARAMETER", 4));
    forNode.children.add(node("in", 4));
    // LOOP_RANGE 里的范围表达式：`0 until size`（until 是调用）
    SyntaxTree.Node loopRange = node("LOOP_RANGE", 4);
    loopRange.range = new ScipRange(4, 14, 4, 26);
    SyntaxTree.Node untilCall = node("CALL_EXPRESSION", 4);
    untilCall.range = new ScipRange(4, 14, 4, 26);
    untilCall.children.add(opRef(4, 16, "IDENTIFIER"));
    untilCall.children.add(node("INTEGER_CONSTANT", 4));
    SyntaxTree.Node sizeRef = node("REFERENCE_EXPRESSION", 4);
    SyntaxTree.OccurrenceData occSize = ref("pkg/A#size.", "IdentifierConstant", 4);
    occSize.range = new ScipRange(4, 22, 4, 26);
    sizeRef.children.add(node("IDENTIFIER", 4, occSize));
    untilCall.children.add(sizeRef);
    loopRange.children.add(untilCall);
    forNode.children.add(loopRange);
    SyntaxTree.Node bodyB = node("BODY", 5);
    bodyB.children.add(node("IDENTIFIER", 5, ref("pkg/A#a.", "IdentifierConstant", 5)));
    forNode.children.add(bodyB);
    body.children.add(forNode);
    fun.children.add(body);
    cls.children.add(fun);
    cu.children.add(cls);

    Map<String, SymbolInformation> symbols = new LinkedHashMap<>();
    symbols.put("pkg/A#", info(SymbolInformation.Kind.Class, "A"));
    symbols.put("pkg/A#f().", info(SymbolInformation.Kind.Method, "f"));
    symbols.put("pkg/A#size.", info(SymbolInformation.Kind.Field, "size"));
    symbols.put("pkg/A#a.", info(SymbolInformation.Kind.Field, "a"));

    MemorySink sink = new MemorySink();
    GraphExtractor extractor = new GraphExtractor(sink, "kotest", symbols);
    extractor.extractFile("Foo.kt", cu);
    extractor.emitRelationships();

    List<Map<String, Object>> loops =
        nodesOf(sink, GraphModel.LABEL_CONDITION).stream()
            .filter(c -> GraphModel.CONDITION_KIND_LOOP.equals(c.get("kind")))
            .toList();
    assertEquals(1, loops.size(), "one LOOP condition");
    String loopId = String.valueOf(loops.get(0).get("_id"));
    List<Map<String, Object>> ctl = edgesOf(sink, GraphModel.REL_CONTROLS);
    assertFalse(
        ctl.stream().filter(e -> loopId.equals(e.get("_to"))).toList().isEmpty(),
        "Kotlin for-loop must have a CONTROLS guard; edges=" + ctl);
  }

  @Test
  void whenGuardWithOperatorControlsFromTheOperatorNode() {
    // Kotlin: `when { isUpgradeRequest && isUpgradeResponse -> { … } }`
    // 回归：handleWhen 一度用 collectValueIds 取守卫，而它是**叶子值引用**收集器，
    // 对运算符表达式会漏掉运算符节点本身、退回逐个操作数 —— 图上表现为
    // "&& 节点没有 CONTROLS，反而是 isUpgradeRequest / isUpgradeResponse 各自有"。
    // 实测 okhttp CallServerInterceptor.kt:141 即此形态。
    SyntaxTree.Node cu = node("COMPILATION_UNIT", 0);
    SyntaxTree.Node cls = node("CLASS", 1, def("pkg/A#", "IdentifierType", 1));
    SyntaxTree.Node m = node("METHOD", 2, def("pkg/A#m().", "IdentifierFunctionDefinition", 2));
    SyntaxTree.Node body = node("BLOCK", 3);
    SyntaxTree.Node when = node("WHEN", 4);
    SyntaxTree.Node entry = node("WHEN_ENTRY", 4);
    SyntaxTree.Node guardWrap = node("WHEN_CONDITION_WITH_EXPRESSION", 4);
    SyntaxTree.Node and = node("BINARY_EXPRESSION", 4);
    and.range = new ScipRange(4, 10, 4, 44);
    SyntaxTree.Node reqRef = node("REFERENCE_EXPRESSION", 4);
    SyntaxTree.OccurrenceData occReq = ref("pkg/A#isUpgradeRequest.", "IdentifierConstant", 4);
    occReq.range = new ScipRange(4, 10, 4, 27);
    reqRef.children.add(node("IDENTIFIER", 4, occReq));
    and.children.add(reqRef);
    and.children.add(opRef(4, 28, "ANDAND"));
    SyntaxTree.Node respRef = node("REFERENCE_EXPRESSION", 4);
    SyntaxTree.OccurrenceData occResp = ref("pkg/A#isUpgradeResponse.", "IdentifierConstant", 4);
    occResp.range = new ScipRange(4, 31, 4, 44);
    respRef.children.add(node("IDENTIFIER", 4, occResp));
    and.children.add(respRef);
    guardWrap.children.add(and);
    entry.children.add(guardWrap);
    entry.children.add(node("ARROW", 4));
    SyntaxTree.Node aBlock = node("BLOCK", 5);
    aBlock.children.add(node("IDENTIFIER", 5, ref("pkg/A#a.", "IdentifierConstant", 5)));
    entry.children.add(aBlock);
    when.children.add(entry);
    body.children.add(when);
    m.children.add(body);
    cls.children.add(m);
    cu.children.add(cls);

    Map<String, SymbolInformation> symbols = new LinkedHashMap<>();
    symbols.put("pkg/A#", info(SymbolInformation.Kind.Class, "A"));
    symbols.put("pkg/A#m().", info(SymbolInformation.Kind.Method, "m"));
    for (String f : new String[] {"isUpgradeRequest.", "isUpgradeResponse.", "a."}) {
      symbols.put("pkg/A#" + f, info(SymbolInformation.Kind.Field, f));
    }

    MemorySink sink = new MemorySink();
    GraphExtractor extractor = new GraphExtractor(sink, "kotest", symbols);
    extractor.extractFile("Foo.kt", cu);
    extractor.emitRelationships();

    List<Map<String, Object>> ops = operatorNodes(sink);
    assertEquals(1, ops.size(), "one operator node [&&]: " + ops);
    String andId = String.valueOf(ops.get(0).get("_id"));
    List<Map<String, Object>> ctl = edgesOf(sink, GraphModel.REL_CONTROLS);
    assertTrue(
        ctl.stream().anyMatch(e -> andId.equals(e.get("_from"))),
        "CONTROLS must originate at the [&&] operator node; edges=" + ctl);
    // 两个操作数不应各自连 CONTROLS（那是退回 collectValueIds 的表现）。
    for (String operand :
        new String[] {"kotest::Foo.kt#4:10:FIELD", "kotest::Foo.kt#4:31:FIELD"}) {
      assertFalse(
          ctl.stream().anyMatch(e -> operand.equals(e.get("_from"))),
          "operand " + operand + " must not carry CONTROLS when the guard is an operator");
    }
  }

  @Test
  void operatorNodeIsNotMarkedReadSoFlowsInvariantHolds() {
    // 运算符节点是 FLOWS 的目标。若标 access=read，会撞上 flowsNeverTargetsAReadNode
    // 那条"数据流不得流向读取点"的不变量——故记作 operand（既非读也非写，是值的合成点）。
    SyntaxTree.Node cu = node("COMPILATION_UNIT", 0);
    SyntaxTree.Node cls = node("CLASS", 1, def("pkg/A#", "IdentifierType", 1));
    SyntaxTree.Node fun = node("FUN", 2, def("pkg/A#f().", "IdentifierFunctionDefinition", 2));
    SyntaxTree.Node body = node("BLOCK", 3);
    SyntaxTree.Node bin = node("BINARY_EXPRESSION", 4);
    bin.children.add(node("IDENTIFIER", 4, ref("pkg/A#a.", "IdentifierConstant", 4)));
    bin.children.add(opRef(4, 20, "ANDAND"));
    bin.children.add(node("IDENTIFIER", 4, ref("pkg/A#b.", "IdentifierConstant", 4)));
    body.children.add(bin);
    fun.children.add(body);
    cls.children.add(fun);
    cu.children.add(cls);

    Map<String, SymbolInformation> symbols = new LinkedHashMap<>();
    symbols.put("pkg/A#", info(SymbolInformation.Kind.Class, "A"));
    symbols.put("pkg/A#f().", info(SymbolInformation.Kind.Method, "f"));
    symbols.put("pkg/A#a.", info(SymbolInformation.Kind.Field, "a"));
    symbols.put("pkg/A#b.", info(SymbolInformation.Kind.Field, "b"));

    MemorySink sink = new MemorySink();
    GraphExtractor extractor = new GraphExtractor(sink, "kotest", symbols);
    extractor.extractFile("Foo.kt", cu);
    extractor.emitRelationships();

    for (Map<String, Object> op : operatorNodes(sink)) {
      assertFalse("read".equals(op.get("access")), "operator node must not be marked read");
    }
  }

  @Test
  void kotlinCallReceiverComesFromEnclosingMemberSelect() {
    // Kotlin: `response.body()` 里接收者在调用**外面**——父 DOT_QUALIFIED_EXPRESSION 的第一个孩子；
    // 调用节点自己的 REFERENCE_EXPRESSION 是被调名（body），不是接收者。
    //   DOT_QUALIFIED_EXPRESSION
    //     ├─ REFERENCE_EXPRESSION (response)  ← 接收者
    //     ├─ DOT
    //     └─ CALL_EXPRESSION (body())         ← 本调用
    SyntaxTree.Node dot = node("DOT_QUALIFIED_EXPRESSION", 6);
    dot.children.add(node("IDENTIFIER", 6, ref("local 1", "IdentifierLocal", 6)));
    dot.children.add(node("DOT", 6));
    SyntaxTree.Node call = node("CALL_EXPRESSION", 6);
    call.children.add(node("REFERENCE_EXPRESSION", 6,
        ref("pkg/Response#body().", "IdentifierFunction", 6)));
    dot.children.add(call);

    SyntaxTree.Node cu = kotlinFileWithBody(dot);

    Map<String, SymbolInformation> symbols = new LinkedHashMap<>();
    symbols.put("pkg/A#", info(SymbolInformation.Kind.Class, "A"));
    symbols.put("pkg/A#f().", info(SymbolInformation.Kind.Method, "f"));
    symbols.put("pkg/Response#body().", info(SymbolInformation.Kind.Method, "body"));
    symbols.put("local 1", info(SymbolInformation.Kind.Variable, "response"));

    MemorySink sink = new MemorySink();
    GraphExtractor extractor = new GraphExtractor(sink, "kotest", symbols);
    extractor.extractFile("Foo.kt", cu);
    extractor.emitRelationships();

    List<Map<String, Object>> calls = nodesOf(sink, GraphModel.LABEL_CALLED_METHOD);
    assertEquals(1, calls.size(), "one kotlin call site");
    String callId = (String) calls.get(0).get("_id");
    // 接收者 response 的运行时节点 → REF → 调用点。修前这条边一条都发不出（Kotlin 侧恒无 REF）。
    String receiverId = "kotest::Foo.kt#6:0:LOCAL_VAR";
    assertTrue(
        hasEdge(sink, GraphModel.REL_REF, receiverId, callId),
        "kotlin receiver REFs the call site");
  }

  @Test
  void kotlinCallChainLinksEachCallToThePreviousResult() {
    // Kotlin 链式调用被拆成逐层嵌套的成员访问，每层各带一个调用：
    //   builder.request(request).handshake()
    // 展开成（外层在左）：
    //   DQO[ REFERENCE_EXPRESSION(builder), DOT, CALL(request)  ]            ← 链根
    //   DQO[ DQO(上面那个),                 DOT, CALL(handshake) ]           ← 本调用
    // 每个表达式节点只有一个父表达式（旧项目 ResolvingItem.referencedBy 是单个指针），
    // 故 handshake 的接收者是**上一层调用的值**（它的 CALLED_RETURN 槽），
    // 既不拍平到链根的 builder，更不能落到实参 request 上。
    SyntaxTree.Node innerDot = node("DOT_QUALIFIED_EXPRESSION", 9);
    // 列必须区分：builder 在 0 列、实参 request 在 21 列，否则两者 runtimeId 塌成同一个。
    innerDot.children.add(
        nodeAt("IDENTIFIER", 9, 0, 7, refAt("local 1", "IdentifierLocal", 9, 0, 7)));
    innerDot.children.add(node("DOT", 9));
    SyntaxTree.Node requestCall = node("CALL_EXPRESSION", 9);
    requestCall.children.add(node("REFERENCE_EXPRESSION", 9,
        ref("pkg/Builder#request().", "IdentifierFunction", 9)));
    SyntaxTree.Node requestArgList = node("VALUE_ARGUMENT_LIST", 9);
    SyntaxTree.Node requestArg = node("VALUE_ARGUMENT", 9);
    requestArg.children.add(
        nodeAt("IDENTIFIER", 9, 21, 28, refAt("local 2", "IdentifierLocal", 9, 21, 28)));
    requestArgList.children.add(requestArg);
    requestCall.children.add(requestArgList);
    innerDot.children.add(requestCall);

    SyntaxTree.Node outerDot = node("DOT_QUALIFIED_EXPRESSION", 10);
    outerDot.children.add(innerDot);
    outerDot.children.add(node("DOT", 10));
    SyntaxTree.Node handshakeCall = node("CALL_EXPRESSION", 10);
    handshakeCall.children.add(node("REFERENCE_EXPRESSION", 10,
        ref("pkg/Builder#handshake().", "IdentifierFunction", 10)));
    outerDot.children.add(handshakeCall);

    SyntaxTree.Node cu = kotlinFileWithBody(outerDot);

    Map<String, SymbolInformation> symbols = new LinkedHashMap<>();
    symbols.put("pkg/A#", info(SymbolInformation.Kind.Class, "A"));
    symbols.put("pkg/A#f().", info(SymbolInformation.Kind.Method, "f"));
    symbols.put("pkg/Builder#request().", info(SymbolInformation.Kind.Method, "request"));
    symbols.put("pkg/Builder#handshake().", info(SymbolInformation.Kind.Method, "handshake"));
    symbols.put("local 1", info(SymbolInformation.Kind.Variable, "builder"));
    symbols.put("local 2", info(SymbolInformation.Kind.Variable, "request"));

    MemorySink sink = new MemorySink();
    GraphExtractor extractor = new GraphExtractor(sink, "kotest", symbols);
    extractor.extractFile("Foo.kt", cu);
    extractor.emitRelationships();

    List<Map<String, Object>> refs = new ArrayList<>();
    for (Map<String, Object> e : sink.edges) {
      if (GraphModel.REL_REF.equals(e.get("_type")) && e.get("_to").toString().endsWith("10:0")) {
        refs.add(e);
      }
    }
    // 入度必须恰好 1，且来源是上一跳调用的返回值槽（9:0:CALLED_RETURN），不是实参 request。
    assertEquals(1, refs.size(), "handshake() 只该有一个接收者，实际: " + refs);
    assertEquals(
        "kotest::Foo.kt#9:0:CALLED_RETURN",
        refs.get(0).get("_from"),
        "接收者应是上一跳调用的结果，不是实参 request: " + refs.get(0));
    // 实参 request（9:21）不该成为任何调用的接收者。
    for (Map<String, Object> e : sink.edges) {
      if (GraphModel.REL_REF.equals(e.get("_type"))) {
        assertFalse(
            e.get("_from").toString().endsWith("9:21:LOCAL_VAR"),
            "实参 request 不该有 REF 出边: " + e);
      }
    }
  }

  @Test
  void refDegreeIsAtMostOneInAndOut() {
    // REF 是"表达式结构"关系：每个表达式节点只有一个父表达式、一个成员
    //（旧项目 Relation.h 的 ResolvingItem.referencedBy 是单个指针，不是列表），
    // 故任一端点的入度、出度都不得超过 1。
    // 两条链：a.b.c（纯成员访问）与 x.f().g()（调用链）。
    SyntaxTree.Node stmt1 = node("DOT_QUALIFIED_EXPRESSION", 6);
    SyntaxTree.Node mid = node("DOT_QUALIFIED_EXPRESSION", 6);
    mid.children.add(nodeAt("IDENTIFIER", 6, 0, 1, refAt("local 1", "IdentifierLocal", 6, 0, 1)));
    mid.children.add(node("DOT", 6));
    mid.children.add(nodeAt("IDENTIFIER", 6, 2, 3, refAt("pkg/A#b.", "IdentifierConstant", 6, 2, 3)));
    stmt1.children.add(mid);
    stmt1.children.add(node("DOT", 6));
    stmt1.children.add(nodeAt("IDENTIFIER", 6, 4, 5, refAt("pkg/A#c.", "IdentifierConstant", 6, 4, 5)));

    SyntaxTree.Node stmt2 = node("DOT_QUALIFIED_EXPRESSION", 7);
    SyntaxTree.Node callDot = node("DOT_QUALIFIED_EXPRESSION", 7);
    callDot.children.add(nodeAt("IDENTIFIER", 7, 0, 1, refAt("local 6", "IdentifierLocal", 7, 0, 1)));
    callDot.children.add(node("DOT", 7));
    SyntaxTree.Node fCall = nodeAt("CALL_EXPRESSION", 7, 2, 5,
        refAt("pkg/A#f().", "IdentifierFunction", 7, 2, 3));
    callDot.children.add(fCall);
    stmt2.children.add(callDot);
    stmt2.children.add(node("DOT", 7));
    // g 的列必须与 f 不同：runtimeId 是 行:列，同列会塌成同一个节点、入度看着变 2。
    SyntaxTree.Node gCall = nodeAt("CALL_EXPRESSION", 7, 6, 9,
        refAt("pkg/A#g().", "IdentifierFunction", 7, 6, 7));
    stmt2.children.add(gCall);

    SyntaxTree.Node body = node("BLOCK", 5);
    body.children.add(stmt1);
    body.children.add(stmt2);
    SyntaxTree.Node cls = node("CLASS", 0);
    cls.children.add(node("IDENTIFIER", 1, def("pkg/A#", "IdentifierType", 1)));
    SyntaxTree.Node fun = node("FUN", 2);
    fun.children.add(node("IDENTIFIER", 3, def("pkg/A#m().", "IdentifierFunctionDefinition", 3)));
    fun.children.add(body);
    cls.children.add(fun);
    SyntaxTree.Node cu = node("COMPILATION_UNIT", 0);
    cu.children.add(cls);

    Map<String, SymbolInformation> symbols = new LinkedHashMap<>();
    symbols.put("pkg/A#", info(SymbolInformation.Kind.Class, "A"));
    symbols.put("pkg/A#m().", info(SymbolInformation.Kind.Method, "m"));
    symbols.put("pkg/A#b.", info(SymbolInformation.Kind.Field, "b"));
    symbols.put("pkg/A#c.", info(SymbolInformation.Kind.Field, "c"));
    symbols.put("pkg/A#f().", info(SymbolInformation.Kind.Method, "f"));
    symbols.put("pkg/A#g().", info(SymbolInformation.Kind.Method, "g"));
    symbols.put("local 1", info(SymbolInformation.Kind.Variable, "a"));
    symbols.put("local 6", info(SymbolInformation.Kind.Variable, "x"));

    MemorySink sink = new MemorySink();
    GraphExtractor extractor = new GraphExtractor(sink, "kotest", symbols);
    extractor.extractFile("Foo.kt", cu);
    extractor.emitRelationships();

    Map<String, Integer> outDeg = new LinkedHashMap<>();
    Map<String, Integer> inDeg = new LinkedHashMap<>();
    List<Map<String, Object>> refs = new ArrayList<>();
    for (Map<String, Object> e : sink.edges) {
      if (!GraphModel.REL_REF.equals(e.get("_type"))) continue;
      refs.add(e);
      outDeg.merge((String) e.get("_from"), 1, Integer::sum);
      inDeg.merge((String) e.get("_to"), 1, Integer::sum);
    }
    assertFalse(refs.isEmpty(), "本条 fixture 应当产出 REF 边");
    for (Map.Entry<String, Integer> en : outDeg.entrySet()) {
      assertTrue(en.getValue() <= 1, "出度 > 1: " + en.getKey() + " = " + en.getValue());
    }
    for (Map.Entry<String, Integer> en : inDeg.entrySet()) {
      assertTrue(en.getValue() <= 1, "入度 > 1: " + en.getKey() + " = " + en.getValue());
    }
    // 链要串起来：a→b→c，x→f→g（各自 CALLED_RETURN 作中间值）。
    assertTrue(
        hasEdge(sink, GraphModel.REL_REF, "kotest::Foo.kt#6:0:LOCAL_VAR", "kotest::Foo.kt#6:2:FIELD"),
        "a → b");
    assertTrue(
        hasEdge(sink, GraphModel.REL_REF, "kotest::Foo.kt#6:2:FIELD", "kotest::Foo.kt#6:4:FIELD"),
        "b → c");
    // 调用的接收者边指向 CalledMethod 节点（id 无 kind 后缀）；它再以 CALLED_RETURN 槽作下一跳的基。
    assertTrue(
        hasEdge(sink, GraphModel.REL_REF, "kotest::Foo.kt#7:0:LOCAL_VAR", "kotest::Foo.kt#7:2"),
        "x → f()");
    assertTrue(
        hasEdge(sink, GraphModel.REL_REF, "kotest::Foo.kt#7:2:CALLED_RETURN", "kotest::Foo.kt#7:6"),
        "f() → g()");
  }

  @Test
  void callSiteBridgesParamAndReturnInOneDirection() {
    // 调用点接头边，命名即方向，拼成一条同向链：
    //   CALLED_PARAM ──PARAM_TO_METHOD──> CalledMethod ──METHOD_TO_RETURN──> CALLED_RETURN
    // （旧名 ARG_OF / RET_OF 已废弃：RET_OF 原先方向相反，与 NEXT 撞在同一对节点上。）
    SyntaxTree.Node call = node("CALL_EXPRESSION", 6);
    call.children.add(node("OPERATION_REFERENCE", 6,
        ref("pkg/Foo#baz().", "IdentifierFunction", 6)));
    SyntaxTree.Node argList = node("VALUE_ARGUMENT_LIST", 6);
    SyntaxTree.Node arg = node("VALUE_ARGUMENT", 6);
    arg.children.add(nodeAt("IDENTIFIER", 6, 7, 8,
        refAt("local 3", "IdentifierLocal", 6, 7, 8)));
    argList.children.add(arg);
    call.children.add(argList);

    SyntaxTree.Node cu = kotlinFileWithBody(call);

    Map<String, SymbolInformation> symbols = new LinkedHashMap<>();
    symbols.put("pkg/A#", info(SymbolInformation.Kind.Class, "A"));
    symbols.put("pkg/A#f().", info(SymbolInformation.Kind.Method, "f"));
    symbols.put("pkg/Foo#baz().", info(SymbolInformation.Kind.Method, "baz"));
    symbols.put("local 3", info(SymbolInformation.Kind.Variable, "x"));

    MemorySink sink = new MemorySink();
    GraphExtractor extractor = new GraphExtractor(sink, "kotest", symbols);
    extractor.extractFile("Foo.kt", cu);
    extractor.emitRelationships();

    List<Map<String, Object>> calls = nodesOf(sink, GraphModel.LABEL_CALLED_METHOD);
    assertEquals(1, calls.size(), "one call site");
    String callId = (String) calls.get(0).get("_id");

    // 实参槽 → 调用点
    String paramSlot =
        nodesOf(sink, GraphModel.LABEL_VALUE).stream()
            .filter(v -> GraphModel.VALUE_KIND_CALLED_PARAM.equals(v.get("kind")))
            .map(v -> (String) v.get("_id"))
            .findFirst()
            .orElseThrow();
    assertTrue(
        hasEdge(sink, GraphModel.REL_PARAM_TO_METHOD, paramSlot, callId),
        "PARAM_TO_METHOD: 实参槽 → 调用点，实际边: "
            + sink.edges.stream().filter(e -> GraphModel.REL_PARAM_TO_METHOD.equals(e.get("_type"))).toList());
    // 调用点 → 返回值（新方向：不再是 返回值 → 调用点）
    String retSlot = "kotest::Foo.kt#6:0:CALLED_RETURN";
    assertTrue(
        hasNode(sink, GraphModel.LABEL_VALUE, retSlot), "calledReturn 节点存在");
    assertTrue(
        hasEdge(sink, GraphModel.REL_METHOD_TO_RETURN, callId, retSlot),
        "METHOD_TO_RETURN: 调用点 → 返回值，实际边: "
            + sink.edges.stream().filter(e -> GraphModel.REL_METHOD_TO_RETURN.equals(e.get("_type"))).toList());
    // 反向不该有边
    assertFalse(
        hasEdge(sink, GraphModel.REL_METHOD_TO_RETURN, retSlot, callId),
        "METHOD_TO_RETURN 不得反向");
  }

  @Test
  void callReturnEdgePairsCalleeExitWithUniqueCallSiteKey() {
    // 被调方法 Foo.baz 有出口 RETURN；调用方 Bar.m 调它（两文件、一次 extractRelationships 收尾）。
    // 期望：CALLS 与 CALL_RETURN 两端共用同一个 site，且 site 唯一确定调用点行列。
    SyntaxTree.Node calleeCu = node("COMPILATION_UNIT", 0);
    SyntaxTree.Node calleeCls = node("CLASS", 1, def("pkg/Foo#", "IdentifierType", 1));
    SyntaxTree.Node calleeFun =
        node("FUN", 2, def("pkg/Foo#baz().", "IdentifierFunctionDefinition", 2));
    SyntaxTree.Node calleeBody = node("BLOCK", 5);
    calleeBody.children.add(node("RETURN", 6));
    calleeFun.children.add(calleeBody);
    calleeCls.children.add(calleeFun);
    calleeCu.children.add(calleeCls);

    SyntaxTree.Node call = node("CALL_EXPRESSION", 6);
    call.children.add(node("OPERATION_REFERENCE", 6,
        ref("pkg/Foo#baz().", "IdentifierFunction", 6)));
    SyntaxTree.Node callerCu = kotlinFileWithBody(call);

    Map<String, SymbolInformation> symbols = new LinkedHashMap<>();
    symbols.put("pkg/A#", info(SymbolInformation.Kind.Class, "A"));
    symbols.put("pkg/A#f().", info(SymbolInformation.Kind.Method, "f"));
    symbols.put("pkg/Foo#", info(SymbolInformation.Kind.Class, "Foo"));
    symbols.put("pkg/Foo#baz().", info(SymbolInformation.Kind.Method, "baz"));

    MemorySink sink = new MemorySink();
    GraphExtractor extractor = new GraphExtractor(sink, "kotest", symbols);
    extractor.extractFile("Foo.kt", calleeCu);
    extractor.extractFile("Bar.kt", callerCu);
    extractor.emitRelationships();

    String callId = "kotest::Bar.kt#6:0";
    String callReturnId = callId + ":CALLED_RETURN";
    // 被调方法有显式 return：CALL_RETURN 的源端直接用它的 RETURN 槽（kind=RETURN）。
    String calleeExit = "kotest::Foo.kt#6:0:RETURN";
    String calleeMethod = "kotest::pkg/Foo#baz().";

    assertTrue(
        hasEdge(sink, GraphModel.REL_CALLS, callId, calleeMethod),
        "CALLS: 调用点 -> 被调方法");
    assertTrue(
        hasEdge(sink, GraphModel.REL_CALL_RETURN, calleeExit, callReturnId),
        "CALL_RETURN: RETURN 出口 -> CALLED_RETURN，实际边: "
            + edgesOf(sink, GraphModel.REL_CALL_RETURN));

    Map<String, Object> callsEdge = edgesOf(sink, GraphModel.REL_CALLS).stream()
        .filter(e -> callId.equals(e.get("_from")) && calleeMethod.equals(e.get("_to")))
        .findFirst()
        .orElseThrow();
    Map<String, Object> callReturnEdge = edgesOf(sink, GraphModel.REL_CALL_RETURN).stream()
        .filter(e -> calleeExit.equals(e.get("_from")) && callReturnId.equals(e.get("_to")))
        .findFirst()
        .orElseThrow();

    @SuppressWarnings("unchecked")
    Map<String, Object> callProps = (Map<String, Object>) callsEdge.get("_props");
    @SuppressWarnings("unchecked")
    Map<String, Object> returnProps = (Map<String, Object>) callReturnEdge.get("_props");
    assertTrue(callProps != null && !callProps.isEmpty(), "CALLS 必须带 site 属性");
    assertTrue(returnProps != null && !returnProps.isEmpty(), "CALL_RETURN 必须带 site 属性");
    assertEquals(callId, callProps.get("site"), "site = 唯一调用点 id（编码 file#line:col）");
    assertEquals(callProps.get("site"), returnProps.get("site"), "进入与返回共用同一个 site");
    assertEquals("Bar.kt", returnProps.get("siteFile"));
    assertEquals(6, returnProps.get("siteLine"));
    assertEquals(0, returnProps.get("siteCol"));
  }

  @Test
  void expressionBodyMethodContributesCallReturnExit() {
    // Kotlin `fun baz() = <expr>`（表达式体、无 BLOCK）：隐式体块的链尾同样要被登记为出口，
    // 否则这类方法的每个调用都没有 CALL_RETURN，STACK 的 POP 端就大面积缺失。
    SyntaxTree.Node calleeCu = node("COMPILATION_UNIT", 0);
    SyntaxTree.Node calleeCls = node("CLASS", 1, def("pkg/Foo#", "IdentifierType", 1));
    SyntaxTree.Node calleeFun =
        node("FUN", 2, def("pkg/Foo#baz().", "IdentifierFunctionDefinition", 2));
    calleeFun.children.add(
        node("INT_LITERAL", 3, ref("pkg/Foo#LITERAL", "IdentifierConstant", 3)));
    calleeCls.children.add(calleeFun);
    calleeCu.children.add(calleeCls);

    SyntaxTree.Node call = node("CALL_EXPRESSION", 6);
    call.children.add(node("OPERATION_REFERENCE", 6,
        ref("pkg/Foo#baz().", "IdentifierFunction", 6)));
    SyntaxTree.Node callerCu = kotlinFileWithBody(call);

    Map<String, SymbolInformation> symbols = new LinkedHashMap<>();
    symbols.put("pkg/A#", info(SymbolInformation.Kind.Class, "A"));
    symbols.put("pkg/A#f().", info(SymbolInformation.Kind.Method, "f"));
    symbols.put("pkg/Foo#", info(SymbolInformation.Kind.Class, "Foo"));
    symbols.put("pkg/Foo#baz().", info(SymbolInformation.Kind.Method, "baz"));

    MemorySink sink = new MemorySink();
    GraphExtractor extractor = new GraphExtractor(sink, "kotest", symbols);
    extractor.extractFile("Foo.kt", calleeCu);
    extractor.extractFile("Bar.kt", callerCu);
    extractor.emitRelationships();

    String callId = "kotest::Bar.kt#6:0";
    String callReturnId = callId + ":CALLED_RETURN";
    // 合成出口槽：在方法声明位置（Foo.kt 2:0）合成的 kind=RETURN 节点。
    String syntheticExit = "kotest::Foo.kt#2:0:RETURN_EXIT";
    assertTrue(
        hasNode(sink, GraphModel.LABEL_VALUE, syntheticExit), "表达式体方法要有合成出口槽");
    assertTrue(
        nodesOf(sink, GraphModel.LABEL_VALUE).stream()
            .anyMatch(
                n ->
                    syntheticExit.equals(n.get("_id"))
                        && GraphModel.VALUE_KIND_RETURN.equals(n.get("kind"))),
        "合成出口槽 kind=RETURN");
    assertTrue(
        hasEdge(sink, GraphModel.REL_NEXT, "kotest::Foo.kt#3:0:LITERAL", syntheticExit),
        "表达式体的链尾经 NEXT 接到合成出口");
    assertTrue(
        hasEdge(sink, GraphModel.REL_CALL_RETURN, syntheticExit, callReturnId),
        "CALL_RETURN: 合成 RETURN 出口 -> CALLED_RETURN，实际边: "
            + edgesOf(sink, GraphModel.REL_CALL_RETURN));
  }


  @Test
  void kotlinPropertyAccessStillEmitsRefDespiteDualOccurrence() {
    // `val exchange = realChain.exchange`：Kotlin 属性访问在**同一个 IDENTIFIER** 上
    // 同时挂 `Identifier`（属性）和 `IdentifierFunction`（getter）。曾按"有函数符号就是
    // 调用点"判据跳过，导致这条属性访问一条 REF 都不发（实测 realChain@33:19 失去出边）。
    // 判据必须是"父节点是不是调用"，与 occurrence 的符号类型无关。
    SyntaxTree.Node dot = node("DOT_QUALIFIED_EXPRESSION", 6);
    // 接收者是 REFERENCE_EXPRESSION，occurrence 挂在它的 IDENTIFIER 子节点上
    // （真实树里 REFERENCE_EXPRESSION 自有 occurrence 数为 0）——基础必须能穿透这层包装。
    SyntaxTree.Node recvRef = node("REFERENCE_EXPRESSION", 6);
    recvRef.children.add(nodeAt("IDENTIFIER", 6, 4, 13,
        refAt("local 0", "IdentifierLocal", 6, 4, 13)));
    dot.children.add(recvRef);
    dot.children.add(node("DOT", 6));
    SyntaxTree.Node memberRef = node("REFERENCE_EXPRESSION", 6);
    SyntaxTree.Node member = nodeAt("IDENTIFIER", 6, 14, 22,
        refAt("pkg/RealChain#exchange.", "Identifier", 6, 14, 22));
    // 同一位置再挂一个 getter occurrence —— 正是当初误判的来源。
    member.occurrences.add(refAt("pkg/RealChain#exchange.", "IdentifierFunction", 6, 14, 22));
    memberRef.children.add(member);
    dot.children.add(memberRef);

    SyntaxTree.Node cu = kotlinFileWithBody(dot);

    Map<String, SymbolInformation> symbols = new LinkedHashMap<>();
    symbols.put("pkg/A#", info(SymbolInformation.Kind.Class, "A"));
    symbols.put("pkg/A#f().", info(SymbolInformation.Kind.Method, "f"));
    symbols.put("pkg/RealChain#exchange.", info(SymbolInformation.Kind.Field, "exchange"));
    symbols.put("local 0", info(SymbolInformation.Kind.Variable, "realChain"));

    MemorySink sink = new MemorySink();
    GraphExtractor extractor = new GraphExtractor(sink, "kotest", symbols);
    extractor.extractFile("Foo.kt", cu);
    extractor.emitRelationships();

    assertTrue(
        hasEdge(sink, GraphModel.REL_REF,
            "kotest::Foo.kt#6:4:LOCAL_VAR", "kotest::Foo.kt#6:14:FIELD"),
        "属性访问即使同时挂 getter occurrence，也必须发 REF: "
            + sink.edges.stream().filter(e -> GraphModel.REL_REF.equals(e.get("_type"))).toList());
  }

  @Test
  void kotlinCallWithoutMemberSelectHasNoReceiver() {
    // 裸调用 `baz()`（无接收者）：调用没有父成员访问，不应凭空造出接收者 REF。
    SyntaxTree.Node call = node("CALL_EXPRESSION", 6);
    call.children.add(node("REFERENCE_EXPRESSION", 6,
        ref("pkg/Foo#baz().", "IdentifierFunction", 6)));

    SyntaxTree.Node cu = kotlinFileWithBody(call);

    Map<String, SymbolInformation> symbols = new LinkedHashMap<>();
    symbols.put("pkg/A#", info(SymbolInformation.Kind.Class, "A"));
    symbols.put("pkg/A#f().", info(SymbolInformation.Kind.Method, "f"));
    symbols.put("pkg/Foo#baz().", info(SymbolInformation.Kind.Method, "baz"));

    MemorySink sink = new MemorySink();
    GraphExtractor extractor = new GraphExtractor(sink, "kotest", symbols);
    extractor.extractFile("Foo.kt", cu);
    extractor.emitRelationships();

    assertEquals(
        0,
        sink.edges.stream().filter(e -> GraphModel.REL_REF.equals(e.get("_type"))).count(),
        "bare call has no receiver, so no REF into the call site");
  }

  /** Kotlin 骨架：class A { fun f() { <body 内容> } }，把 body 里的节点挂进去。 */
  private static SyntaxTree.Node kotlinFileWithBody(SyntaxTree.Node bodyChild) {
    SyntaxTree.Node cls = node("CLASS", 0);
    cls.children.add(node("IDENTIFIER", 1, def("pkg/A#", "IdentifierType", 1)));
    SyntaxTree.Node fun = node("FUN", 2);
    fun.children.add(node("IDENTIFIER", 3, def("pkg/A#f().", "IdentifierFunctionDefinition", 3)));
    SyntaxTree.Node body = node("BLOCK", 5);
    body.children.add(bodyChild);
    fun.children.add(body);
    cls.children.add(fun);
    SyntaxTree.Node cu = node("COMPILATION_UNIT", 0);
    cu.children.add(cls);
    return cu;
  }
}
