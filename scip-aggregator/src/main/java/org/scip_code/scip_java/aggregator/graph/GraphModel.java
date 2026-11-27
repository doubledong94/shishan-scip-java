package org.scip_code.scip_java.aggregator.graph;

/**
 * Graph model constants for the code-graph database (see shishanMcp {@code doc/GRAPH_MODEL.md}).
 *
 * <p>Labels:
 *
 * <ul>
 *   <li>{@code Class}, {@code Method}, {@code Field}: declaration layer.
 *   <li>{@code Value}: runtime value occurrences (reads/writes/called params/returns), distinguished
 *       by the {@code kind} property.
 *   <li>{@code CalledMethod}: one call site instance (also the PARAM_TO_METHOD / METHOD_TO_RETURN hub).
 *   <li>{@code Condition}: a branch node (if/else-if/else/loop).
 * </ul>
 */
public final class GraphModel {

  public static final String LABEL_CLASS = "Class";
  public static final String LABEL_METHOD = "Method";
  public static final String LABEL_FIELD = "Field";
  public static final String LABEL_VALUE = "Value";
  public static final String LABEL_CALLED_METHOD = "CalledMethod";
  public static final String LABEL_CONDITION = "Condition";

  // Definition relationships.
  /**
   * X 定义 Y（"定义者 → 被定义者"）。两种形态共用此名：
   *
   * <ul>
   *   <li>{@code (:Class)-[:DEFINES]->(:Method|:Field)} —— 类定义其成员（原 {@code DECLARES}）。
   *   <li>{@code (:Class)-[:DEFINES]->(:Class)} —— 嵌套类定义。
   *   <li>{@code (:Value)-[:DEFINES]->(:Class)} —— 对象字面量站点定义匿名类（跨层：运行层 → 声明层，
   *       与 {@code CALLS} 同构）。
   * </ul>
   *
   * <p>**不含** {@code (:Method|:Class)-[:DEFINES]->(:Class)}（"外层容器定义该局部类型"）：那会让同一
   * 边名同时承担"容器→成员"与"容器→被定义者"两种读法，方向语义翻转、光看边类型读不出来，已按约定收回。
   */
  public static final String REL_DEFINES = "DEFINES";
  public static final String REL_HAS_PARAM = "HAS_PARAM";
  /** {@code (:Method)-[:RETURNS]->(:Value{kind:'RETURN'})}：方法的 return/出口槽（显式 return 槽或合成的 RETURN_EXIT）。 */
  public static final String REL_RETURNS = "RETURNS";
  public static final String REL_EXTENDS = "EXTENDS";
  public static final String REL_IMPLEMENTS = "IMPLEMENTS";
  public static final String REL_OVERRIDES = "OVERRIDES";

  // Runtime-layer relationships.
  public static final String REL_ROOT = "ROOT";
  public static final String REL_SUB = "SUB";
  public static final String REL_ELSE = "ELSE";
  public static final String REL_LEADS_TO = "LEADS_TO";
  public static final String REL_CALLS = "CALLS";
  /**
   * 调用点接头边（数据轴 ↔ 调用分形轴的交接，本身不成维度）。
   *
   * <p>命名即方向，与旧项目 3 元 Prolog 事实 {@code calledParamToCalledReturn} /
   * {@code calledMethodToCalledReturn} 的 {@code XxxToYyy} 命名一脉相承：
   * <pre>
   *   CALLED_PARAM  ──PARAM_TO_METHOD──>  CalledMethod  ──METHOD_TO_RETURN──>  CALLED_RETURN
   *        实参                              调用点                                返回值
   * </pre>
   * 于是"实参 → 调用 → 返回"是一条同向可走通的链（中间的 METHOD_TO_RETURN 与
   * CalledMethod→CALLED_RETURN 的 NEXT 同向）。
   */
  public static final String REL_PARAM_TO_METHOD = "PARAM_TO_METHOD";
  public static final String REL_METHOD_TO_RETURN = "METHOD_TO_RETURN";
  /**
   * 调用/返回配对边：被调方法的出口事件 → 本次调用的 {@code CALLED_RETURN} 槽。
   *
   * <p>与 {@link #REL_CALLS}（调用点 → 被调方法，进入）成对，构成一条「进入 → 方法体 → 返回」
   * 的完整调用路径。两端都带同一个 {@code site} 属性（= 调用点的唯一 id，编码 {@code file#line:col}），
   * 于是可以在 Cypher 25 的量化路径模式里用
   * {@code STACK PUSH|POP BALANCED site: <边的 site>} 校验「每次进入都配对返回」。
   *
   * <p>只有被调方在本项目内、且其方法体确实产出了出口事件时才建此边；外部依赖调用只有 CALLS。
   */
  public static final String REL_CALL_RETURN = "CALL_RETURN";
  public static final String REL_FLOWS = "FLOWS";
  public static final String REL_CONTROLS = "CONTROLS";
  public static final String REL_REF = "REF";
  public static final String REL_INDEX = "INDEX";
  public static final String REL_NEXT = "NEXT";

  // Value kinds (mirror the old viewer's KEY_TYPE_* concepts, subset relevant to the indexer).
  public static final String VALUE_KIND_PARAM = "PARAM";
  public static final String VALUE_KIND_RETURN = "RETURN";
  /** 抛出点槽（与 RETURN 对称：显式终止事件，非正常出口）。symbol=抛出的异常类型（可空）。 */
  public static final String VALUE_KIND_THROW = "THROW";
  public static final String VALUE_KIND_FIELD = "FIELD";
  public static final String VALUE_KIND_LOCAL_VAR = "LOCAL_VAR";
  public static final String VALUE_KIND_CALLED_PARAM = "CALLED_PARAM";
  public static final String VALUE_KIND_CALLED_RETURN = "CALLED_RETURN";
  public static final String VALUE_KIND_INDEX = "INDEX";
  public static final String VALUE_KIND_DEFAULT_VALUE = "DEFAULT_VALUE";
  public static final String VALUE_KIND_KEY_WORD_VALUE = "KEY_WORD_VALUE";
  public static final String VALUE_KIND_LITERAL = "LITERAL"; // 字面量(字符串/数字/布尔等)
  /**
   * 运算符节点（`&&`/`+`/`==`/`!` 等）。它是**值的汇聚点**：操作数的值 FLOWS 进它，
   * 表达式的下游只认它——对齐旧项目 `visitExpressionLogical` 等
   * （{@code RuntimeVisitor.cpp:1177}）返回 OPTR return 节点的语义。
   *
   * <p>与其它 Value 的区别：**只入 FLOWS，不入 NEXT 执行链**，也不标 read/write
   * （旧项目同样把 OPTR 排除在 code-order 与 runtimeRead/runtimeWrite 之外）。
   */
  public static final String VALUE_KIND_OPERATOR = "OPERATOR";

  // Condition kinds (javac tree kinds).
  public static final String CONDITION_KIND_METHOD = "METHOD";
  public static final String CONDITION_KIND_IF = "IF";
  public static final String CONDITION_KIND_ELSE = "ELSE";
  public static final String CONDITION_KIND_LOOP = "LOOP";
  // 异常处理结构（与 if/else 类似的 Condition 节点）。
  public static final String CONDITION_KIND_TRY = "TRY";
  public static final String CONDITION_KIND_CATCH = "CATCH";
  public static final String CONDITION_KIND_FINALLY = "FINALLY";

  private GraphModel() {}
}
