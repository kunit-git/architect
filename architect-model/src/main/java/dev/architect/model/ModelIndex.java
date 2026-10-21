package dev.architect.model;

import java.util.*;

/**
 * Derived lookup structures over one snapshot: containment (elements and diagrams by owner), names,
 * incoming references, diagram usage and association-end IDs. An index is immutable; {@link #apply}
 * returns an updated copy that shares unchanged parts, so each model state can keep its own
 * consistent index. Indexes are never persisted; they are always derivable from the records.
 */
public final class ModelIndex {
  /** A reference to {@code targetId} held in {@code field} of element {@code sourceId}. */
  public record Usage(UUID sourceId, String field) implements Comparable<Usage> {
    @Override
    public int compareTo(Usage other) {
      int c = sourceId.compareTo(other.sourceId);
      return c != 0 ? c : field.compareTo(other.field);
    }
  }

  private final Map<UUID, Set<UUID>> children;
  private final Map<UUID, Set<UUID>> diagramsByOwner;
  private final Map<String, Set<UUID>> names;
  private final Map<UUID, Set<Usage>> incoming;
  private final Map<UUID, Set<UUID>> views;
  private final Map<UUID, Set<UUID>> diagramViews;
  private final Map<UUID, Set<UUID>> nodeEdges;
  private final Map<UUID, Set<UUID>> associationEnds;

  private ModelIndex(Builder b) {
    children = b.children.freeze();
    diagramsByOwner = b.diagramsByOwner.freeze();
    names = b.names.freeze();
    incoming = b.incoming.freeze();
    views = b.views.freeze();
    diagramViews = b.diagramViews.freeze();
    nodeEdges = b.nodeEdges.freeze();
    associationEnds = b.associationEnds.freeze();
  }

  public static ModelIndex of(ModelSnapshot snapshot) {
    var b = new Builder(null);
    snapshot.elements().values().forEach(e -> b.element(e, true));
    snapshot.diagrams().values().forEach(d -> b.diagram(d, true));
    snapshot.nodes().values().forEach(n -> b.node(n, true));
    snapshot.edges().values().forEach(e -> b.edge(e, true));
    return new ModelIndex(b);
  }

  /** The index of the state reached by applying {@code delta}; cost is proportional to it. */
  public ModelIndex apply(ModelDelta delta) {
    if (delta.isEmpty()) return this;
    var b = new Builder(this);
    delta.elements().values().forEach(c -> update(c, b::element));
    delta.diagrams().values().forEach(c -> update(c, b::diagram));
    delta.nodes().values().forEach(c -> update(c, b::node));
    delta.edges().values().forEach(c -> update(c, b::edge));
    return new ModelIndex(b);
  }

  private interface Indexer<T> {
    void index(T record, boolean add);
  }

  private static <T> void update(ModelDelta.Change<T> change, Indexer<T> indexer) {
    if (change.before() != null) indexer.index(change.before(), false);
    if (change.after() != null) indexer.index(change.after(), true);
  }

  /** IDs of elements owned directly by {@code ownerId} (unordered). */
  public Set<UUID> children(UUID ownerId) {
    return children.getOrDefault(ownerId, Set.of());
  }

  /** IDs of diagrams owned by {@code ownerId}. */
  public Set<UUID> diagrams(UUID ownerId) {
    return diagramsByOwner.getOrDefault(ownerId, Set.of());
  }

  /** IDs of elements and diagrams whose name is exactly {@code name}. */
  public Set<UUID> named(String name) {
    return names.getOrDefault(name, Set.of());
  }

  /**
   * IDs of elements and diagrams whose name contains {@code query}, compared case-insensitively
   * (locale-independent). Sorted by ID.
   */
  public SortedSet<UUID> search(String query) {
    var needle = query.toLowerCase(Locale.ROOT);
    var out = new TreeSet<UUID>();
    names.forEach(
        (name, ids) -> {
          if (name.toLowerCase(Locale.ROOT).contains(needle)) out.addAll(ids);
        });
    return out;
  }

  /** References held by other elements that point at {@code targetId}. */
  public Set<Usage> incoming(UUID targetId) {
    return incoming.getOrDefault(targetId, Set.of());
  }

  /** IDs of node and edge views that show element {@code elementId}, on any diagram. */
  public Set<UUID> views(UUID elementId) {
    return views.getOrDefault(elementId, Set.of());
  }

  /** IDs of node and edge views on diagram {@code diagramId}. */
  public Set<UUID> diagramViews(UUID diagramId) {
    return diagramViews.getOrDefault(diagramId, Set.of());
  }

  /** IDs of edge views attached to node view {@code nodeId}. */
  public Set<UUID> edgesAt(UUID nodeId) {
    return nodeEdges.getOrDefault(nodeId, Set.of());
  }

  /** The association that owns association end {@code endId}, if any. */
  public Optional<UUID> associationOfEnd(UUID endId) {
    return associationEnds.getOrDefault(endId, Set.of()).stream().findFirst();
  }

  /** The name an element is indexed and searched by, or null if it has none. */
  public static String nameOf(Element e) {
    if (!UmlRules.hasName(e.kind())) return null;
    var name = (String) ElementProperties.get(e, "name");
    return name.isEmpty() ? null : name;
  }

  @Override
  public boolean equals(Object o) {
    return o instanceof ModelIndex other
        && children.equals(other.children)
        && diagramsByOwner.equals(other.diagramsByOwner)
        && names.equals(other.names)
        && incoming.equals(other.incoming)
        && views.equals(other.views)
        && diagramViews.equals(other.diagramViews)
        && nodeEdges.equals(other.nodeEdges)
        && associationEnds.equals(other.associationEnds);
  }

  @Override
  public int hashCode() {
    return Objects.hash(children, names, incoming, views);
  }

  private static final class Builder {
    final Multi<UUID, UUID> children;
    final Multi<UUID, UUID> diagramsByOwner;
    final Multi<String, UUID> names;
    final Multi<UUID, Usage> incoming;
    final Multi<UUID, UUID> views;
    final Multi<UUID, UUID> diagramViews;
    final Multi<UUID, UUID> nodeEdges;
    final Multi<UUID, UUID> associationEnds;

    Builder(ModelIndex base) {
      children = new Multi<>(base == null ? null : base.children);
      diagramsByOwner = new Multi<>(base == null ? null : base.diagramsByOwner);
      names = new Multi<>(base == null ? null : base.names);
      incoming = new Multi<>(base == null ? null : base.incoming);
      views = new Multi<>(base == null ? null : base.views);
      diagramViews = new Multi<>(base == null ? null : base.diagramViews);
      nodeEdges = new Multi<>(base == null ? null : base.nodeEdges);
      associationEnds = new Multi<>(base == null ? null : base.associationEnds);
    }

    void element(Element e, boolean add) {
      if (e.ownerId() != null) children.update(e.ownerId(), e.id(), add);
      var name = nameOf(e);
      if (name != null) names.update(name, e.id(), add);
      for (var ref : e.references())
        incoming.update(ref.targetId(), new Usage(e.id(), ref.field()), add);
      if (e instanceof Association a)
        for (var end : a.ends()) associationEnds.update(end.id(), a.id(), add);
    }

    void diagram(Diagram d, boolean add) {
      diagramsByOwner.update(d.ownerId(), d.id(), add);
      names.update(d.name(), d.id(), add);
    }

    void node(DiagramNode n, boolean add) {
      views.update(n.elementId(), n.id(), add);
      diagramViews.update(n.diagramId(), n.id(), add);
    }

    void edge(DiagramEdge e, boolean add) {
      views.update(e.elementId(), e.id(), add);
      diagramViews.update(e.diagramId(), e.id(), add);
      nodeEdges.update(e.sourceId(), e.id(), add);
      nodeEdges.update(e.targetId(), e.id(), add);
    }
  }

  /** A multimap that copies a shared value set only the first time this builder changes it. */
  private static final class Multi<K, V> {
    private final HashMap<K, Set<V>> map;
    private final Set<K> owned = new HashSet<>();

    Multi(Map<K, Set<V>> base) {
      map = base == null ? new HashMap<>() : new HashMap<>(base);
    }

    void update(K key, V value, boolean add) {
      if (add) {
        mutable(key).add(value);
      } else if (map.containsKey(key)) {
        var set = mutable(key);
        set.remove(value);
        if (set.isEmpty()) {
          map.remove(key);
          owned.remove(key);
        }
      }
    }

    private Set<V> mutable(K key) {
      if (owned.add(key)) {
        var existing = map.get(key);
        var copy = existing == null ? new HashSet<V>() : new HashSet<>(existing);
        map.put(key, copy);
        return copy;
      }
      return map.get(key);
    }

    Map<K, Set<V>> freeze() {
      for (var key : owned) map.put(key, Collections.unmodifiableSet(map.get(key)));
      return Collections.unmodifiableMap(map);
    }
  }
}
