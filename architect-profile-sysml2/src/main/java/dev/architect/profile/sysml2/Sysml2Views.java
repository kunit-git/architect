package dev.architect.profile.sysml2;

import dev.architect.model.generic.Item;
import dev.architect.model.generic.ItemLookup;
import dev.architect.model.generic.StereotypeId;
import dev.architect.model.generic.Value;
import dev.architect.profile.kerml.semantics.Expressions;
import dev.architect.profile.kerml.semantics.Kerml;
import dev.architect.profile.kerml.syntax.Ast.Expr;
import dev.architect.profile.kerml.syntax.Ast.Lit;
import dev.architect.profile.kerml.syntax.Ast.LitKind;
import dev.architect.profile.kerml.syntax.Ast.Name;
import dev.architect.profile.kerml.syntax.Ast.Op;
import dev.architect.profile.kerml.syntax.Dialect;
import dev.architect.profiles.Derivation;
import dev.architect.profiles.ProfileEnvironment;
import dev.architect.profiles.PropertyDescriptor;
import java.util.*;

/**
 * Capability {@code org.architect.sysml2.views/1}: what a view shows (SysML 2.0 §8.3.27). Contract:
 * {@code exposedElements} of a view usage is, in order and without repeats, every element its
 * {@code expose} relationships import (a namespace's members, or a member, each with what it owns
 * when the expose is recursive) that satisfies the expose's filter conditions and the view's own
 * {@code filter} conditions; none when it exposes nothing. A table or matrix scoped to the view
 * lists these elements (its stereotype's {@code viewContent}).
 *
 * <p>A condition is evaluated per element: {@code @T} holds when the element is of the SysML or
 * KerML metaclass {@code T} (or a specialization), or carries metadata of type {@code T} (or a
 * specialization); {@code and}, {@code or}, {@code xor}, {@code not}, {@code &}, {@code |} and the
 * literals {@code true} and {@code false} combine them. A condition this cannot decide (a metadata
 * value, a name that does not resolve) excludes nothing, so a view never hides an element on a
 * guess.
 */
final class Sysml2Views implements Derivation {
  static final String EXPOSED = "exposedElements";

  @Override
  public Value derive(ProfileEnvironment env, ItemLookup model, Item item, PropertyDescriptor p) {
    if (!p.key().equals(EXPOSED)) return null;
    var kerml = Kerml.cached(env, model);
    synchronized (kerml) {
      var exposed = exposed(env, kerml, item);
      return exposed.isEmpty()
          ? null
          : new Value.Many(exposed.stream().map(id -> (Value) new Value.Ref(id)).toList());
    }
  }

  static List<UUID> exposed(ProfileEnvironment env, Kerml kerml, Item view) {
    var conditions = new ArrayList<Expr>();
    for (var c : kerml.children(view.id()))
      if (kerml.isA(c, "ElementFilter")) conditions.addAll(expressions(c, "condition"));
    var out = new LinkedHashSet<UUID>();
    for (var c : kerml.children(view.id())) {
      if (!isExpose(env, c)) continue;
      var filters = new ArrayList<>(conditions);
      filters.addAll(expressions(c, "filters"));
      for (var element : kerml.importedElements(c.id())) {
        var e = kerml.item(element).orElse(null);
        if (e == null) continue;
        boolean kept = true;
        for (var f : filters)
          if (Boolean.FALSE.equals(evaluate(env, kerml, f, e, view.id()))) {
            kept = false;
            break;
          }
        if (kept) out.add(element);
      }
    }
    return List.copyOf(out);
  }

  private static boolean isExpose(ProfileEnvironment env, Item c) {
    for (var name : List.of("NamespaceExpose", "MembershipExpose"))
      if (env.isA(c.stereotype(), new StereotypeId(Sysml2Profile.NS, name))) return true;
    return false;
  }

  private static List<Expr> expressions(Item item, String key) {
    var out = new ArrayList<Expr>();
    for (var t : Expressions.texts(item, Dialect.SYSML))
      if (t.key().equals(key) && t.expr() != null) out.add(t.expr());
    return out;
  }

  /** {@code condition} for {@code element}: true, false, or null when it cannot be decided. */
  static Boolean evaluate(
      ProfileEnvironment env, Kerml kerml, Expr condition, Item element, UUID context) {
    return switch (condition) {
      case Lit l when l.kind() == LitKind.TRUE -> Boolean.TRUE;
      case Lit l when l.kind() == LitKind.FALSE -> Boolean.FALSE;
      case Op o when o.op().equals("@") && o.operands().size() == 1 ->
          o.operands().getFirst() instanceof Name n
              ? classified(env, kerml, element, n, context)
              : null;
      case Op o when o.op().equals("not") && o.operands().size() == 1 -> {
        var v = evaluate(env, kerml, o.operands().getFirst(), element, context);
        yield v == null ? null : !v;
      }
      case Op o
          when o.operands().size() == 2
              && Set.of("and", "&", "or", "|", "xor").contains(o.op()) -> {
        var a = evaluate(env, kerml, o.operands().get(0), element, context);
        var b = evaluate(env, kerml, o.operands().get(1), element, context);
        yield switch (o.op()) {
          case "and", "&" ->
              Boolean.FALSE.equals(a) || Boolean.FALSE.equals(b)
                  ? Boolean.FALSE
                  : a == null || b == null ? null : Boolean.TRUE;
          case "or", "|" ->
              Boolean.TRUE.equals(a) || Boolean.TRUE.equals(b)
                  ? Boolean.TRUE
                  : a == null || b == null ? null : Boolean.FALSE;
          default -> a == null || b == null ? null : a ^ b;
        };
      }
      default -> null;
    };
  }

  /**
   * Whether {@code element} is of the metaclass {@code type} names, or carries metadata of that
   * type; null when the name does not resolve.
   */
  private static Boolean classified(
      ProfileEnvironment env, Kerml kerml, Item element, Name type, UUID context) {
    var r = kerml.resolve(type.segments(), context, null);
    if (r == null || !r.ok()) return null;
    var target = kerml.item(r.element()).orElse(null);
    if (target == null) return null;
    // A metaclass of the abstract syntax (SysML::PartUsage, KerML::Feature): the element's kind.
    if (kerml.isA(target, "Metaclass") && env.isResident(target.id())) {
      var name = kerml.effectiveName(target.id());
      for (var s : env.linearization(element.stereotype())) if (s.name().equals(name)) return true;
      return false;
    }
    // Metadata the element carries, of that type or a specialization of it.
    for (var c : kerml.children(element.id()))
      if (kerml.isA(c, "MetadataFeature"))
        for (var v : refsOf(c, "types"))
          if (v.equals(target.id()) || kerml.specializes(v, target.id())) return true;
    return false;
  }

  private static List<UUID> refsOf(Item item, String key) {
    var out = new ArrayList<UUID>();
    var v = item.values().get(key);
    if (v instanceof Value.Ref r) out.add(r.target());
    else if (v instanceof Value.Many m)
      for (var x : m.values()) if (x instanceof Value.Ref r) out.add(r.target());
    return out;
  }
}
