package dev.architect.commands.generic;

import dev.architect.model.generic.Item;
import dev.architect.model.generic.Value;
import dev.architect.profiles.*;
import java.util.*;

/**
 * Deletes items with everything that depends on them, following the descriptors only
 * (docs/architecture.md):
 *
 * <ul>
 *   <li>the items they own, transitively, which includes connections owned by their source (ADR
 *       0009) and the diagrams owned by any deleted item;
 *   <li>every reference to a deleted item by its declared policy: {@code restrict} refuses the
 *       deletion ({@code DELETE_RESTRICTED}), {@code cascade} deletes the referrer, or the list
 *       member holding the reference, and {@code clear} removes the reference. A membership
 *       reference such as a message's enclosing fragment deletes its referrer even when the
 *       referrer is owned elsewhere;
 *   <li>a connection left with fewer ends than one of its roles requires, which cannot exist;
 *   <li>the views of deleted items, views nested in them and edges attached to any of those.
 * </ul>
 *
 * {@link Impact} reports the same traversal without changing anything, so a delete preview and the
 * deletion cannot disagree.
 */
public record DeleteItems(Set<UUID> items) implements Edit {
  public DeleteItems {
    items = Collections.unmodifiableSortedSet(new TreeSet<>(items));
  }

  public static DeleteItems of(UUID... ids) {
    return new DeleteItems(Set.of(ids));
  }

  /** What a deletion removes and changes. */
  public record Impact(
      SortedSet<UUID> deleted,
      SortedSet<UUID> updated,
      SortedSet<UUID> diagrams,
      SortedSet<UUID> views) {}

  @Override
  public void execute(EditScope scope) {
    var impact = impact(scope);
    var snapshot = scope.snapshot();
    var updates = new TreeMap<UUID, Item>();
    // Recompute the surviving referrers' values; impact() already proved they are not refused.
    for (var id : impact.updated()) {
      var referrer = snapshot.item(id).orElseThrow();
      for (var target : impact.deleted())
        if (Values.removeReferencesTo(scope.env(), referrer, target, true)
            instanceof Values.Removal.Updated u) referrer = u.item();
      updates.put(id, referrer);
    }
    Support.removeViews(scope, impact.views());
    for (var d : impact.diagrams()) scope.removeDiagram(d);
    for (var id : impact.deleted()) scope.removeItem(id);
    updates.values().forEach(scope::put);
    for (var id : updates.keySet())
      if (scope.env().isConnection(updates.get(id).stereotype())) Support.repairEdges(scope, id);
  }

  /**
   * The closure of the deletion, or a rejection when a restricting reference or the root is hit.
   */
  Impact impact(EditScope scope) {
    var s = scope.snapshot();
    var index = scope.index();
    var env = scope.env();
    for (var id : items) {
      scope.require(id);
      if (id.equals(s.modelId()))
        throw Reject.of(Reject.ROOT_IMMUTABLE, "The root cannot be deleted", id);
    }
    var deleted = new TreeSet<UUID>();
    var queue = new ArrayDeque<UUID>(items);
    var updated = new TreeMap<UUID, Item>();
    while (true) {
      while (!queue.isEmpty()) {
        var id = queue.pop();
        if (!deleted.add(id)) continue;
        updated.remove(id);
        queue.addAll(new TreeSet<>(index.children(id)));
      }
      var cascade = new TreeSet<UUID>();
      var referrers = new TreeSet<UUID>();
      for (var target : deleted)
        for (var usage : index.incoming(target))
          if (!deleted.contains(usage.source())) referrers.add(usage.source());
      for (var source : referrers) {
        var referrer = s.item(source).orElseThrow();
        for (var target : deleted) {
          var removal = Values.removeReferencesTo(env, referrer, target, true);
          switch (removal) {
            case Values.Removal.Refused r ->
                throw new IllegalStateException(
                    "Restrictions are deferred until the cascade is complete");
            case Values.Removal.Cascade c -> cascade.add(source);
            case Values.Removal.Updated u -> referrer = u.item();
            case Values.Removal.Unchanged u -> {}
          }
          if (cascade.contains(source)) break;
        }
        if (!cascade.contains(source)) {
          if (unbound(env, referrer)) cascade.add(source);
          else updated.put(source, referrer);
        }
      }
      if (cascade.isEmpty()) break;
      queue.addAll(cascade);
    }
    // Only surviving references may restrict deletion. Checking during traversal would make
    // the result depend on which target/referrer UUID is visited first.
    for (var referrer : updated.values())
      for (var reference : Values.references(env, referrer))
        if (deleted.contains(reference.target())
            && reference.policy() == ValueType.ReferencePolicy.RESTRICT)
          throw Reject.of(
              Reject.DELETE_RESTRICTED,
              "Deleting "
                  + label(s, reference.target())
                  + " is refused while "
                  + label(s, referrer.id())
                  + " refers to it ("
                  + reference.path()
                  + ")",
              reference.target(),
              referrer.id());
    var diagrams = new TreeSet<UUID>();
    for (var id : deleted) diagrams.addAll(index.diagrams(id));
    var views = new TreeSet<UUID>();
    for (var id : deleted) views.addAll(index.views(id));
    for (var d : diagrams) views.removeAll(index.diagramViews(d));
    return new Impact(deleted, new TreeSet<>(updated.keySet()), diagrams, views);
  }

  /**
   * True when a connection lost an end a role requires: too few members, or an unset property role.
   */
  private static boolean unbound(ProfileEnvironment env, Item item) {
    for (var role : env.roles(item.stereotype()))
      switch (role) {
        case Role.Ends e -> {
          int n = item.get(e.key()).orElse(null) instanceof Value.Many m ? m.values().size() : 0;
          if (n < e.minEnds()) return true;
        }
        case Role.Property p -> {
          var required =
              env.property(item.stereotype(), p.key()).map(d -> d.lower() > 0).orElse(false);
          var value = item.get(p.key()).orElse(null);
          if (required && (value == null || value instanceof Value.Many m && m.values().isEmpty()))
            return true;
        }
        case Role.Owner o -> {}
      }
    return false;
  }

  private static String label(dev.architect.profiles.model.Snapshot s, UUID id) {
    return s.item(id)
        .map(
            i ->
                i.get("name").orElse(null) instanceof Value.Text t
                    ? t.value()
                    : i.stereotype().name())
        .orElse(id.toString());
  }

  @Override
  public String label() {
    return "Delete";
  }
}
