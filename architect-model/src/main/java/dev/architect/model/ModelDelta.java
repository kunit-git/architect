package dev.architect.model;

import java.util.*;
import java.util.function.BiConsumer;

/**
 * Record-level changes between two model states: for each changed element, diagram, node view or
 * edge view, its value before and after ({@code null} meaning absent). A delta is invertible and is
 * applied only when every record still has its {@code before} value, so undoing a transaction can
 * never overwrite a later edit.
 */
public record ModelDelta(
    SortedMap<UUID, Change<Element>> elements,
    SortedMap<UUID, Change<Diagram>> diagrams,
    SortedMap<UUID, Change<DiagramNode>> nodes,
    SortedMap<UUID, Change<DiagramEdge>> edges) {

  /** One record's value before and after; at least one side is present and they differ. */
  public record Change<T>(T before, T after) {
    public Change {
      if (before == null && after == null) throw new IllegalArgumentException("Empty change");
      if (Objects.equals(before, after)) throw new IllegalArgumentException("Unchanged record");
    }

    public boolean isAddition() {
      return before == null;
    }

    public boolean isRemoval() {
      return after == null;
    }

    public Change<T> inverse() {
      return new Change<>(after, before);
    }
  }

  public static final ModelDelta EMPTY =
      new ModelDelta(new TreeMap<>(), new TreeMap<>(), new TreeMap<>(), new TreeMap<>());

  public ModelDelta {
    elements = Collections.unmodifiableSortedMap(new TreeMap<>(elements));
    diagrams = Collections.unmodifiableSortedMap(new TreeMap<>(diagrams));
    nodes = Collections.unmodifiableSortedMap(new TreeMap<>(nodes));
    edges = Collections.unmodifiableSortedMap(new TreeMap<>(edges));
  }

  /** The changes that turn {@code before} into {@code after}; linear in the model size. */
  public static ModelDelta between(ModelSnapshot before, ModelSnapshot after) {
    return new ModelDelta(
        diff(before.elements(), after.elements()),
        diff(before.diagrams(), after.diagrams()),
        diff(before.nodes(), after.nodes()),
        diff(before.edges(), after.edges()));
  }

  private static <T> SortedMap<UUID, Change<T>> diff(Map<UUID, T> before, Map<UUID, T> after) {
    var out = new TreeMap<UUID, Change<T>>();
    after.forEach(
        (id, value) -> {
          var old = before.get(id);
          if (!value.equals(old)) out.put(id, new Change<>(old, value));
        });
    before.forEach(
        (id, value) -> {
          if (!after.containsKey(id)) out.put(id, new Change<>(value, null));
        });
    return out;
  }

  public boolean isEmpty() {
    return elements.isEmpty() && diagrams.isEmpty() && nodes.isEmpty() && edges.isEmpty();
  }

  /** Number of changed records. */
  public int size() {
    return elements.size() + diagrams.size() + nodes.size() + edges.size();
  }

  public ModelDelta inverse() {
    return new ModelDelta(invert(elements), invert(diagrams), invert(nodes), invert(edges));
  }

  private static <T> SortedMap<UUID, Change<T>> invert(SortedMap<UUID, Change<T>> changes) {
    var out = new TreeMap<UUID, Change<T>>();
    changes.forEach((id, change) -> out.put(id, change.inverse()));
    return out;
  }

  /** The IDs of all changed records, sorted. */
  public SortedSet<UUID> changedIds() {
    var ids = new TreeSet<UUID>();
    ids.addAll(elements.keySet());
    ids.addAll(diagrams.keySet());
    ids.addAll(nodes.keySet());
    ids.addAll(edges.keySet());
    return Collections.unmodifiableSortedSet(ids);
  }

  /** IDs of records whose current value differs from this delta's {@code before}, sorted. */
  public SortedSet<UUID> conflictsWith(ModelSnapshot snapshot) {
    var conflicts = new TreeSet<UUID>();
    check(elements, snapshot.elements(), conflicts);
    check(diagrams, snapshot.diagrams(), conflicts);
    check(nodes, snapshot.nodes(), conflicts);
    check(edges, snapshot.edges(), conflicts);
    return conflicts;
  }

  private static <T> void check(
      Map<UUID, Change<T>> changes, Map<UUID, T> current, Set<UUID> conflicts) {
    changes.forEach(
        (id, change) -> {
          if (!Objects.equals(change.before(), current.get(id))) conflicts.add(id);
        });
  }

  /**
   * Applies this delta. Fails without producing a snapshot if any record no longer has its {@code
   * before} value.
   */
  public ModelSnapshot applyTo(ModelSnapshot snapshot) {
    var conflicts = conflictsWith(snapshot);
    if (!conflicts.isEmpty())
      throw new IllegalStateException("Records changed since the delta was computed: " + conflicts);
    if (isEmpty()) return snapshot;
    var builder = snapshot.edit();
    apply(edges, builder::put, builder::removeView);
    apply(nodes, builder::put, builder::removeView);
    apply(diagrams, builder::put, builder::removeDiagram);
    apply(elements, builder::put, builder::removeElement);
    return builder.build();
  }

  private static <T> void apply(
      Map<UUID, Change<T>> changes,
      java.util.function.Consumer<T> put,
      java.util.function.Consumer<UUID> remove) {
    changes.forEach(
        (id, change) -> {
          if (change.after() == null) remove.accept(id);
          else put.accept(change.after());
        });
  }

  /**
   * This delta followed by {@code next}: per record, the first {@code before} and the last {@code
   * after}; records that end where they started are dropped.
   */
  public ModelDelta then(ModelDelta next) {
    return new ModelDelta(
        compose(elements, next.elements),
        compose(diagrams, next.diagrams),
        compose(nodes, next.nodes),
        compose(edges, next.edges));
  }

  private static <T> SortedMap<UUID, Change<T>> compose(
      Map<UUID, Change<T>> first, Map<UUID, Change<T>> second) {
    var out = new TreeMap<UUID, Change<T>>(first);
    BiConsumer<UUID, Change<T>> merge =
        (id, change) -> {
          var earlier = out.get(id);
          var before = earlier == null ? change.before() : earlier.before();
          if (Objects.equals(before, change.after())) out.remove(id);
          else out.put(id, new Change<>(before, change.after()));
        };
    second.forEach(merge);
    return out;
  }
}
