package dev.architect.profile.kerml.semantics;

import dev.architect.profile.kerml.syntax.Ast.*;
import java.util.*;

/**
 * The ScalarValues type of an expression (KerML 1.0 §8.3.4.8 and the Function library's
 * BaseFunctions, DataFunctions and their ScalarValues specializations), where it follows from the
 * expression's form and the types of the features it names: literals, feature references and
 * chains, unary and binary operators and conditionals. Anything else (invocations, sequences,
 * quantities with units, collections) has no inferred type, and checks then say nothing.
 *
 * <p>The result is the name of a ScalarValues type: {@code Boolean}, {@code String}, or a numeric
 * one from {@code Positive} up to {@code Complex}. Numeric results of operators are kept at the
 * level of the Function library's overloads that apply: {@code +} and {@code *} of naturals are
 * natural, {@code -} of integers integer, {@code /} of integers rational.
 */
public final class Typing {
  private Typing() {}

  /** The ScalarValues types, most specific first. */
  public static final List<String> PRIMITIVES =
      List.of(
          "Positive",
          "Natural",
          "Integer",
          "Rational",
          "Real",
          "Complex",
          "Number",
          "NumericalValue",
          "Boolean",
          "String",
          "ScalarValue");

  /** The numeric types in order of generality. */
  static final List<String> NUMERIC =
      List.of("Positive", "Natural", "Integer", "Rational", "Real", "Complex");

  static final Set<String> BOOLEAN_OPS =
      Set.of(
          "==", "!=", "===", "!==", "<", ">", "<=", ">=", "and", "&", "or", "|", "xor", "implies",
          "not", "istype", "hastype", "@", "@@");

  /** True if a value of ScalarValues type {@code value} conforms to {@code expected}. */
  public static boolean conforms(String value, String expected) {
    if (value.equals(expected)) return true;
    if (expected.equals("ScalarValue")) return true;
    int v = NUMERIC.indexOf(value), e = NUMERIC.indexOf(expected);
    if (v >= 0 && (expected.equals("Number") || expected.equals("NumericalValue"))) return true;
    return v >= 0 && e >= 0 && v <= e;
  }

  /**
   * The ScalarValues type of {@code e} written in {@code context}, or null when it cannot be told.
   */
  public static String of(Kerml kerml, Expr e, UUID context) {
    return switch (e) {
      case Lit l -> literal(l, false);
      case Name n -> feature(kerml, Expressions.resolve(kerml, reference(n), context));
      case Op o -> op(kerml, o, context);
      default -> null;
    };
  }

  private static Expressions.Reference reference(Name n) {
    return new Expressions.Reference(List.of(n));
  }

  /** The type of a literal; {@code negated} for one under a unary minus. */
  public static String literal(Lit l, boolean negated) {
    return switch (l.kind()) {
      case TRUE, FALSE -> negated ? null : "Boolean";
      case STRING -> negated ? null : "String";
      case REAL -> "Real";
      case INTEGER -> {
        long v;
        try {
          v = Long.parseLong(l.text());
        } catch (NumberFormatException x) {
          yield "Integer";
        }
        yield negated && v > 0 ? "Integer" : v > 0 ? "Positive" : "Natural";
      }
      default -> null;
    };
  }

  /** The type of what a resolved reference names: its most specific ScalarValues type. */
  private static String feature(Kerml kerml, Expressions.Resolved r) {
    if (!r.ok() || r.targets().isEmpty()) return null;
    var target = r.targets().getLast();
    var item = kerml.item(target).orElse(null);
    if (item == null || !kerml.isA(item, "Feature")) return null;
    // A feature with several values is a collection, not a scalar.
    var multiplicity = item.values().get("multiplicity");
    if (multiplicity != null) return null;
    String found = null;
    for (var t : kerml.effectiveTypes(target)) {
      var p = primitive(kerml, t, target);
      if (p == null) return null;
      if (found != null && !found.equals(p)) return null;
      found = p;
    }
    return found;
  }

  /** The most specific ScalarValues type {@code type} is or specializes, or null. */
  public static String primitive(Kerml kerml, UUID type, UUID context) {
    for (var name : PRIMITIVES) {
      var r = kerml.resolve(List.of("ScalarValues", name), context, null);
      if (r != null && r.ok() && kerml.specializes(type, r.element())) return name;
    }
    return null;
  }

  private static String op(Kerml kerml, Op o, UUID context) {
    var ops = o.operands();
    if (o.op().equals(".")) {
      var chain = Expressions.references(o);
      if (chain.size() != 1 || chain.getFirst().steps().size() < 2) return null;
      return feature(kerml, Expressions.resolve(kerml, chain.getFirst(), context));
    }
    if (BOOLEAN_OPS.contains(o.op())) {
      // A classification with one operand (@T) or of an expression is Boolean too.
      return "Boolean";
    }
    if (o.op().equals("if") && ops.size() == 3) {
      var a = of(kerml, ops.get(1), context);
      var b = of(kerml, ops.get(2), context);
      if (a == null || b == null) return null;
      if (a.equals(b)) return a;
      int i = NUMERIC.indexOf(a), j = NUMERIC.indexOf(b);
      return i >= 0 && j >= 0 ? NUMERIC.get(Math.max(i, j)) : null;
    }
    if (ops.size() == 1 && o.op().equals("-")) {
      if (ops.getFirst() instanceof Lit l) return literal(l, true);
      var t = of(kerml, ops.getFirst(), context);
      int i = t == null ? -1 : NUMERIC.indexOf(t);
      return i < 0 ? null : NUMERIC.get(Math.max(i, NUMERIC.indexOf("Integer")));
    }
    if (ops.size() == 1 && o.op().equals("+")) {
      var t = of(kerml, ops.getFirst(), context);
      return t != null && NUMERIC.contains(t) ? t : null;
    }
    if (ops.size() != 2) return null;
    var a = of(kerml, ops.get(0), context);
    var b = of(kerml, ops.get(1), context);
    if (a == null || b == null) return null;
    if (o.op().equals("+") && a.equals("String") && b.equals("String")) return "String";
    int i = NUMERIC.indexOf(a), j = NUMERIC.indexOf(b);
    if (i < 0 || j < 0) return null;
    int widest = Math.max(i, j);
    return switch (o.op()) {
      case "+", "*" -> NUMERIC.get(Math.max(widest, NUMERIC.indexOf("Natural")));
      case "-", "%" -> NUMERIC.get(Math.max(widest, NUMERIC.indexOf("Integer")));
      case "/" -> NUMERIC.get(Math.max(widest, NUMERIC.indexOf("Rational")));
      case "**", "^" -> NUMERIC.get(Math.max(widest, NUMERIC.indexOf("Real")));
      default -> null;
    };
  }
}
