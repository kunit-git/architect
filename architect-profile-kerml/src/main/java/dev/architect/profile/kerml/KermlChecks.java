package dev.architect.profile.kerml;

import dev.architect.model.Diagnostic;
import dev.architect.model.generic.Item;
import dev.architect.model.generic.ItemLookup;
import dev.architect.model.generic.StereotypeId;
import dev.architect.model.generic.Value;
import dev.architect.profile.kerml.semantics.Expressions;
import dev.architect.profile.kerml.semantics.Kerml;
import dev.architect.profile.kerml.syntax.Ast.*;
import dev.architect.profile.kerml.syntax.Dialect;
import dev.architect.profile.kerml.syntax.Parser;
import dev.architect.profiles.Constraint;
import dev.architect.profiles.ConstraintCheck;
import dev.architect.profiles.Finding;
import dev.architect.profiles.ProfileEnvironment;
import java.util.*;

/**
 * Capability {@code org.architect.kerml.semantics/1}, its checks (ADR 0018, SV2-01/06/07), each the
 * implementation of a rule of the KerML package by code:
 *
 * <ul>
 *   <li>{@code EXPRESSION_SYNTAX}: every expression kept as text ({@link Expressions#KEYS}) parses.
 *   <li>{@code NAME_UNRESOLVED}: every name an expression uses resolves from the element holding
 *       it, through its members, inherited and imported ones, and its namespaces (KerML 1.0
 *       §8.2.3.5).
 *   <li>{@code MULTIPLICITY_INVALID}: a multiplicity, a multiplicity range and a connector end's
 *       multiplicity is a bound or a range whose literal lower bound is a natural number not above
 *       a literal upper bound, the upper bound possibly {@code *}
 *       (kerml:MultiplicityRange::[validateMultiplicityRangeBoundResultTypes]).
 *   <li>{@code DISTINGUISHABLE_MEMBERS}: no other owned member of the namespace has the element's
 *       name or short name as its name or short name, an unnamed redefinition named by what it
 *       redefines (kerml:Namespace::[validateNamespaceDistinguishibility]).
 *   <li>{@code MEMBER_HIDES_INHERITED} (a warning): no feature of the model that the namespace
 *       inherits and does not redefine has such a name either (the same constraint over inherited
 *       memberships; library features are not checked).
 *   <li>{@code VALUE_TYPE_MISMATCH}: a feature value that is a literal (a Boolean, a string, an
 *       integer, possibly negated, or a real) conforms to each type of the feature that is or
 *       specializes a ScalarValues type: the literal's type (KerML 1.0 §8.3.4.8: Boolean, String,
 *       Positive, Natural or Integer by sign, Real) specializes the most specific such type
 *       (kerml:FeatureValue, with kerml:Feature::type).
 *   <li>{@code UNIT_MISMATCH}: a feature value {@code n [u]} whose unit is a name has a unit of the
 *       quantity the feature's types measure: the unit's type specializes the type of their {@code
 *       mRef} (SysML 2.0 Quantities: {@code attribute mass : MassValue = 5 [m]} is not a mass).
 * </ul>
 */
public final class KermlChecks implements ConstraintCheck {
  @Override
  public List<Finding> check(ProfileEnvironment env, ItemLookup model, Item item, Constraint c) {
    var out = new ArrayList<Finding>();
    switch (c.code()) {
      case "EXPRESSION_SYNTAX" -> syntax(env, item, c, out);
      case "NAME_UNRESOLVED" -> names(env, model, item, c, out);
      case "MULTIPLICITY_INVALID" -> multiplicities(item, c, out);
      case "DISTINGUISHABLE_MEMBERS" -> distinguishable(env, model, item, c, out);
      case "MEMBER_HIDES_INHERITED" -> hides(env, model, item, c, out);
      case "VALUE_TYPE_MISMATCH", "UNIT_MISMATCH" -> values(env, model, item, c, out);
      default -> {}
    }
    return out;
  }

  /** The notation a model's expressions are written in: SysML's for a SysML model. */
  public static Dialect dialect(ProfileEnvironment env) {
    return env.stereotype(new StereotypeId("org.architect.sysml2", "Usage")).isPresent()
        ? Dialect.SYSML
        : Dialect.KERML;
  }

  private static void add(
      List<Finding> out, Constraint c, Item item, String path, String message, UUID... related) {
    var ids = new ArrayList<UUID>();
    ids.add(item.id());
    for (var id : related) if (id != null && !ids.contains(id)) ids.add(id);
    var finding =
        new Finding(c.category(), new Diagnostic(c.severity(), c.code(), message, path, ids));
    if (!out.contains(finding)) out.add(finding);
  }

  private static void syntax(ProfileEnvironment env, Item item, Constraint c, List<Finding> out) {
    for (var t : Expressions.texts(item, dialect(env)))
      if (t.expr() == null)
        add(out, c, item, t.key(), "'" + t.text() + "' is not an expression: " + t.problem());
  }

  private static void names(
      ProfileEnvironment env, ItemLookup model, Item item, Constraint c, List<Finding> out) {
    var texts = Expressions.texts(item, dialect(env));
    if (texts.stream().allMatch(t -> t.expr() == null)) return;
    var kerml = Kerml.cached(env, model);
    synchronized (kerml) {
      for (var t : texts) {
        if (t.expr() == null) continue;
        for (var ref : Expressions.references(t.expr())) {
          var r = Expressions.resolve(kerml, ref, item.id());
          if (!r.ok()) add(out, c, item, t.key(), "In '" + t.text() + "', " + r.problem());
        }
      }
    }
  }

  // ---- value types and units -------------------------------------------------------------------

  private static void values(
      ProfileEnvironment env, ItemLookup model, Item item, Constraint c, List<Finding> out) {
    if (!(item.values().get("value") instanceof Value.Text t)) return;
    var text = Expressions.parse("value", t.value(), dialect(env));
    if (text.expr() == null) return;
    var kerml = Kerml.cached(env, model);
    synchronized (kerml) {
      if (!kerml.isA(item, "Feature")) return;
      if (c.code().equals("VALUE_TYPE_MISMATCH")) literalType(kerml, item, text, c, out);
      else unit(kerml, item, text, c, out);
    }
  }

  private static void literalType(
      Kerml kerml, Item item, Expressions.Text text, Constraint c, List<Finding> out) {
    var literal = literalTypeName(text.expr());
    if (literal == null) return;
    var type = library(kerml, item, literal);
    if (type == null) return;
    for (var t : kerml.effectiveTypes(item.id())) {
      // A user type (Count :> Natural) is checked as the ScalarValues type it specializes.
      UUID primitive = null;
      for (var name : PRIMITIVES) {
        var p = library(kerml, item, name);
        if (p != null && kerml.specializes(t, p)) {
          primitive = p;
          break;
        }
      }
      if (primitive != null && !kerml.specializes(type, primitive))
        add(
            out,
            c,
            item,
            "value",
            "'"
                + text.text()
                + "' is a "
                + literal
                + ", not a "
                + kerml.qualifiedName(primitive)
                + (primitive.equals(t) ? "" : " as " + kerml.qualifiedName(t) + " is"),
            t);
    }
  }

  /** The ScalarValues types, most specific first. */
  static final List<String> PRIMITIVES =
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

  /** The ScalarValues type of a literal value, or null when the value is not a literal. */
  static String literalTypeName(Expr e) {
    boolean negated = false;
    if (e instanceof Op o && o.op().equals("-") && o.operands().size() == 1) {
      negated = true;
      e = o.operands().getFirst();
    }
    if (!(e instanceof Lit l)) return null;
    return switch (l.kind()) {
      case TRUE, FALSE -> negated ? null : "Boolean";
      case STRING -> negated ? null : "String";
      case REAL -> "Real";
      case INTEGER -> {
        var v = natural(l);
        if (v == null) yield "Integer";
        yield negated && v > 0 ? "Integer" : v > 0 ? "Positive" : "Natural";
      }
      default -> null;
    };
  }

  private static UUID library(Kerml kerml, Item item, String name) {
    var r = kerml.resolve(List.of("ScalarValues", name), item.id(), null);
    return r != null && r.ok() ? r.element() : null;
  }

  private static void unit(
      Kerml kerml, Item item, Expressions.Text text, Constraint c, List<Finding> out) {
    if (!(text.expr() instanceof Op o && o.op().equals("[") && o.operands().size() == 2)) return;
    if (!(o.operands().get(1) instanceof Name n)) return;
    var unit = kerml.resolve(n.segments(), item.id(), null);
    if (unit == null || !unit.ok()) return; // NAME_UNRESOLVED reports it
    var unitTypes = kerml.effectiveTypes(unit.element());
    if (unitTypes.isEmpty()) return;
    for (var t : kerml.effectiveTypes(item.id())) {
      var mRef = kerml.member(t, "mRef", null, null);
      if (mRef == null || !mRef.ok()) continue;
      for (var expected : kerml.effectiveTypes(mRef.element()))
        if (unitTypes.stream().noneMatch(u -> kerml.specializes(u, expected))) {
          add(
              out,
              c,
              item,
              "value",
              "'"
                  + n
                  + "' is a "
                  + kerml.qualifiedName(unitTypes.getFirst())
                  + ", not a "
                  + kerml.qualifiedName(expected)
                  + " as "
                  + kerml.qualifiedName(t)
                  + " needs",
              unit.element());
          return;
        }
    }
  }

  // ---- multiplicities -------------------------------------------------------------------------

  private static void multiplicities(Item item, Constraint c, List<Finding> out) {
    for (var key : List.of("multiplicity", "range"))
      if (item.values().get(key) instanceof Value.Text t)
        multiplicity(item, c, key, t.value(), out);
    if (item.values().get("ends") instanceof Value.Many ends)
      for (int i = 0; i < ends.values().size(); i++)
        if (ends.values().get(i) instanceof Value.Struct s
            && s.fields().get("multiplicity") instanceof Value.Text t)
          multiplicity(item, c, "ends[" + i + "].multiplicity", t.value(), out);
  }

  private static void multiplicity(
      Item item, Constraint c, String path, String text, List<Finding> out) {
    Expr e;
    try {
      e = Parser.expression(text, Dialect.SYSML);
    } catch (IllegalArgumentException x) {
      try {
        e = Parser.expression(text, Dialect.KERML);
      } catch (IllegalArgumentException y) {
        add(out, c, item, path, "'" + text + "' is not a multiplicity");
        return;
      }
    }
    // '*' alone is 0..*.
    if (isInfinity(e)) return;
    Expr lower = e, upper = e;
    if (e instanceof Op o && o.op().equals("..") && o.operands().size() == 2) {
      lower = o.operands().get(0);
      upper = o.operands().get(1);
      if (isInfinity(lower)) {
        add(out, c, item, path, "The lower bound of '" + text + "' is *");
        return;
      }
    }
    var low = natural(lower);
    var high = isInfinity(upper) ? null : natural(upper);
    if (low != null && low < 0 || high != null && high < 0)
      add(out, c, item, path, "The bounds of '" + text + "' are not natural numbers");
    else if (low != null && high != null && low > high)
      add(out, c, item, path, "The lower bound of '" + text + "' is above its upper bound");
    else if (isLiteral(lower) && low == null
        || isLiteral(upper) && !isInfinity(upper) && high == null)
      add(out, c, item, path, "The bounds of '" + text + "' are not natural numbers");
  }

  private static boolean isInfinity(Expr e) {
    return e instanceof Lit l && l.kind() == LitKind.INFINITY;
  }

  private static boolean isLiteral(Expr e) {
    return e instanceof Lit || e instanceof Op o && o.op().equals("-") && o.operands().size() == 1;
  }

  /** A literal integer bound, negative ones included; null for anything else. */
  private static Long natural(Expr e) {
    if (e instanceof Lit l && l.kind() == LitKind.INTEGER)
      try {
        return Long.parseLong(l.text());
      } catch (NumberFormatException x) {
        return null;
      }
    if (e instanceof Op o && o.op().equals("-") && o.operands().size() == 1) {
      var v = natural(o.operands().getFirst());
      return v == null ? null : -v;
    }
    return null;
  }

  // ---- distinguishability ---------------------------------------------------------------------

  private static void distinguishable(
      ProfileEnvironment env, ItemLookup model, Item item, Constraint c, List<Finding> out) {
    if (item.ownerId() == null) return;
    var kerml = Kerml.cached(env, model);
    synchronized (kerml) {
      var own = names(kerml, item);
      if (own.isEmpty()) return;
      for (var sibling : model.children(item.ownerId())) {
        if (sibling.id().equals(item.id())) continue;
        for (var n : names(kerml, sibling))
          if (own.contains(n)) {
            add(
                out,
                c,
                item,
                "name",
                "Another member of the same namespace is also named " + n,
                sibling.id());
            return;
          }
      }
    }
  }

  /** A feature of the model's general types that the owner inherits and does not redefine. */
  private static void hides(
      ProfileEnvironment env, ItemLookup model, Item item, Constraint c, List<Finding> out) {
    if (item.ownerId() == null) return;
    var kerml = Kerml.cached(env, model);
    synchronized (kerml) {
      var own = names(kerml, item);
      if (own.isEmpty()) return;
      var owner = kerml.item(item.ownerId()).orElse(null);
      if (owner == null || !kerml.isA(owner, "Type")) return;
      for (var inherited : kerml.inheritedFeatures(owner.id())) {
        if (env.residentItem(inherited).isPresent()) continue;
        var other = kerml.item(inherited).orElse(null);
        if (other == null) continue;
        for (var n : names(kerml, other))
          if (own.contains(n)) {
            add(
                out,
                c,
                item,
                "name",
                "Hides the inherited "
                    + kerml.qualifiedName(inherited)
                    + "; redefine it or rename this one",
                inherited);
            return;
          }
      }
    }
  }

  /**
   * The names an element is a member by: its name, else the name of what it redefines, and its
   * short name.
   */
  private static Set<String> names(Kerml kerml, Item item) {
    var out = new LinkedHashSet<String>();
    var name = item.values().get("name") instanceof Value.Text t ? t.value() : "";
    if (name.isEmpty()
        && item.values().get("redefines") instanceof Value.Many m
        && !m.values().isEmpty()
        && m.values().getFirst() instanceof Value.Ref r)
      name = Objects.requireNonNullElse(kerml.effectiveName(r.target()), "");
    if (!name.isEmpty()) out.add(name);
    if (item.values().get("shortName") instanceof Value.Text t && !t.value().isEmpty())
      out.add(t.value());
    return out;
  }
}
