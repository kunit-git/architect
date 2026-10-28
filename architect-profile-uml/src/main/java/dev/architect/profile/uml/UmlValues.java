package dev.architect.profile.uml;

import static dev.architect.profile.uml.Uml.*;

import dev.architect.model.generic.Item;
import dev.architect.model.generic.Value.*;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.*;
import java.util.regex.Pattern;

/**
 * UML value specifications (clause 8) on generic items: their notation text and the {@code
 * ValueSpecification} queries. A query answers for the kinds UML defines it on (a literal of the
 * matching type, a string expression's concatenation) and is empty otherwise, as UML's default
 * {@code null}. {@code unlimitedValue} is -1 for {@code *}.
 */
final class UmlValues {
  private static final Pattern UNLIMITED_NATURAL = Pattern.compile("\\*|0|[1-9][0-9]*");

  private static final Set<String> PRIMITIVES =
      Set.of("Boolean", "Integer", "Real", "String", "UnlimitedNatural");
  private static final Pattern INTEGER = Pattern.compile("-?(0|[1-9][0-9]*)");
  private static final Pattern REAL = Pattern.compile("-?(0|[1-9][0-9]*)\\.[0-9]+");

  private UmlValues() {}

  /** A value specification to create: its UML kind and stored values. */
  record Spec(String kind, SortedMap<String, dev.architect.model.generic.Value> values) {}

  /**
   * The value specification for {@code text} as a user types it, for a value of the primitive type
   * named {@code type} (any type when null or not a UML primitive type): a literal when the text is
   * one ({@code true}, {@code 12}, {@code 1.50}, {@code "text"}, {@code null}, {@code *} for an
   * unlimited natural, any text for a {@code String}), else an opaque expression with {@code text}
   * as its body.
   */
  static Spec parse(String text, String type) {
    if (type != null && !PRIMITIVES.contains(type)) type = null;
    var values = new TreeMap<String, dev.architect.model.generic.Value>();
    boolean quoted = text.length() >= 2 && text.startsWith("\"") && text.endsWith("\"");
    if ("String".equals(type) || quoted) {
      values.put("value", new Text(quoted ? text.substring(1, text.length() - 1) : text));
      return new Spec("LiteralString", values);
    }
    boolean any = type == null;
    if ((any || type.equals("Boolean")) && (text.equals("true") || text.equals("false"))) {
      values.put("value", new Bool(text.equals("true")));
      return new Spec("LiteralBoolean", values);
    }
    if ("UnlimitedNatural".equals(type) && unlimitedNaturalProblem(text) == null) {
      values.put("value", new Text(text));
      return new Spec("LiteralUnlimitedNatural", values);
    }
    if ((any || type.equals("Integer")) && INTEGER.matcher(text).matches()) {
      values.put("value", new Int(new BigInteger(text)));
      return new Spec("LiteralInteger", values);
    }
    if ((any || type.equals("Real"))
        && (REAL.matcher(text).matches() || INTEGER.matcher(text).matches())) {
      values.put("value", new Decimal(new BigDecimal(text)));
      return new Spec("LiteralReal", values);
    }
    if (any && text.equals("null")) return new Spec("LiteralNull", values);
    values.put("body", new Many(List.of(new Text(text))));
    return new Spec("OpaqueExpression", values);
  }

  static Optional<Boolean> booleanValue(Item v) {
    return kind(v).equals("LiteralBoolean") ? Optional.of(bool(v, "value")) : Optional.empty();
  }

  static Optional<BigInteger> integerValue(Item v) {
    return kind(v).equals("LiteralInteger") && v.values().get("value") instanceof Int i
        ? Optional.of(i.value())
        : Optional.empty();
  }

  static Optional<BigDecimal> realValue(Item v) {
    return kind(v).equals("LiteralReal") && v.values().get("value") instanceof Decimal d
        ? Optional.of(d.value())
        : Optional.empty();
  }

  static Optional<BigInteger> unlimitedValue(Item v) {
    if (!kind(v).equals("LiteralUnlimitedNatural")) return Optional.empty();
    var text = text(v, "value");
    if (unlimitedNaturalProblem(text) != null) return Optional.empty();
    return Optional.of(text.equals("*") ? BigInteger.ONE.negate() : new BigInteger(text));
  }

  static Optional<String> stringValue(Uml uml, Item v) {
    return switch (kind(v)) {
      case "LiteralString" -> Optional.of(text(v, "value"));
      case "StringExpression" -> {
        var out = new StringBuilder();
        var parts = uml.parts(v, "subExpressions");
        if (parts.isEmpty()) parts = uml.parts(v, "operands");
        for (var part : parts) out.append(stringValue(uml, part).orElse(""));
        yield Optional.of(out.toString());
      }
      default -> Optional.empty();
    };
  }

  static boolean isNull(Item v) {
    return kind(v).equals("LiteralNull");
  }

  /** Literals are computable; other value specifications are not evaluated. */
  static boolean isComputable(Uml uml, Item v) {
    return uml.is(v, "LiteralSpecification");
  }

  /**
   * {@code OpaqueExpression::isIntegral()}, and {@code isPositive()} and {@code isNonNegative()},
   * which UML defines only for integral expressions: false, as UML's bodies; an opaque expression
   * is not evaluated.
   */
  static boolean isIntegral(Item v) {
    return false;
  }

  static boolean isPositive(Item v) {
    return isIntegral(v);
  }

  static boolean isNonNegative(Item v) {
    return isIntegral(v);
  }

  /** Why {@code value} is not an unlimited natural ({@code 0}, {@code 12}, {@code *}), or null. */
  static String unlimitedNaturalProblem(String value) {
    return UNLIMITED_NATURAL.matcher(value).matches()
        ? null
        : "an unlimited natural is a non-negative integer or *";
  }

  /**
   * The UML notation of a value specification: a literal's value (strings in double quotes), an
   * opaque expression's first body, an instance value's instance name, {@code symbol(operands)},
   * {@code min..max}, a duration's or time expression's expression or observations.
   */
  static String notation(Uml uml, Item v) {
    if (v == null) return "";
    return switch (kind(v)) {
      case "LiteralBoolean" -> Boolean.toString(bool(v, "value"));
      case "LiteralInteger" -> integerValue(v).map(BigInteger::toString).orElse("");
      case "LiteralReal" -> realValue(v).map(BigDecimal::toPlainString).orElse("");
      case "LiteralString" -> '"' + text(v, "value") + '"';
      case "LiteralUnlimitedNatural" -> text(v, "value");
      case "LiteralNull" -> "null";
      case "OpaqueExpression" -> {
        if (v.values().get("body") instanceof Many m
            && !m.values().isEmpty()
            && m.values().getFirst() instanceof Text t) yield t.value();
        var behavior = uml.follow(v, "behavior");
        yield behavior == null ? "" : text(behavior, "name");
      }
      case "StringExpression" -> stringValue(uml, v).orElse("");
      case "Expression" -> {
        var operands = uml.parts(v, "operands").stream().map(o -> notation(uml, o)).toList();
        var symbol = text(v, "symbol");
        if (symbol.isEmpty()) yield String.join(" ", operands);
        yield operands.isEmpty() ? symbol : symbol + "(" + String.join(", ", operands) + ")";
      }
      case "InstanceValue" -> {
        var instance = uml.follow(v, "instance");
        yield instance == null ? "" : text(instance, "name");
      }
      case "Interval", "DurationInterval", "TimeInterval" ->
          notation(uml, uml.follow(v, "min")) + ".." + notation(uml, uml.follow(v, "max"));
      case "Duration", "TimeExpression" -> {
        var expr = uml.part(v, "expr");
        if (expr != null) yield notation(uml, expr);
        var names = new ArrayList<String>();
        if (v.values().get("observation") instanceof Many m)
          for (var o : m.values()) if (o instanceof Ref r) names.add(uml.name(r.target()));
        yield String.join(", ", names);
      }
      default -> text(v, "name");
    };
  }

  /**
   * A constraint as UML shows it, {@code {name: specification}}, or the text of a guard that is a
   * value specification.
   */
  static String constraintText(Uml uml, Item c) {
    if (c == null) return "";
    if (!uml.is(c, "Constraint")) return notation(uml, c);
    return notation(uml, uml.part(c, "specification"));
  }

  static String constraintLabel(Uml uml, Item c) {
    var name = text(c, "name");
    var spec = constraintText(uml, c);
    return "{" + (name.isEmpty() ? "" : name + ": ") + spec + "}";
  }
}
