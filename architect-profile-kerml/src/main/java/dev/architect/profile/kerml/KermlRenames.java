package dev.architect.profile.kerml;

import dev.architect.model.generic.Item;
import dev.architect.model.generic.ItemLookup;
import dev.architect.model.generic.Value;
import dev.architect.profile.kerml.semantics.Expressions;
import dev.architect.profile.kerml.semantics.Kerml;
import dev.architect.profile.kerml.syntax.Ast.Name;
import dev.architect.profile.kerml.syntax.Ast.Span;
import dev.architect.profile.kerml.syntax.Dialect;
import dev.architect.profile.kerml.syntax.Printer;
import dev.architect.profiles.EditPolicy;
import dev.architect.profiles.ProfileEnvironment;
import java.util.*;

/**
 * Capability {@code org.architect.kerml.semantics/1}, its edit policy (ADR 0018, SV2-06): names in
 * expressions follow their elements. When a transaction renames or moves an element, or changes an
 * import, alias, specialization or typing, every expression whose names resolved before and no
 * longer resolve to the same elements after is rewritten, in the same transaction, with the
 * shortest name that resolves to them: the new name, else the qualified one. Texts the transaction
 * itself changed, names that did not resolve before, and names whose element was deleted are left
 * alone (validation reports them).
 */
public final class KermlRenames implements EditPolicy {
  /** Values whose change can change what a name resolves to. */
  static final Set<String> NAMING =
      Set.of(
          "name",
          "shortName",
          "visibility",
          "memberElement",
          "importedMembership",
          "importedNamespace",
          "isRecursive",
          "filters",
          "types",
          "subsets",
          "redefines",
          "references",
          "chains",
          "general",
          "specific");

  @Override
  public List<Item> follow(
      ProfileEnvironment env, ItemLookup before, ItemLookup after, Set<UUID> changed) {
    if (!affectsNames(before, after, changed)) return List.of();
    var dialect = KermlChecks.dialect(env);
    Kerml was = Kerml.of(env, before), is = Kerml.of(env, after);
    var out = new ArrayList<Item>();
    for (var item : after.items()) {
      var old = before.item(item.id()).orElse(null);
      if (old == null) continue;
      var values = new TreeMap<>(item.values());
      boolean rewritten = false;
      for (var key : Expressions.KEYS) {
        var v = item.values().get(key);
        // An expression the transaction edited says what its author meant.
        if (v == null || !v.equals(old.values().get(key))) continue;
        if (v instanceof Value.Text t) {
          var next = follow(was, is, item.id(), key, t.value(), dialect);
          if (next != null) {
            values.put(key, new Value.Text(next));
            rewritten = true;
          }
        } else if (v instanceof Value.Many m) {
          var list = new ArrayList<Value>();
          boolean any = false;
          for (var x : m.values()) {
            String next =
                x instanceof Value.Text t
                    ? follow(was, is, item.id(), key, t.value(), dialect)
                    : null;
            list.add(next == null ? x : new Value.Text(next));
            any |= next != null;
          }
          if (any) {
            values.put(key, new Value.Many(list));
            rewritten = true;
          }
        }
      }
      if (rewritten)
        out.add(
            new Item(
                item.id(),
                item.ownerId(),
                item.ownerRole(),
                item.order(),
                item.stereotype(),
                values,
                item.extensions()));
    }
    return out;
  }

  /** True if a changed item was added, removed, moved or had a value names depend on changed. */
  static boolean affectsNames(ItemLookup before, ItemLookup after, Set<UUID> changed) {
    for (var id : changed) {
      var a = before.item(id).orElse(null);
      var b = after.item(id).orElse(null);
      if (a == null || b == null) return true;
      if (!Objects.equals(a.ownerId(), b.ownerId())
          || !Objects.equals(a.ownerRole(), b.ownerRole())
          || !a.stereotype().equals(b.stereotype())) return true;
      for (var key : NAMING)
        if (!Objects.equals(a.values().get(key), b.values().get(key))) return true;
    }
    return false;
  }

  /** {@code text} with its names following their elements, or null when nothing changes. */
  static String follow(Kerml was, Kerml is, UUID context, String key, String text, Dialect d) {
    var parsed = Expressions.parse(key, text, d);
    if (parsed.expr() == null) return null;
    var replacements = new LinkedHashMap<Name, String>();
    synchronized (was) {
      synchronized (is) {
        for (var ref : Expressions.references(parsed.expr())) {
          var before = Expressions.resolve(was, ref, context);
          if (!before.ok()) continue;
          var after = Expressions.resolve(is, ref, context);
          if (after.ok() && after.targets().equals(before.targets())) continue;
          var targets = before.targets();
          if (targets.stream().anyMatch(t -> is.item(t).isEmpty())) continue;
          for (int i = 0; i < targets.size(); i++) {
            var step = ref.steps().get(i);
            var segments =
                i == 0
                    ? firstName(is, targets.getFirst(), context)
                    : memberName(is, targets.get(i - 1), targets.get(i));
            if (segments == null) {
              replacements.keySet().removeIf(n -> ref.steps().contains(n));
              break;
            }
            if (!segments.equals(step.segments()))
              replacements.put(step, Printer.print(new Name(Span.NONE, segments), d));
          }
        }
      }
    }
    if (replacements.isEmpty()) return null;
    var next = rewrite(parsed, replacements);
    return next.equals(text) ? null : next;
  }

  private static String rewrite(Expressions.Text text, Map<Name, String> replacements) {
    var sorted = new ArrayList<>(replacements.entrySet());
    sorted.sort(
        Comparator.comparingInt((Map.Entry<Name, String> e) -> e.getKey().span().start())
            .reversed());
    var b = new StringBuilder(text.text());
    for (var e : sorted) {
      var span = e.getKey().span();
      b.replace(text.offset() + span.start(), text.offset() + span.end(), e.getValue());
    }
    return b.toString();
  }

  /**
   * The shortest name for {@code target} from {@code context} in the new model: its effective name,
   * else its name qualified from the outermost namespace; null when neither resolves to it.
   */
  static List<String> firstName(Kerml kerml, UUID target, UUID context) {
    var name = kerml.effectiveName(target);
    if (name != null) {
      var r = kerml.resolve(List.of(name), context, null);
      if (r != null && r.ok() && target.equals(r.element())) return List.of(name);
    }
    var qualified = new ArrayList<String>();
    for (UUID at = target; at != null; ) {
      var item = kerml.item(at).orElse(null);
      if (item == null) return null;
      if (item.ownerId() == null && !kerml.isA(item, "Package")) break;
      var n = kerml.effectiveName(at);
      if (n == null) return null;
      qualified.addFirst(n);
      at = item.ownerId();
    }
    if (qualified.isEmpty()) return null;
    var r = kerml.resolve(qualified, context, null);
    return r != null && r.ok() && target.equals(r.element()) ? qualified : null;
  }

  /** The name {@code target} is a member of {@code ns} by in the new model, or null. */
  static List<String> memberName(Kerml kerml, UUID ns, UUID target) {
    var name = kerml.effectiveName(target);
    if (name == null) return null;
    var r = kerml.member(ns, name, null, null);
    return r != null && r.ok() && target.equals(r.element()) ? List.of(name) : null;
  }
}
