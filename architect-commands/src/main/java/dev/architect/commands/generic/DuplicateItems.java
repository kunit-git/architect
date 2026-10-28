package dev.architect.commands.generic;

import dev.architect.model.OrderKey;
import dev.architect.profiles.*;
import java.util.*;

/**
 * Copies items with their owned subtrees, by descriptors (PLAN_PROFILE.md §7, ADR 0009). References
 * between copied items are remapped to the copies and references to other items are kept, so
 * copying a source copies its outgoing connections with their external targets, while incoming
 * connections are not copied. Items referring to a copied item through a reference declared {@code
 * onCopy: copy} (a message enclosed by a copied fragment) are copied too, even when they are owned
 * outside the subtree; their copies keep the original's owner unless it was copied as well.
 * Identified members get new member IDs. Each copy root goes to {@code owner}, or stays with its
 * original's owner when that is null, directly after the original in its order group.
 */
public record DuplicateItems(Set<UUID> items, UUID owner) implements Edit {
  public DuplicateItems {
    items = Collections.unmodifiableSortedSet(new TreeSet<>(items));
  }

  @Override
  public void execute(EditScope scope) {
    var s = scope.snapshot();
    var index = scope.index();
    var env = scope.env();
    for (var id : items) {
      scope.require(id);
      if (id.equals(s.modelId()))
        throw Reject.of(Reject.ROOT_IMMUTABLE, "The root cannot be duplicated", id);
    }
    if (owner != null) scope.require(owner);
    // Collapse nested selections: a selected item inside another selected item is copied once.
    var roots = new TreeSet<UUID>();
    for (var id : items)
      if (items.stream().noneMatch(o -> !o.equals(id) && Support.owns(s, o, id))) roots.add(id);
    var copied = new LinkedHashSet<UUID>();
    var queue = new ArrayDeque<UUID>(roots);
    while (!queue.isEmpty()) {
      var id = queue.pop();
      if (!copied.add(id)) continue;
      queue.addAll(new TreeSet<>(index.children(id)));
      for (var usage : index.incoming(id))
        if (usage.reference().copy() == ValueType.CopyPolicy.COPY) queue.add(usage.source());
    }
    var copies = new HashMap<UUID, UUID>();
    for (var id : copied) copies.put(id, scope.newId());
    var created = new ArrayList<Item>();
    for (var id : copied) {
      var original = s.item(id).orElseThrow();
      var copy = Values.remap(env, original, copies, scope::newId);
      if (roots.contains(id) && owner != null) copy = copy.withOwner(owner, null);
      created.add(copy);
    }
    for (var copy : created) scope.put(copy);
    // Keys: a root copy follows its original; a copy in a group of originals gets a fresh key.
    for (var copy : created) {
      var original = s.item(reverse(copies, copy.id())).orElseThrow();
      var current = scope.item(copy.id()).orElseThrow();
      var group = Ordering.scope(env, scope.snapshot(), current);
      if (group.isEmpty()) continue;
      var members = scope.index().ordered(group.get());
      boolean clash =
          members.stream()
              .anyMatch(
                  m -> !m.id().equals(copy.id()) && Objects.equals(m.order(), current.order()));
      if (!clash && current.order() != null) continue;
      OrderKey low = null, high = null;
      var sameGroup = Ordering.scope(env, s, original).equals(group);
      var rest = members.stream().filter(m -> !m.id().equals(copy.id())).toList();
      if (sameGroup && current.order() != null) {
        for (int i = 0; i < rest.size(); i++)
          if (rest.get(i).id().equals(original.id())) {
            low = rest.get(i).order();
            high = i + 1 < rest.size() ? rest.get(i + 1).order() : null;
          }
      } else if (!rest.isEmpty()) low = rest.getLast().order();
      if (low != null && high != null && low.compareTo(high) >= 0) high = null;
      scope.put(current.withOrder(OrderKey.between(low, high)));
    }
    for (var id : roots) scope.created(copies.get(id));
  }

  private static UUID reverse(Map<UUID, UUID> copies, UUID copy) {
    for (var e : copies.entrySet()) if (e.getValue().equals(copy)) return e.getKey();
    throw new IllegalStateException();
  }

  @Override
  public String label() {
    return "Duplicate";
  }
}
