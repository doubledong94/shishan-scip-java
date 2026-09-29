package org.scip_code.scip_java.shared;

/**
 * Utilities to construct SCIP symbols.
 *
 * <p>Most parts of this file have been adapted from the companion Scala implementation:
 *
 * <p>https://github.com/scalameta/scalameta/blob/cf796cf2436b40494baf2bdc266623dc65264ad5/semanticdb/semanticdb/src/main/scala/scala/meta/internal/semanticdb/Scala.scala
 */
public final class ScipSymbols {

  public static String NONE = "";
  public static String ROOT_PACKAGE = "_root_/";

  /** Creates a new global SCIP symbol. */
  public static String global(String owner, Descriptor desc) {
    if (desc == Descriptor.NONE) return ScipSymbols.NONE;
    else if (!ROOT_PACKAGE.equals(owner)) return owner + desc.encode();
    else return desc.encode();
  }

  /**
   * Creates a new local SCIP symbol. The space matches the SCIP wire format and lets {@link
   * #isLocal} disambiguate from a bare descriptor that happens to start with {@code local}.
   */
  public static String local(int suffix) {
    return "local " + suffix;
  }

  public static boolean isLocal(String symbol) {
    return symbol.startsWith("local ");
  }

  /**
   * 局部符号（{@code local N}）在"按符号收集 SymbolInformation"的表里用的**复合键** = 文件相对路径 + NUL + 符号。
   *
   * <p>为什么必须是复合键：{@code local N} 是**每个文件各自编号**、跨文件会重号。若全局按符号字符串收集，
   * 不同文件里"同号不同变量"的 {@code SymbolInformation} 会被折叠成最后一个，其 displayName 会污染
   * 所有文件里该号的节点（本该是 {@code request} 却标成 {@code address}）。
   *
   * <p>为什么收敛成一个方法：写入方（{@code ScipAggregator}）与查询方（{@code GraphExtractor.infoOf}）
   * 必须用**逐字节相同**的键。分隔符用 NUL——它在源码里是个**不可见字符**，曾以字面量形式出现，
   * 一次普通改写把它打成空格就静默破坏了查表（局部类/方法的展示名全退化成裸数字）。用 {@code "\u0000"}
   * 转义 + 单一出处，避免再踩。
   */
  public static String localKey(String file, String symbol) {
    return file + "\u0000" + symbol;
  }

  /**
   * 该键是否由 {@link #localKey} 造出的**复合键**（含 NUL 分隔符）。
   *
   * <p>用途：`collectedSymbols` 这张表里，全局符号以符号本身为键、局部符号以复合键为键，两类混在一张表里。
   * 遍历它去拼节点 id 的地方（如 {@code GraphExtractor.emitRelationships} 的 EXTENDS/OVERRIDES 循环）
   * 必须先剔除复合键 —— 否则会把 `文件+\0+符号` 当成符号去拼出畸形 id，`MATCH` 必然落空、
   * 那条边被**静默丢弃**（实测这样丢了 1042 条 OVERRIDES/EXTENDS）。
   */
  public static boolean isLocalKey(String key) {
    return key != null && key.indexOf('\u0000') >= 0;
  }

  /** 复合键里的**文件相对路径**（非复合键返回空串）。 */
  public static String localKeyFile(String key) {
    int i = key == null ? -1 : key.indexOf('\u0000');
    return i < 0 ? "" : key.substring(0, i);
  }

  /** 复合键里的**符号**本身（非复合键原样返回）。 */
  public static String localKeySymbol(String key) {
    int i = key == null ? -1 : key.indexOf('\u0000');
    return i < 0 ? key : key.substring(i + 1);
  }

  public static boolean isGlobal(String symbol) {
    return !isLocal(symbol);
  }

  public static boolean isMethodOrField(String symbol) {
    return symbol.endsWith("#");
  }

  /**
   * A SCIP symbol is composed from a list of "descriptors".
   *
   * <p>For example, the symbol "com/example/Class#method()." is composed of
   *
   * <ul>
   *   <li>package descriptors "com/" and "example/"
   *   <li>type descriptor "Class/"
   *   <li>method descriptor "method()."
   * </ul>
   */
  public record Descriptor(Kind kind, String name, String disambiguator) {

    public static Descriptor NONE = new Descriptor(Kind.None, "", "");

    public enum Kind {
      None,
      Local,
      Term,
      Method,
      Type,
      Package,
      Parameter,
      TypeParameter;
    }

    public Descriptor(Kind kind, String name) {
      this(kind, name, "");
    }

    public Descriptor withName(String newName) {
      return new Descriptor(kind, newName, disambiguator);
    }

    public Descriptor withKind(Kind newKind) {
      return new Descriptor(newKind, name, disambiguator);
    }

    public static Descriptor local(String name) {
      return new Descriptor(Kind.Local, name);
    }

    public String encode() {
      return switch (kind) {
        case None -> "";
        case Term -> encodeName(name) + ".";
        case Method -> encodeName(name) + disambiguator + ".";
        case Type -> encodeName(name) + "#";
        case Package -> encodeName(name) + "/";
        case Parameter -> "(" + encodeName(name) + ")";
        case TypeParameter -> "[" + encodeName(name) + "]";
        default -> throw new IllegalArgumentException(String.format("%s", kind));
      };
    }

    /** Wraps non-alphanumeric identifiers in backticks, according to the SCIP spec. */
    private static String encodeName(String name) {
      if (name == null || name.isEmpty()) return "``";
      boolean isStartOk = Character.isJavaIdentifierStart(name.charAt(0));
      boolean isPartsOk = true;
      for (int i = 1; isPartsOk && i < name.length(); i++) {
        isPartsOk = Character.isJavaIdentifierPart(name.charAt(i));
      }
      if (isStartOk && isPartsOk) return name;
      else return "`" + name + "`";
    }
  }
}
