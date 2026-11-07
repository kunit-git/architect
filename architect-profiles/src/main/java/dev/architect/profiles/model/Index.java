package dev.architect.profiles.model;

import dev.architect.model.generic.Diagram;
import dev.architect.model.generic.EdgeView;
import dev.architect.model.generic.Item;
import dev.architect.model.generic.NodeView;
import dev.architect.model.generic.Value;
import dev.architect.model.generic.ValuePath;
import dev.architect.profiles.*;
import java.util.*;

/**
 * Derived lookups over one {@link Snapshot}, all from descriptors (docs/architecture.md): items by
 * owner, incoming references with their paths and policies, connection ends (owner-derived ones
 * included), order groups, diagrams by owner, views by item and by diagram, and edge views attached
 * to a view. An index is immutable; {@link #apply} returns an updated copy whose cost is
 * proportional to the delta, unless the binding changed, which reinterprets every record and
 * rebuilds it. Indexes are never persisted.
 */
public final class Index {
  /** A reference to a target held at {@code path} of item {@code source}. */
  public record Usage(UUID source, ValuePath path, Values.Reference reference)
      implements Comparable<Usage> {
    @Override
    public int compareTo(Usage other) {
      int c = source.compareTo(other.source);
      return c != 0 ? c : path.toString().compareTo(other.path.toString());
    }
  }

  /** An end of {@code connection} whose endpoint is the indexed item. */
  public record EndUse(UUID connection, Connections.End end) implements Comparable<EndUse> {
    @Override
    public int compareTo(EndUse other) {
      int c = connection.compareTo(other.connection);
      if (c != 0) return c;
      c = end.role().compareTo(other.end.role());
      return c != 0
          ? c
          : String.valueOf(end.memberId()).compareTo(String.valueOf(other.end.memberId()));
    }
  }

  private final Multi<UUID, UUID> children;
  private final Multi<UUID, Usage> incoming;
  private final Multi<UUID, EndUse> ends;
  private final Multi<Ordering.Scope, UUID> groups;
  private final Multi<UUID, UUID> diagramsByOwner;
  private final Multi<UUID, UUID> views;
  private final Multi<UUID, UUID> diagramViews;
  private final Multi<UUID, UUID> attached;
  private final Multi<UUID, UUID> members;
  private final Snapshot snapshot;

  private Index(Builder b) {
    children = b.children;
    incoming = b.incoming;
    ends = b.ends;
    groups = b.groups;
    diagramsByOwner = b.diagramsByOwner;
    views = b.views;
    diagramViews = b.diagramViews;
    attached = b.attached;
    members = b.members;
    snapshot = b.snapshot;
  }

  public static Index of(Snapshot snapshot) {
    var b = new Builder(null, snapshot);
    for (var i : snapshot.itemMap().values()) b.item(i, snapshot, true);
    for (var d : snapshot.diagrams().values()) b.diagram(d, true);
    for (var n : snapshot.nodes().values()) b.node(n, true);
    for (var e : snapshot.edges().values()) b.edge(e, true);
    b.freeze();
    return new Index(b);
  }

  /**
   * The index of {@code next}, reached from this index's snapshot by {@code delta}. An item's order
   * group can depend on its owner's stereotype (a derivable role), so changes are indexed against
   * the snapshot they belong to.
   */
  public Index apply(Delta delta, Snapshot next) {
    if (delta.isEmpty()) return this;
    if (delta.binding() != null) return of(next);
    var b = new Builder(this, next);
    // Remove before-values first: a group key of an unchanged sibling never depends on them.
    for (var c : delta.items().values())
      if (c.before() != null) b.item(c.before(), snapshot, false);
    for (var c : delta.items().values()) if (c.after() != null) b.item(c.after(), next, true);
    for (var c : delta.diagrams().values()) {
      if (c.before() != null) b.diagram(c.before(), false);
      if (c.after() != null) b.diagram(c.after(), true);
    }
    for (var c : delta.nodes().values()) {
      if (c.before() != null) b.node(c.before(), false);
      if (c.after() != null) b.node(c.after(), true);
    }
    for (var c : delta.edges().values()) {
      if (c.before() != null) b.edge(c.before(), false);
      if (c.after() != null) b.edge(c.after(), true);
    }
    b.freeze();
    return new Index(b);
  }

  /** IDs of the items {@code owner} owns. */
  public Set<UUID> children(UUID owner) {
    return children.get(owner);
  }

  /** References to {@code target}, by referrer and path. */
  public SortedSet<Usage> incoming(UUID target) {
    return (SortedSet<Usage>) incoming.get(target);
  }

  /** Connection ends whose endpoint is {@code target}, owner-derived ends included. */
  public SortedSet<EndUse> ends(UUID target) {
    return (SortedSet<EndUse>) ends.get(target);
  }

  /** The members of an order group, in order. */
  public List<Item> ordered(Ordering.Scope scope) {
    return groups.get(scope).stream()
        .map(id -> snapshot.item(id).orElseThrow())
        .sorted(Ordering.ORDER)
        .toList();
  }

  public Set<UUID> diagrams(UUID owner) {
    return diagramsByOwner.get(owner);
  }

  /** Node and edge views showing {@code item}. */
  public Set<UUID> views(UUID item) {
    return views.get(item);
  }

  /** Node and edge views of {@code diagram}. */
  public Set<UUID> diagramViews(UUID diagram) {
    return diagramViews.get(diagram);
  }

  /** The items holding a structured member with ID {@code member}: one, unless IDs collide. */
  public Set<UUID> memberOwners(UUID member) {
    return members.get(member);
  }

  /** Edge views with an end attached to the node or edge view {@code view}. */
  public Set<UUID> attached(UUID view) {
    return attached.get(view);
  }

  private static final class Builder {
    final Snapshot snapshot;
    final Multi<UUID, UUID> children;
    final Multi<UUID, Usage> incoming;
    final Multi<UUID, EndUse> ends;
    final Multi<Ordering.Scope, UUID> groups;
    final Multi<UUID, UUID> diagramsByOwner;
    final Multi<UUID, UUID> views;
    final Multi<UUID, UUID> diagramViews;
    final Multi<UUID, UUID> attached;
    final Multi<UUID, UUID> members;

    Builder(Index base, Snapshot snapshot) {
      this.snapshot = snapshot;
      children = Multi.from(base == null ? null : base.children, false);
      incoming = Multi.from(base == null ? null : base.incoming, true);
      ends = Multi.from(base == null ? null : base.ends, true);
      groups = Multi.from(base == null ? null : base.groups, false);
      diagramsByOwner = Multi.from(base == null ? null : base.diagramsByOwner, false);
      views = Multi.from(base == null ? null : base.views, false);
      diagramViews = Multi.from(base == null ? null : base.diagramViews, false);
      attached = Multi.from(base == null ? null : base.attached, false);
      members = Multi.from(base == null ? null : base.members, false);
    }

    void item(Item item, Snapshot in, boolean add) {
      var env = in.environment();
      if (item.ownerId() != null) children.update(item.ownerId(), item.id(), add);
      if (env.stereotype(item.stereotype()).isPresent()) {
        for (var r : Values.references(env, item))
          incoming.update(r.target(), new Usage(item.id(), r.path(), r), add);
        for (var e : Connections.ends(env, item))
          ends.update(e.target(), new EndUse(item.id(), e), add);
      }
      Ordering.scope(env, in, item).ifPresent(s -> groups.update(s, item.id(), add));
      for (var v : item.values().values()) memberIds(v, item.id(), add);
    }

    private void memberIds(Value value, UUID item, boolean add) {
      switch (value) {
        case Value.Many m -> m.values().forEach(v -> memberIds(v, item, add));
        case Value.Struct s -> {
          if (s.memberId() != null) members.update(s.memberId(), item, add);
          s.fields().values().forEach(v -> memberIds(v, item, add));
        }
        default -> {}
      }
    }

    void diagram(Diagram d, boolean add) {
      diagramsByOwner.update(d.ownerId(), d.id(), add);
    }

    void node(NodeView n, boolean add) {
      views.update(n.itemId(), n.id(), add);
      diagramViews.update(n.diagramId(), n.id(), add);
    }

    void edge(EdgeView e, boolean add) {
      views.update(e.itemId(), e.id(), add);
      diagramViews.update(e.diagramId(), e.id(), add);
      for (var v : new LinkedHashSet<>(e.endViews())) attached.update(v, e.id(), add);
    }

    void freeze() {
      for (var m :
          List.of(
              children, incoming, ends, diagramsByOwner, views, diagramViews, attached, members))
        m.freeze();
      groups.freeze();
    }
  }

  /**
   * A map of sets copied on write: a derived builder shares the base's sets and copies only the
   * ones it changes, so an index update costs the size of the delta plus one map copy.
   */
  private static final class Multi<K, V> {
    private final Map<K, Set<V>> map;
    private final Set<K> owned = new HashSet<>();
    private final boolean sorted;
    private boolean frozen;

    private Multi(Map<K, Set<V>> map, boolean sorted) {
      this.map = map;
      this.sorted = sorted;
    }

    static <K, V> Multi<K, V> from(Multi<K, V> base, boolean sorted) {
      return new Multi<>(base == null ? new HashMap<>() : new HashMap<>(base.map), sorted);
    }

    void update(K key, V value, boolean add) {
      if (frozen) throw new IllegalStateException("Frozen");
      var set = map.get(key);
      if (!owned.contains(key)) {
        Set<V> copy = sorted ? new TreeSet<>() : new HashSet<>();
        if (set != null) copy.addAll(set);
        set = copy;
        map.put(key, set);
        owned.add(key);
      }
      if (add) set.add(value);
      else set.remove(value);
      if (set.isEmpty()) {
        map.remove(key);
        owned.remove(key);
      }
    }

    void freeze() {
      for (var key : owned) {
        var set = map.get(key);
        map.put(
            key,
            sorted
                ? Collections.unmodifiableSortedSet((SortedSet<V>) set)
                : Collections.unmodifiableSet(set));
      }
      owned.clear();
      frozen = true;
    }

    Set<V> get(K key) {
      var set = map.get(key);
      if (set != null) return set;
      return sorted ? Collections.emptySortedSet() : Set.of();
    }
  }
}
