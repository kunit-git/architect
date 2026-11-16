package dev.architect.commands.generic;

import dev.architect.model.generic.*;
import dev.architect.profiles.*;
import java.util.*;

/**
 * Changes an item's stereotype to one of its specializations or generalizations, keeping its ID,
 * owner, references to and from it, order key, extensions and views (docs/requirements.md, PX2 of
 * FIX_ARCH.md). Values the target declares are kept when they conform to its declaration; the
 * target's defaults fill what it adds; every other value is dropped ({@link #dropped}). A stored
 * owner role is kept when the owner still offers it for the target. A view whose presentation
 * cannot show the target, or is not allowed on its diagram, switches to the most specific one that
 * is; when there is none the edit is rejected naming the diagram. The result is validated like any
 * transaction, so a retype that breaks a reference target, a role or a containment is rejected.
 */
public record Retype(UUID item, StereotypeId target) implements Edit {
  public Retype {
    Objects.requireNonNull(item);
    Objects.requireNonNull(target);
  }

  @Override
  public void execute(EditScope scope) {
    var before = scope.require(item);
    if (before.stereotype().equals(target)) return;
    scope.concrete(target);
    var env = scope.env();
    if (!env.isA(target, before.stereotype()) && !env.isA(before.stereotype(), target))
      throw Reject.of(
          Reject.INVALID_VALUE,
          target
              + " neither specializes nor generalizes "
              + before.stereotype()
              + "; an item changes only along its own hierarchy",
          item);
    var after = retyped(scope, before);
    scope.put(after);
    var keyed = Support.rekey(scope, scope.snapshot(), before, after);
    if (!keyed.equals(after)) scope.put(keyed);
    views(scope);
    if (env.isConnection(target)) Support.repairEdges(scope, item);
  }

  private Item retyped(EditScope scope, Item before) {
    var env = scope.env();
    var values = new TreeMap<String, Value>();
    for (var e : before.values().entrySet()) {
      var p = env.property(target, e.getKey());
      if (p.isPresent() && !p.get().derived()) values.put(e.getKey(), e.getValue());
    }
    for (var key : nonConforming(env, scope.snapshot(), before, values)) values.remove(key);
    var defaults = scope.defaults(target);
    var source = before.stereotype();
    for (var e : defaults.entrySet())
      if (!values.containsKey(e.getKey()) && env.property(source, e.getKey()).isEmpty())
        values.put(e.getKey(), e.getValue());
    var role = before.ownerRole();
    if (role != null && before.ownerId() != null) {
      var owner = scope.item(before.ownerId());
      if (owner.isPresent()) {
        var offered = env.ownerRoles(owner.get().stereotype(), target);
        if (!offered.contains(role)) role = null;
        else if (role.equals(env.defaultRole(owner.get().stereotype(), target))) role = null;
      }
    }
    return new Item(
        before.id(),
        before.ownerId(),
        role,
        before.order(),
        target,
        scope.withSequences(target, values),
        before.extensions());
  }

  /** Keys of {@code values} whose value does not conform to the target's declaration. */
  private Set<String> nonConforming(
      ProfileEnvironment env, ItemLookup model, Item before, SortedMap<String, Value> values) {
    var candidate =
        new Item(
            before.id(),
            before.ownerId(),
            before.ownerRole(),
            before.order(),
            target,
            values,
            before.extensions());
    var out = new TreeSet<String>();
    for (var f : new Conformance(env, model).check(candidate)) {
      if (f.category() != Category.VALUE || f.diagnostic().path() == null) continue;
      try {
        var key = ValuePath.parse(f.diagnostic().path()).key();
        if (values.containsKey(key)) out.add(key);
      } catch (IllegalArgumentException e) {
        // Not a value path: not a problem of one value.
      }
    }
    return out;
  }

  /**
   * The keys of {@code item}'s stored values that retyping it to {@code target} would drop, for
   * previews: values the target does not declare, declares as derived, or declares with a type the
   * value does not conform to.
   */
  public static SortedSet<String> dropped(
      ProfileEnvironment env, ItemLookup model, Item item, StereotypeId target) {
    var kept = new TreeMap<String, Value>();
    var out = new TreeSet<String>();
    for (var e : item.values().entrySet()) {
      var p = env.property(target, e.getKey());
      if (p.isPresent() && !p.get().derived()) kept.put(e.getKey(), e.getValue());
      else out.add(e.getKey());
    }
    out.addAll(new Retype(item.id(), target).nonConforming(env, model, item, kept));
    return out;
  }

  /**
   * The stereotypes {@code item} may be retyped to: the concrete specializations and
   * generalizations of its stereotype, by ID, without the stereotype itself.
   */
  public static List<StereotypeId> candidates(ProfileEnvironment env, StereotypeId stereotype) {
    return env.stereotypes().stream()
        .filter(s -> !s.isAbstract() && !s.id().equals(stereotype))
        .map(Stereotype::id)
        .filter(id -> env.isA(id, stereotype) || env.isA(stereotype, id))
        .sorted(Comparator.comparing(StereotypeId::toString))
        .toList();
  }

  private void views(EditScope scope) {
    var env = scope.env();
    var s = scope.snapshot();
    for (var node : List.copyOf(s.nodes().values()))
      if (node.itemId().equals(item)) {
        var p = presentation(scope, node.diagramId(), node.presentation(), false);
        if (!p.equals(node.presentation())) scope.put(node.withPresentation(p));
      }
    for (var edge : List.copyOf(s.edges().values()))
      if (edge.itemId().equals(item)) {
        var p = presentation(scope, edge.diagramId(), edge.presentation(), true);
        if (!p.equals(edge.presentation())) scope.put(edge.withPresentation(p));
      }
  }

  /** {@code current} when it still shows the target there, else the most specific one that does. */
  private String presentation(EditScope scope, UUID diagramId, String current, boolean edge) {
    var env = scope.env();
    var diagram = scope.snapshot().diagrams().get(diagramId);
    var allowed =
        diagram == null
            ? Optional.<Set<String>>empty()
            : env.diagramType(diagram.type()).map(t -> Set.copyOf(t.presentations()));
    var notation = env.notation(current);
    if (notation.isPresent()
        && env.isA(target, notation.get().stereotype())
        && allowed.map(a -> a.contains(current)).orElse(true)) return current;
    for (var n : env.presentations(target))
      if ((n instanceof Notation.Edge) == edge && allowed.map(a -> a.contains(n.id())).orElse(true))
        return n.id();
    throw Reject.of(
        Reject.INVALID_VALUE,
        (diagram == null ? "A diagram" : "The diagram '" + diagram.name() + "'")
            + " has no presentation for "
            + target
            + "; remove the item's views there first",
        item,
        diagramId);
  }

  @Override
  public String label() {
    return "Change type to " + target.name();
  }
}
