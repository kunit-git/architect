package dev.architect.profile.kerml.syntax;

import dev.architect.profile.kerml.syntax.Ast.*;
import java.util.*;

/**
 * Writes an {@link Ast} as canonical KerML or SysML text: four-space indentation, one member per
 * line, single spaces between tokens, names quoted only when they must be, operators parenthesized
 * only where precedence requires it, and comment bodies in the form {@link Lexer#commentLines}
 * reads back. Printing is deterministic, and parsing the printed text gives an equal tree, so
 * printing a parsed text twice gives the same text (SV2-13).
 */
public final class Printer {
  static final String INDENT = "    ";

  private final Dialect dialect;
  private final StringBuilder out = new StringBuilder();
  private int depth;

  private Printer(Dialect dialect) {
    this.dialect = dialect;
  }

  /** The text of a file: its members, each followed by a line break. */
  public static String print(Body root, Dialect dialect) {
    var p = new Printer(dialect);
    for (var m : root.members()) {
      p.member(m);
      p.out.append('\n');
    }
    if (root.result() != null) p.out.append(p.expr(root.result())).append('\n');
    return p.out.toString();
  }

  /** One expression. */
  /** {@code name} as {@code dialect} writes it: bare when it can be, quoted otherwise. */
  public static String name(String name, Dialect dialect) {
    return new Printer(dialect).name(name);
  }

  public static String print(Expr e, Dialect dialect) {
    return new Printer(dialect).expr(e);
  }

  // ---- members --------------------------------------------------------------------------------

  private void indent() {
    out.append(INDENT.repeat(depth));
  }

  private void member(Element e) {
    indent();
    element(e);
    if (e.text() == null && e.body() == null && !Parser.endsWithBrace(e)) out.append(';');
  }

  /** An element without its terminating {@code ;}. */
  private void element(Element e) {
    element(e, false);
  }

  /**
   * An element without its {@code ;}; with {@code omitKind} without its kind, which the clause
   * keyword before it already says ({@code action a accept s}).
   */
  private void element(Element e, boolean omitKind) {
    if (e.kind().equals("comment")
        && e.modifiers().isEmpty()
        && e.id() == null
        && e.clauses().isEmpty()) {
      comment(e.text());
      return;
    }
    var head = new ArrayList<String>();
    for (var m : e.modifiers()) {
      if (m.keyword() == null) head.add("#" + expr(m.metadata()));
      else if (m.cross() == null) head.add(m.keyword());
      else {
        var p = new Printer(dialect);
        p.element(m.cross());
        head.add("end " + p.out);
      }
    }
    var spec = dialect.spec(e.kind());
    var clauses = e.clauses();
    if (spec.head() == Dialect.Head.TYPED) {
      var type = clauses.isEmpty() ? null : clauses.getFirst();
      var typed = type == null ? "" : arg(type.args().getFirst());
      var named = e.id() == null ? typed : identification(e.id()) + " : " + typed;
      head.add(e.kind().equals("@") ? "@" + named : e.kind() + " " + named);
      clauses = clauses.subList(type == null ? 0 : 1, clauses.size());
    } else {
      if (!e.kind().isEmpty() && !omitKind) head.add(e.kind());
      if (e.id() != null) head.add(identification(e.id()));
    }
    out.append(String.join(" ", head));
    boolean space = !head.isEmpty();
    for (var c : clauses) {
      if (space) out.append(' ');
      clause(c);
      space = true;
    }
    if (e.text() != null) {
      if (space) out.append(' ');
      comment(e.text());
    }
    if (e.body() != null) {
      if (space) out.append(' ');
      body(e.body());
    }
  }

  private void clause(Clause c) {
    var k = c.keyword();
    if (k.equals("{")) {
      body((Body) c.args().getFirst());
      return;
    }
    if (!k.isEmpty()) {
      out.append(k);
      if (c.args().isEmpty()) return;
      if (!k.equals("[")) out.append(' ');
    }
    if (k.equals("[")) {
      out.append(expr((Expr) c.args().getFirst())).append(']');
      return;
    }
    if (c.grouped()) out.append('(');
    for (int i = 0; i < c.args().size(); i++) {
      if (i > 0) out.append(", ");
      var a = c.args().get(i);
      if (a instanceof Element e && !k.isEmpty() && e.kind().equals(k)) element(e, true);
      else argInline(a);
    }
    if (c.grouped()) out.append(')');
  }

  private void argInline(Arg a) {
    switch (a) {
      case Body b -> body(b);
      case Element e -> {
        if (isBareType(e)) out.append(arg(e.clauses().getFirst().args().getFirst()));
        else element(e);
      }
      default -> out.append(arg(a));
    }
  }

  /** A payload or loop variable that is only a type: {@code accept Signal}. */
  private static boolean isBareType(Element e) {
    return e.kind().isEmpty()
        && e.id() == null
        && e.modifiers().isEmpty()
        && e.body() == null
        && e.clauses().size() == 1
        && e.clauses().getFirst().keyword().equals(":")
        && e.clauses().getFirst().args().size() == 1;
  }

  private String arg(Arg a) {
    return switch (a) {
      case Expr e -> expr(e);
      case End end -> {
        var s = new StringBuilder();
        if (end.multiplicity() != null) s.append('[').append(expr(end.multiplicity())).append("] ");
        if (end.name() != null) s.append(name(end.name())).append(" ::> ");
        yield s.append(expr(end.target())).toString();
      }
      case Element e -> {
        var p = new Printer(dialect);
        p.depth = depth;
        p.argInline(e);
        yield p.out.toString();
      }
      case Body b -> {
        var p = new Printer(dialect);
        p.depth = depth;
        p.body(b);
        yield p.out.toString();
      }
    };
  }

  private void body(Body b) {
    if (b.members().isEmpty() && b.result() == null) {
      out.append("{ }");
      return;
    }
    out.append("{\n");
    depth++;
    for (var m : b.members()) {
      member(m);
      out.append('\n');
    }
    if (b.result() != null) {
      indent();
      out.append(expr(b.result())).append('\n');
    }
    depth--;
    indent();
    out.append('}');
  }

  private void comment(List<String> lines) {
    if (lines.size() == 1
        && !lines.getFirst().isEmpty()
        && lines.getFirst().equals(lines.getFirst().strip())) {
      out.append("/* ").append(lines.getFirst()).append(" */");
      return;
    }
    out.append("/*\n");
    for (var l : lines) {
      indent();
      out.append(l.isEmpty() ? " *" : " * " + l).append('\n');
    }
    indent();
    out.append(" */");
  }

  private String identification(Identification id) {
    var s = new StringBuilder();
    if (id.shortName() != null) s.append('<').append(name(id.shortName())).append('>');
    if (id.name() != null) {
      if (!s.isEmpty()) s.append(' ');
      s.append(name(id.name()));
    }
    return s.toString();
  }

  // ---- names ----------------------------------------------------------------------------------

  /** A name as written: bare when it is a basic name and not a keyword, quoted otherwise. */
  public String name(String name) {
    if (isBasic(name) && !dialect.isKeyword(name)) return name;
    var s = new StringBuilder("'");
    escape(name, '\'', s);
    return s.append('\'').toString();
  }

  static boolean isBasic(String name) {
    if (name.isEmpty() || !Lexer.isNameStart(name.charAt(0))) return false;
    for (int i = 1; i < name.length(); i++) if (!Lexer.isNamePart(name.charAt(i))) return false;
    return true;
  }

  private static void escape(String value, char quote, StringBuilder s) {
    for (int i = 0; i < value.length(); i++) {
      char c = value.charAt(i);
      switch (c) {
        case '\\' -> s.append("\\\\");
        case '\n' -> s.append("\\n");
        case '\t' -> s.append("\\t");
        case '\r' -> s.append("\\r");
        case '\b' -> s.append("\\b");
        case '\f' -> s.append("\\f");
        default -> {
          if (c == quote) s.append('\\');
          s.append(c);
        }
      }
    }
  }

  private String qualified(Name n) {
    var parts = new ArrayList<String>();
    for (var seg : n.segments()) parts.add(name(seg));
    return String.join("::", parts);
  }

  // ---- expressions ----------------------------------------------------------------------------

  static final int PRIMARY = 15;

  /** The binding strength of an expression's outermost operator (KerML §8.2.5.8.1). */
  static int precedence(Expr e) {
    if (!(e instanceof Op op)) return PRIMARY;
    int n = op.operands().size();
    return switch (op.op()) {
      case "if" -> 0;
      case "??" -> 1;
      case "implies" -> 2;
      case "or", "|" -> 3;
      case "xor" -> 4;
      case "and", "&" -> 5;
      case "==", "!=", "===", "!==" -> 6;
      // Without a left operand ('@Safety') a classification is read as a primary.
      case "istype", "hastype", "@", "@@", "as", "meta" -> n == 2 ? 7 : PRIMARY;
      case "<", ">", "<=", ">=" -> 8;
      case ".." -> 9;
      case "+", "-" -> n == 2 ? 10 : 13;
      case "*", "/", "%" -> 11;
      case "**", "^" -> 12;
      case "~", "not" -> 13;
      case "all" -> 14;
      default -> PRIMARY;
    };
  }

  private String expr(Expr e) {
    return switch (e) {
      case Name n -> qualified(n);
      case Lit l ->
          switch (l.kind()) {
            case INTEGER, REAL -> l.text();
            case STRING -> {
              var s = new StringBuilder("\"");
              escape(l.text(), '"', s);
              yield s.append('"').toString();
            }
            case TRUE -> "true";
            case FALSE -> "false";
            case NULL -> "null";
            case INFINITY -> "*";
          };
      case Block b -> block(b.body());
      case Import i -> {
        var s = new StringBuilder(qualified(i.name()));
        if (i.members()) s.append("::*");
        if (i.recursive()) s.append("::**");
        for (var f : i.filters()) s.append('[').append(expr(f)).append(']');
        yield s.toString();
      }
      case Call c -> call(c);
      case Op op -> op(op);
    };
  }

  private String call(Call c) {
    var s = new StringBuilder();
    if (c.source() != null) s.append(operand(c.source(), PRIMARY)).append("->");
    s.append(c.source() == null ? operand(c.target(), PRIMARY) : expr(c.target()));
    switch (c.style()) {
      case PARENS -> s.append('(').append(args(c.args())).append(')');
      case BLOCK -> s.append(' ').append(expr(c.args().getFirst()));
      case REFERENCE -> s.append(' ').append(expr(c.args().getFirst()));
    }
    return s.toString();
  }

  private String args(List<Expr> args) {
    var parts = new ArrayList<String>();
    for (var a : args)
      if (a instanceof Op op
          && op.op().equals("=")
          && op.operands().size() == 2
          && op.operands().getFirst() instanceof Name)
        parts.add(expr(op.operands().get(0)) + " = " + expr(op.operands().get(1)));
      else parts.add(expr(a));
    return String.join(", ", parts);
  }

  /** {@code e}, parenthesized when it binds less tightly than {@code min}. */
  private String operand(Expr e, int min) {
    var s = expr(e);
    return precedence(e) < min ? "(" + s + ")" : s;
  }

  private String op(Op op) {
    var o = op.operands();
    int p = precedence(op);
    return switch (op.op()) {
      case "if" ->
          "if " + operand(o.get(0), 1) + " ? " + expr(o.get(1)) + " else " + expr(o.get(2));
      case "." -> operand(o.get(0), PRIMARY) + "." + expr(o.get(1));
      case ".?" -> operand(o.get(0), PRIMARY) + ".?" + expr(o.get(1));
      case "metadata" -> operand(o.get(0), PRIMARY) + ".metadata";
      case "#" -> operand(o.get(0), PRIMARY) + "#(" + args(o.subList(1, o.size())) + ")";
      case "[" -> operand(o.get(0), PRIMARY) + " [" + expr(o.get(1)) + "]";
      case "(" -> "(" + args(o) + ")";
      case "new" -> "new " + expr(o.getFirst());
      case "all" -> "all " + expr(o.getFirst());
      case "~" -> "~" + operand(o.getFirst(), 14);
      case "not" -> "not " + operand(o.getFirst(), 14);
      case "=" -> expr(o.get(0)) + " = " + expr(o.get(1));
      default -> {
        if (o.size() == 1) {
          var sym = op.op();
          boolean word = Character.isLetter(sym.charAt(0));
          yield sym + (word ? " " : "") + operand(o.getFirst(), 14);
        }
        boolean right = op.op().equals("**") || op.op().equals("^");
        boolean nonAssoc = p == 7 || p == 9;
        var left = operand(o.get(0), right || nonAssoc ? p + 1 : p);
        var r = p == 7 ? expr(o.get(1)) : operand(o.get(1), right ? p : p + 1);
        yield op.op().equals("..") ? left + ".." + r : left + " " + op.op() + " " + r;
      }
    };
  }

  private String block(Body b) {
    boolean simple =
        b.members().stream()
            .allMatch(m -> m.body() == null && m.text() == null && !Parser.endsWithBrace(m));
    if (simple) {
      var parts = new ArrayList<String>();
      for (var m : b.members()) {
        var p = new Printer(dialect);
        p.element(m);
        parts.add(p.out + ";");
      }
      if (b.result() != null) parts.add(expr(b.result()));
      return parts.isEmpty() ? "{ }" : "{ " + String.join(" ", parts) + " }";
    }
    var p = new Printer(dialect);
    p.depth = depth;
    p.body(b);
    return p.out.toString();
  }
}
