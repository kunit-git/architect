package dev.architect.commands.generic;

import dev.architect.model.OrderKey;
import dev.architect.model.generic.Item;
import dev.architect.model.generic.Value;
import dev.architect.profiles.*;
import dev.architect.profiles.model.Names;
import java.util.*;

/**
 * Copies items with their owned subtrees, by descriptors (docs/architecture.md, ADR 0009).
 * References between copied items are remapped to the copies and references to other items are
 * kept, so copying a source copies its outgoing connections with their external targets, while
 * incoming connections are not copied. Items referring to a copied item through a reference
 * declared {@code onCopy: copy} (a message enclosed by a copied fragment) are copied too, even when
 * they are owned outside the subtree; their copies keep the original's owner unless it was copied
 * as well. Identified members get new member IDs. Diagrams owned by copied items are copied with
 * their views, which show the copies. A root copy whose name a sibling of its stereotype already
 * has is named "name copy", "name copy 2", …; connections keep their names. Copies lose an imported
 * item's interchange identity, which names the original. Copies get the next value of each sequence
 * they hold ({@link Sequences}), so identifiers are never duplicated. Each copy root goes to {@code
 * owner}, or stays with its original's owner when that is null, directly after the original in its
 * order group. {@code rootIds} may choose the IDs of root copies (by original), so that later edits
 * of the same transaction can name them, for example to show them on a diagram.
 */
public record DuplicateItems(Set<UUID> items, UUID owner, Map<UUID, UUID> rootIds) implements Edit {
  public DuplicateItems {
    items = Collections.unmodifiableSortedSet(new TreeSet<>(items));
    rootIds = rootIds == null ? Map.of() : Map.copyOf(rootIds);
  }

  public DuplicateItems(Set<UUID> items, UUID owner) {
    this(items, owner, Map.of());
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
    for (var id : copied)
      copies.put(
          id,
          roots.contains(id) && rootIds.containsKey(id)
              ? scope.claim(rootIds.get(id))
              : scope.newId());
    var created = new ArrayList<Item>();
    var memberIds = new HashMap<UUID, UUID>();
    for (var id : copied) {
      var original = s.item(id).orElseThrow();
      var copy = Values.remap(env, original, copies, scope::newId);
      copy = copy.withExtensions(Support.withoutIdentity(copy.extensions()));
      for (var v : original.values().keySet())
        mapMembers(original.values().get(v), copy.values().get(v), memberIds);
      if (roots.contains(id)) {
        var target = owner != null ? owner : original.ownerId();
        if (owner != null) copy = copy.withOwner(owner, null);
        copy = named(scope, copy, target, created);
      }
      copy = Sequences.renumber(env, scope.snapshot().with(created), copy);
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
    for (var id : copied)
      for (var diagram : new TreeSet<>(index.diagrams(id))) {
        var d = s.diagrams().get(diagram);
        Support.copyDiagram(scope, d, scope.newId(), copies.get(id), d.name(), copies, memberIds);
      }
    for (var id : roots) scope.created(copies.get(id));
  }

  /** A root copy's name, made unique among the target's children of its stereotype. */
  private static Item named(EditScope scope, Item copy, UUID target, List<Item> pending) {
    var env = scope.env();
    if (env.isConnection(copy.stereotype())) return copy;
    var key = Names.writableName(env, copy).orElse(null);
    if (key == null || !(copy.values().get(key) instanceof Value.Text t) || t.value().isEmpty())
      return copy;
    var taken = new HashSet<String>();
    for (var child : scope.index().children(target)) {
      var sibling = scope.item(child).orElse(null);
      if (sibling != null
          && !sibling.id().equals(copy.id())
          && sibling.stereotype().equals(copy.stereotype())
          && sibling.values().get(key) instanceof Value.Text n) taken.add(n.value());
    }
    for (var sibling : pending)
      if (Objects.equals(target, sibling.ownerId())
          && sibling.stereotype().equals(copy.stereotype())
          && sibling.values().get(key) instanceof Value.Text n) taken.add(n.value());
    var name = Support.uniqueCopyName(t.value(), taken);
    return name.equals(t.value()) ? copy : copy.with(key, new Value.Text(name));
  }

  /** Records which member IDs of a copied value correspond to the original's. */
  private static void mapMembers(Value original, Value copy, Map<UUID, UUID> out) {
    if (original instanceof Value.Struct a && copy instanceof Value.Struct b) {
      if (a.memberId() != null && b.memberId() != null) out.put(a.memberId(), b.memberId());
      for (var k : a.fields().keySet()) mapMembers(a.fields().get(k), b.fields().get(k), out);
    } else if (original instanceof Value.Many a
        && copy instanceof Value.Many b
        && a.values().size() == b.values().size())
      for (int i = 0; i < a.values().size(); i++)
        mapMembers(a.values().get(i), b.values().get(i), out);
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
