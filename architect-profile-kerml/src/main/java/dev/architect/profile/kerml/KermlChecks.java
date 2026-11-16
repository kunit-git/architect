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
 *   <li>{@code DISTINGUISHABLE_MEMBERS}: no other member of the namespace has the element's name or
 *       short name as its name or short name
 *       (kerml:Namespace::[validateNamespaceDistinguishibility]).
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
      case "DISTINGUISHABLE_MEMBERS" -> distinguishable(model, item, c, out);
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
      ItemLookup model, Item item, Constraint c, List<Finding> out) {
    if (item.ownerId() == null) return;
    var own = names(item);
    if (own.isEmpty()) return;
    for (var sibling : model.children(item.ownerId())) {
      if (sibling.id().equals(item.id())) continue;
      for (var n : names(sibling))
        if (own.contains(n)) {
          add(
              out,
              c,
              item,
              "name",
              "Another member of the same namespace is also named " + n,
              sibling.id());
          break;
        }
    }
  }

  /** The names an element is a member by: its name and short name. */
  private static Set<String> names(Item item) {
    var out = new LinkedHashSet<String>();
    for (var key : List.of("name", "shortName"))
      if (item.values().get(key) instanceof Value.Text t && !t.value().isEmpty())
        out.add(t.value());
    return out;
  }
}
