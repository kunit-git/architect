package dev.architect.interchange.sysml;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * The expressions XMI carries as elements: literals ({@code 42}, {@code 1.5}, {@code true}, {@code
 * "text"}, {@code *}, {@code null}). Architect keeps expressions as text; other expressions are
 * written in Architect's XMI extension only.
 */
final class Literals {
  private Literals() {}

  /** A literal expression: its metaclass and, unless it has none, its {@code value}. */
  record Literal(String metaclass, String value) {
    /** The literal in the textual notation. */
    String text() {
      return switch (metaclass) {
        case "NullExpression" -> "null";
        case "LiteralInfinity" -> "*";
        case "LiteralString" -> quote(value);
        default -> value;
      };
    }
  }

  private static final Pattern INTEGER = Pattern.compile("0|[1-9][0-9]*");
  private static final Pattern RATIONAL =
      Pattern.compile("([0-9]*\\.[0-9]+|[0-9]+\\.?)([eE][+-]?[0-9]+)?");

  /** {@code text} as a literal, if it is exactly one. */
  static Optional<Literal> parse(String text) {
    var t = text.strip();
    if (t.equals("null") || t.equals("()")) return Optional.of(new Literal("NullExpression", null));
    if (t.equals("*")) return Optional.of(new Literal("LiteralInfinity", null));
    if (t.equals("true") || t.equals("false")) return Optional.of(new Literal("LiteralBoolean", t));
    if (INTEGER.matcher(t).matches()) return Optional.of(new Literal("LiteralInteger", t));
    if (RATIONAL.matcher(t).matches() && (t.contains(".") || t.contains("e") || t.contains("E")))
      // Written back as the same text only if the value prints the same way.
      return t.equals(new BigDecimal(t).toString())
          ? Optional.of(new Literal("LiteralRational", t))
          : Optional.empty();
    if (t.length() >= 2 && t.startsWith("\"") && t.endsWith("\"")) {
      var s = unquote(t.substring(1, t.length() - 1));
      if (s != null && quote(s).equals(t)) return Optional.of(new Literal("LiteralString", s));
    }
    return Optional.empty();
  }

  /** A literal read from XMI, if its value is well-formed. */
  static Optional<Literal> of(String metaclass, String value) {
    try {
      return switch (metaclass) {
        case "NullExpression", "LiteralInfinity" -> Optional.of(new Literal(metaclass, null));
        case "LiteralBoolean" ->
            value != null && (value.equals("true") || value.equals("false"))
                ? Optional.of(new Literal(metaclass, value))
                : Optional.empty();
        case "LiteralInteger" ->
            Optional.of(new Literal(metaclass, new BigInteger(value).toString()));
        case "LiteralRational" ->
            Optional.of(new Literal(metaclass, new BigDecimal(value).toString()));
        case "LiteralString" ->
            value == null ? Optional.empty() : Optional.of(new Literal(metaclass, value));
        default -> Optional.empty();
      };
    } catch (NumberFormatException | NullPointerException e) {
      return Optional.empty();
    }
  }

  static String quote(String s) {
    var out = new StringBuilder("\"");
    for (int i = 0; i < s.length(); i++) {
      char c = s.charAt(i);
      switch (c) {
        case '"' -> out.append("\\\"");
        case '\\' -> out.append("\\\\");
        case '\n' -> out.append("\\n");
        case '\t' -> out.append("\\t");
        default -> out.append(c);
      }
    }
    return out.append('"').toString();
  }

  private static String unquote(String s) {
    var out = new StringBuilder();
    for (int i = 0; i < s.length(); i++) {
      char c = s.charAt(i);
      if (c == '"') return null;
      if (c != '\\') {
        out.append(c);
        continue;
      }
      if (++i >= s.length()) return null;
      switch (s.charAt(i)) {
        case '"' -> out.append('"');
        case '\\' -> out.append('\\');
        case 'n' -> out.append('\n');
        case 't' -> out.append('\t');
        default -> {
          return null;
        }
      }
    }
    return out.toString();
  }

  /** A multiplicity's bounds ({@code 1..*}, {@code 0..1}, {@code 3}): lower (or null), upper. */
  record Bounds(Literal lower, Literal upper) {
    String text() {
      return lower == null ? upper.text() : lower.text() + ".." + upper.text();
    }
  }

  static Optional<Bounds> bounds(String text) {
    var t = text.strip();
    if (t.startsWith("[") && t.endsWith("]")) return Optional.empty();
    int dots = t.indexOf("..");
    var parts =
        dots < 0 ? new String[] {t} : new String[] {t.substring(0, dots), t.substring(dots + 2)};
    if (parts.length == 2 && parts[1].contains("..")) return Optional.empty();
    Literal lower = null, upper;
    if (parts.length == 2) {
      lower = bound(parts[0]);
      if (lower == null) return Optional.empty();
    }
    upper = bound(parts[parts.length - 1]);
    if (upper == null) return Optional.empty();
    var b = new Bounds(lower, upper);
    // Only where the text is exactly how the bounds print, so reading them back is exact.
    return b.text().equals(t) ? Optional.of(b) : Optional.empty();
  }

  private static Literal bound(String s) {
    var l = parse(s).orElse(null);
    return l != null
            && (l.metaclass().equals("LiteralInteger") || l.metaclass().equals("LiteralInfinity"))
        ? l
        : null;
  }
}
