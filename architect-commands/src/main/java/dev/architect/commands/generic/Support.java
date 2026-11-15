package dev.architect.commands.generic;

import dev.architect.model.Extensions;
import dev.architect.model.OrderKey;
import dev.architect.model.generic.Diagram;
import dev.architect.model.generic.EdgeView;
import dev.architect.model.generic.Item;
import dev.architect.model.generic.NodeView;
import dev.architect.model.generic.Value;
import dev.architect.model.generic.ValuePath;
import dev.architect.profiles.*;
import dev.architect.profiles.model.*;
import dev.architect.profiles.views.ViewSpecs;
import java.util.*;

/**
 * Shared edit steps: order keys, view repair after a connection end moved, view removal, nesting
 * assignments.
 */
final class Support {
  private Support() {}

  /** True when the reference {@code key} of the item names {@code target} (one of its values). */
  static boolean assigned(EditScope scope, UUID item, String key, UUID target) {
    var current = scope.require(item).values().get(key);
    var ref = new Value.Ref(target);
    return current instanceof Value.Many m ? m.values().contains(ref) : ref.equals(current);
  }

  /**
   * A nesting rule's {@code sets}: the reference names {@code target}, the only value of a single
   * reference or one more value of a many-valued one.
   */
  static void assign(EditScope scope, UUID item, String key, UUID target) {
    if (assigned(scope, item, key, target)) return;
    var ref = new Value.Ref(target);
    Value value = ref;
    if (many(scope, item, key)) {
      var values = new ArrayList<Value>();
      if (scope.require(item).values().get(key) instanceof Value.Many m) values.addAll(m.values());
      values.add(ref);
      value = new Value.Many(values);
    }
    new SetValue(item, ValuePath.of(key), value).execute(scope);
  }

  /** Undoes {@link #assign}: the reference no longer names {@code target}. */
  static void unassign(EditScope scope, UUID item, String key, UUID target) {
    if (!assigned(scope, item, key, target)) return;
    Value value = null;
    if (scope.require(item).values().get(key) instanceof Value.Many m) {
      var values = new ArrayList<>(m.values());
      values.remove(new Value.Ref(target));
      if (!values.isEmpty()) value = new Value.Many(values);
    }
    new SetValue(item, ValuePath.of(key), value).execute(scope);
  }

  static boolean many(EditScope scope, UUID item, String key) {
    return scope
        .env()
        .property(scope.require(item).stereotype(), key)
        .map(PropertyDescriptor::many)
        .orElse(false);
  }

  /** {@code item} with an order key after the last other member of its group, if it is ordered. */
  static Item appendOrder(EditScope scope, Item item) {
    var group = Ordering.scope(scope.env(), scope.snapshot(), item);
    if (group.isEmpty()) return item.order() == null ? item : item.withOrder(null);
    OrderKey last = null;
    for (var member : scope.index().ordered(group.get()))
      if (!member.id().equals(item.id()) && member.order() != null) last = member.order();
    return item.withOrder(OrderKey.between(last, null));
  }

  /**
   * {@code after} keyed for its group: unchanged when it stays in the group it had as {@code
   * before}, appended to the end of a new group otherwise, without a key when it is not ordered.
   */
  static Item rekey(EditScope scope, Snapshot was, Item before, Item after) {
    var group = Ordering.scope(scope.env(), scope.snapshot(), after);
    if (group.isEmpty()) return after.order() == null ? after : after.withOrder(null);
    var old =
        before == null
            ? Optional.<Ordering.Scope>empty()
            : Ordering.scope(was.environment(), was, before);
    if (after.order() != null && old.equals(group)) return after;
    return appendOrder(scope, after);
  }

  /** True if {@code ancestor} is {@code id} or owns it, directly or indirectly. */
  static boolean owns(Snapshot s, UUID ancestor, UUID id) {
    var seen = new HashSet<UUID>();
    for (var current = s.item(id); current.isPresent() && seen.add(current.get().id()); ) {
      if (current.get().id().equals(ancestor)) return true;
      var owner = current.get().ownerId();
      current = owner == null ? Optional.empty() : s.item(owner);
    }
    return false;
  }

  /** The absolute top-left corner of a node view, adding up the bounds of its parents. */
  static dev.architect.model.Point absolute(Snapshot s, UUID view) {
    var x = java.math.BigDecimal.ZERO;
    var y = java.math.BigDecimal.ZERO;
    var seen = new HashSet<UUID>();
    for (var n = s.nodes().get(view);
        n != null && seen.add(n.id());
        n = n.parentId() == null ? null : s.nodes().get(n.parentId())) {
      x = x.add(n.bounds().x());
      y = y.add(n.bounds().y());
    }
    return new dev.architect.model.Point(x, y);
  }

  /** The item a node or edge view shows, or null. */
  static UUID shown(Snapshot s, UUID view) {
    var n = s.nodes().get(view);
    if (n != null) return n.itemId();
    var e = s.edges().get(view);
    return e == null ? null : e.itemId();
  }

  /** A view of {@code item} on {@code diagram}: node views first, then edge views, by ID. */
  static Optional<UUID> viewOf(Snapshot s, UUID diagram, UUID item) {
    var nodes =
        s.nodes().values().stream()
            .filter(n -> n.diagramId().equals(diagram) && n.itemId().equals(item))
            .map(NodeView::id)
            .sorted()
            .findFirst();
    if (nodes.isPresent()) return nodes;
    return s.edges().values().stream()
        .filter(e -> e.diagramId().equals(diagram) && e.itemId().equals(item))
        .map(EdgeView::id)
        .sorted()
        .findFirst();
  }

  /**
   * After an end of {@code connection} changed: each edge end that no longer shows its endpoint is
   * moved to a view of the new endpoint on the same diagram, or the edge view is removed when there
   * is none, together with the edges attached to it (ADR 0009 retargeting; docs/architecture.md).
   */
  static void repairEdges(EditScope scope, UUID connection) {
    var item = scope.item(connection);
    if (item.isEmpty()) return;
    var resolved = Connections.ends(scope.env(), item.get());
    var obsolete = new TreeSet<UUID>();
    for (var viewId : new TreeSet<>(scope.index().views(connection))) {
      var edge = scope.snapshot().edges().get(viewId);
      if (edge == null) continue;
      var ends = new ArrayList<EdgeView.End>();
      boolean keep = true;
      for (var end : edge.ends()) {
        var target =
            resolved.stream()
                .filter(
                    r ->
                        r.role().equals(end.role()) && Objects.equals(r.memberId(), end.memberId()))
                .map(Connections.End::target)
                .findFirst();
        if (target.isEmpty()) {
          keep = false;
          break;
        }
        if (target.get().equals(shown(scope.snapshot(), end.viewId()))) {
          ends.add(end);
          continue;
        }
        var replacement = viewOf(scope.snapshot(), edge.diagramId(), target.get());
        if (replacement.isEmpty() || replacement.get().equals(edge.id())) {
          keep = false;
          break;
        }
        ends.add(end.withView(replacement.get()));
      }
      if (!keep) obsolete.add(edge.id());
      else if (!ends.equals(edge.ends())) {
        var moved = edge.withEnds(ends);
        scope.put(edge.hub() == null ? moved.withPoints(List.of()) : moved);
      }
    }
    removeViews(scope, obsolete);
  }

  /**
   * Removes node and edge views and the edges attached to any of them. A node view nested in a
   * removed one shows an item that still exists, so it is lifted to the removed view's parent with
   * its absolute position kept.
   */
  static void removeViews(EditScope scope, Collection<UUID> views) {
    var queue = new ArrayDeque<UUID>(views);
    var removed = new HashSet<UUID>();
    while (!queue.isEmpty()) {
      var v = queue.pop();
      if (removed.add(v)) queue.addAll(scope.index().attached(v));
    }
    var nodes = scope.snapshot().nodes();
    var lifted = new TreeMap<UUID, NodeView>();
    for (var n : nodes.values()) {
      if (removed.contains(n.id()) || n.parentId() == null || !removed.contains(n.parentId()))
        continue;
      var bounds = n.bounds();
      var parent = nodes.get(n.parentId());
      while (parent != null && removed.contains(parent.id())) {
        bounds = bounds.translate(parent.bounds().x(), parent.bounds().y());
        parent = parent.parentId() == null ? null : nodes.get(parent.parentId());
      }
      lifted.put(n.id(), n.withParent(parent == null ? null : parent.id(), bounds));
    }
    for (var v : new TreeSet<>(removed)) scope.removeView(v);
    lifted.values().forEach(scope::put);
  }

  /** {@code name}, or "name copy", "name copy 2", … when {@code taken} has it. */
  static String uniqueCopyName(String name, Set<String> taken) {
    if (!taken.contains(name)) return name;
    var candidate = name + " copy";
    for (int n = 2; taken.contains(candidate); n++) candidate = name + " copy " + n;
    return candidate;
  }

  /**
   * Copies diagram {@code d} as {@code copyId} owned by {@code owner} and named {@code name}, with
   * its views. Views show the copy of their item when {@code items} maps it, otherwise the same
   * item; {@code members} maps structured member IDs of copied items. Edge views whose end views
   * are not copied are left out.
   */
  static void copyDiagram(
      EditScope scope,
      Diagram d,
      UUID copyId,
      UUID owner,
      String name,
      Map<UUID, UUID> items,
      Map<UUID, UUID> members) {
    var s = scope.snapshot();
    // A table's or matrix's scope and rows follow the copied elements.
    var extensions =
        ViewSpecs.remap(withoutIdentity(d.extensions()), id -> items.getOrDefault(id, id));
    var copy = new Diagram(copyId, owner, d.type(), name, extensions);
    scope.put(copy);
    var views = new TreeSet<>(scope.index().diagramViews(d.id()));
    var ids = new HashMap<UUID, UUID>();
    for (var v : views) ids.put(v, scope.newId());
    for (var v : views) {
      var n = s.nodes().get(v);
      if (n == null) continue;
      scope.put(
          new NodeView(
              ids.get(v),
              copyId,
              items.getOrDefault(n.itemId(), n.itemId()),
              n.presentation(),
              n.parentId() == null ? null : ids.get(n.parentId()),
              n.bounds(),
              n.style(),
              n.extensions(),
              n.labels()));
    }
    for (var v : views) {
      var e = s.edges().get(v);
      if (e == null) continue;
      var ends = new ArrayList<EdgeView.End>();
      boolean complete = true;
      for (var end : e.ends()) {
        var view = ids.get(end.viewId());
        if (view == null) complete = false;
        else
          ends.add(
              new EdgeView.End(
                  view,
                  end.role(),
                  end.memberId() == null
                      ? null
                      : members.getOrDefault(end.memberId(), end.memberId())));
      }
      if (!complete) continue;
      scope.put(
          new EdgeView(
              ids.get(v),
              copyId,
              items.getOrDefault(e.itemId(), e.itemId()),
              e.presentation(),
              ends,
              e.points(),
              e.hub(),
              e.style(),
              e.extensions(),
              e.labels()));
    }
  }

  /** The interchange identity names the original in a file; a copy is a new item. */
  static Extensions withoutIdentity(Extensions extensions) {
    if (!extensions.values().containsKey(INTERCHANGE_KEY)) return extensions;
    var values = new TreeMap<>(extensions.values());
    values.remove(INTERCHANGE_KEY);
    return Extensions.of(values);
  }

  /** The extension holding an imported item's external identity (architect-interchange). */
  static final String INTERCHANGE_KEY = "architect:interchange";
}
