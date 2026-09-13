package org.scip_code.scip_java.shared;

import java.util.Map;

/**
 * 统一节点 kind 词表。
 *
 * <p>javac 与 kotlinc 把各自的「语法树节点 kind」直接写进 {@link SyntaxTree.Node#kind}：Java 用
 * javac {@code Tree.Kind}（如 {@code METHOD}/{@code WHILE_LOOP}），Kotlin 用 PSI token 类型
 * （如 {@code FUN}/{@code WHILE}）。两者对同一语言构造的命名不同，消费方（GraphExtractor 等）
 * 因而要在两套词汇间桥接。
 *
 * <p>本类把这两种原生词汇映射到一套规范词表（以 Java 词汇为基准），使消费方只需按规范名判类，
 * 而不再区分来源语言。{@link #canonical} 对已经是规范名 / 未知的 kind 原样透传（幂等），
 * Kotlin 独有的构造（如 {@code OBJECT_LITERAL}/{@code WHEN}）与词法 token（{@code WHITE_SPACE}
 * 等）不做映射、保持原样。
 */
public final class NodeKind {

  private NodeKind() {}

  /** 规范：方法（含构造器）。 */
  public static final String METHOD = "METHOD";
  /** 规范：被调方法调用点。 */
  public static final String METHOD_INVOCATION = "METHOD_INVOCATION";
  /** 规范：构造器调用点。 */
  public static final String NEW_CLASS = "NEW_CLASS";
  /** 规范：while 循环。 */
  public static final String WHILE_LOOP = "WHILE_LOOP";
  /** 规范：for 循环。 */
  public static final String FOR_LOOP = "FOR_LOOP";
  /** 规范：do-while 循环。 */
  public static final String DO_WHILE_LOOP = "DO_WHILE_LOOP";
  /** 规范：成员访问。 */
  public static final String MEMBER_SELECT = "MEMBER_SELECT";
  /** 规范：数组访问。 */
  public static final String ARRAY_ACCESS = "ARRAY_ACCESS";
  /** 规范：整数字面量。 */
  public static final String INT_LITERAL = "INT_LITERAL";
  /** 规范：浮点字面量。 */
  public static final String FLOAT_LITERAL = "FLOAT_LITERAL";
  /** 规范：布尔字面量。 */
  public static final String BOOLEAN_LITERAL = "BOOLEAN_LITERAL";
  /** 规范：字符字面量。 */
  public static final String CHAR_LITERAL = "CHAR_LITERAL";
  /** 规范：字符串字面量。 */
  public static final String STRING_LITERAL = "STRING_LITERAL";
  /** 规范：null 字面量。 */
  public static final String NULL_LITERAL = "NULL_LITERAL";

  /** Kotlin 原生 kind → 规范 kind（Java 名与未知名不在表中，自然透传）。 */
  private static final Map<String, String> KOTLIN_CANON =
      Map.ofEntries(
          Map.entry("FUN", METHOD),
          Map.entry("PRIMARY_CONSTRUCTOR", METHOD),
          Map.entry("SECONDARY_CONSTRUCTOR", METHOD),
          Map.entry("WHILE", WHILE_LOOP),
          Map.entry("FOR", FOR_LOOP),
          Map.entry("DO_WHILE", DO_WHILE_LOOP),
          Map.entry("CALL_EXPRESSION", METHOD_INVOCATION),
          Map.entry("CONSTRUCTOR_CALL", NEW_CLASS),
          Map.entry("DOT_QUALIFIED_EXPRESSION", MEMBER_SELECT),
          Map.entry("SAFE_ACCESS_EXPRESSION", MEMBER_SELECT),
          Map.entry("ARRAY_ACCESS_EXPRESSION", ARRAY_ACCESS),
          Map.entry("INTEGER_CONSTANT", INT_LITERAL),
          Map.entry("REAL_CONSTANT", FLOAT_LITERAL),
          Map.entry("BOOLEAN_CONSTANT", BOOLEAN_LITERAL),
          Map.entry("CHARACTER_CONSTANT", CHAR_LITERAL),
          Map.entry("STRING_TEMPLATE", STRING_LITERAL),
          Map.entry("NULL", NULL_LITERAL));

  /** 把某语言原生的节点 kind 归一成规范词表名；未知 / 已是规范名时原样返回。 */
  public static String canonical(String kind) {
    if (kind == null) return null;
    return KOTLIN_CANON.getOrDefault(kind, kind);
  }

  // ---------------------------------------------------------------------------
  // 运算符（OPTR）词表 —— 对齐旧项目 RuntimeVisitor 的各 visitExpression* 方法
  // ---------------------------------------------------------------------------

  /**
   * 运算符节点的 kind（归一化名）。
   *
   * <p>两个前端形态不同：
   *
   * <ul>
   *   <li><b>javac</b>：表达式节点**自身**就是运算符，子节点只有操作数——如 {@code PLUS}、
   *       {@code CONDITIONAL_OR}、{@code NOT_EQUAL_TO}。
   *   <li><b>Kotlin</b>：统一的包装节点 {@code BINARY_EXPRESSION}/{@code PREFIX_EXPRESSION}/
   *       {@code POSTFIX_EXPRESSION}，运算符原文在 {@code OPERATION_REFERENCE} 子节点的
   *       {@code ANDAND}/{@code OROR} 等 token 里。
   * </ul>
   *
   * <p>不含 Kotlin {@code EXCLEXCL}（`!!`）与 {@code ELVIS}（`?:`）：前者是**不影响值的透明
   * 包装**（见 GraphExtractor#unwrapValueTransparent），后者取左操作数的值。给它们建节点会让
   * 取值逻辑取到运算符节点而非真实值。
   */
  public static final java.util.Set<String> OPERATOR_KINDS =
      java.util.Set.of(
          // javac（Java 名即规范名，canonical 幂等透传）
          "PLUS",
          "MINUS",
          "MULTIPLY",
          "DIVIDE",
          "REMAINDER",
          "CONDITIONAL_AND",
          "CONDITIONAL_OR",
          "AND",
          "OR",
          "XOR",
          "EQUAL_TO",
          "NOT_EQUAL_TO",
          "LESS_THAN",
          "GREATER_THAN",
          "LESS_THAN_EQUAL",
          "GREATER_THAN_EQUAL",
          "LEFT_SHIFT",
          "RIGHT_SHIFT",
          "UNSIGNED_RIGHT_SHIFT",
          "CONDITIONAL_EXPRESSION",
          "INSTANCE_OF",
          "UNARY_MINUS",
          "UNARY_PLUS",
          "LOGICAL_COMPLEMENT",
          "BITWISE_COMPLEMENT",
          "POSTFIX_INCREMENT",
          "POSTFIX_DECREMENT",
          "PREFIX_INCREMENT",
          "PREFIX_DECREMENT",
          // Kotlin（包装节点自身；真正的运算符 token 决定显示名）
          "BINARY_EXPRESSION",
          "PREFIX_EXPRESSION",
          "POSTFIX_EXPRESSION");

  /**
   * 运算符 token / kind → 图上显示的符号原文（`&&`、`+`、`!=`）。
   *
   * <p>Kotlin 传 {@code OPERATION_REFERENCE} 里的 token（{@code ANDAND}），javac 传节点自身
   * 的 kind（{@code CONDITIONAL_AND}）——两者都命中此表。未收录的 token（如 Kotlin 自定义
   * 中缀函数，实测其 token 为 {@code IDENTIFIER}）返回 {@code null}，调用方据此**跳过建节点**：
   * 宁可少一个节点，也不要给出一个没有运算符原文的错误名字。
   */
  public static String operatorSymbol(String tokenOrKind) {
    if (tokenOrKind == null) return null;
    return OPERATOR_SYMBOLS.get(tokenOrKind);
  }

  private static final Map<String, String> OPERATOR_SYMBOLS =
      Map.ofEntries(
          // Kotlin OPERATION_REFERENCE token
          Map.entry("ANDAND", "&&"),
          Map.entry("OROR", "||"),
          Map.entry("EQEQ", "=="),
          Map.entry("EXCLEQ", "!="),
          Map.entry("EXCL", "!"),
          Map.entry("GT", ">"),
          Map.entry("LT", "<"),
          Map.entry("GTEQ", ">="),
          Map.entry("LTEQ", "<="),
          Map.entry("PLUS", "+"),
          Map.entry("MINUS", "-"),
          Map.entry("MUL", "*"),
          Map.entry("DIV", "/"),
          Map.entry("PERC", "%"),
          Map.entry("PLUSPLUS", "++"),
          Map.entry("MINUSMINUS", "--"),
          Map.entry("AND", "&"),
          Map.entry("OR", "|"),
          Map.entry("XOR", "^"),
          Map.entry("SHL", "<<"),
          Map.entry("SHR", ">>"),
          // javac kind
          Map.entry("CONDITIONAL_AND", "&&"),
          Map.entry("CONDITIONAL_OR", "||"),
          Map.entry("EQUAL_TO", "=="),
          Map.entry("NOT_EQUAL_TO", "!="),
          Map.entry("GREATER_THAN", ">"),
          Map.entry("LESS_THAN", "<"),
          Map.entry("GREATER_THAN_EQUAL", ">="),
          Map.entry("LESS_THAN_EQUAL", "<="),
          Map.entry("MULTIPLY", "*"),
          Map.entry("DIVIDE", "/"),
          Map.entry("REMAINDER", "%"),
          Map.entry("UNARY_MINUS", "-"),
          Map.entry("UNARY_PLUS", "+"),
          Map.entry("LOGICAL_COMPLEMENT", "!"),
          Map.entry("BITWISE_COMPLEMENT", "~"),
          Map.entry("LEFT_SHIFT", "<<"),
          Map.entry("RIGHT_SHIFT", ">>"),
          Map.entry("UNSIGNED_RIGHT_SHIFT", ">>>"),
          Map.entry("CONDITIONAL_EXPRESSION", "?:"),
          Map.entry("INSTANCE_OF", "instanceof"),
          Map.entry("POSTFIX_INCREMENT", "++"),
          Map.entry("POSTFIX_DECREMENT", "--"),
          Map.entry("PREFIX_INCREMENT", "++"),
          Map.entry("PREFIX_DECREMENT", "--"));
}
