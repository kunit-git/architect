package dev.architect.profiles.model;

import dev.architect.model.generic.Diagram;
import dev.architect.model.generic.EdgeView;
import dev.architect.model.generic.NodeView;
import java.util.*;
import java.util.function.Consumer;

/**
 * Record-level changes between two model states (ADR 0011, PLAN_PROFILE.md §6.1): for each changed
 * item, diagram, node view or edge view its value before and after ({@code null} meaning absent),
 * and the profile binding when it changed. A delta is invertible and applies only while every
 * record, and the binding, still has its {@code before} value, so undo can never overwrite a later
 * edit or reinterpret records under a different profile environment.
 */
public record Delta(
    Change<Binding> binding,
    SortedMap<UUID, Change<dev.architect.model.generic.Item>> items,
    SortedMap<UUID, Change<Diagram>> diagrams,
    SortedMap<UUID, Change<NodeView>> nodes,
    SortedMap<UUID, Change<EdgeView>> edges) {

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

  public static final Delta EMPTY =
      new Delta(null, new TreeMap<>(), new TreeMap<>(), new TreeMap<>(), new TreeMap<>());

  public Delta {
    if (binding != null && (binding.before() == null || binding.after() == null))
      throw new IllegalArgumentException("A model always has a binding");
    items = Collections.unmodifiableSortedMap(new TreeMap<>(items));
    diagrams = Collections.unmodifiableSortedMap(new TreeMap<>(diagrams));
    nodes = Collections.unmodifiableSortedMap(new TreeMap<>(nodes));
    edges = Collections.unmodifiableSortedMap(new TreeMap<>(edges));
  }

  /** The changes that turn {@code before} into {@code after}; linear in the model size. */
  public static Delta between(Snapshot before, Snapshot after) {
    return new Delta(
        before.binding().equals(after.binding())
            ? null
            : new Change<>(before.binding(), after.binding()),
        diff(before.itemMap(), after.itemMap()),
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
    return binding == null
        && items.isEmpty()
        && diagrams.isEmpty()
        && nodes.isEmpty()
        && edges.isEmpty();
  }

  /** Number of changed records, the binding counting as one. */
  public int size() {
    return (binding == null ? 0 : 1) + items.size() + diagrams.size() + nodes.size() + edges.size();
  }

  public Delta inverse() {
    return new Delta(
        binding == null ? null : binding.inverse(),
        invert(items),
        invert(diagrams),
        invert(nodes),
        invert(edges));
  }

  private static <T> SortedMap<UUID, Change<T>> invert(SortedMap<UUID, Change<T>> changes) {
    var out = new TreeMap<UUID, Change<T>>();
    changes.forEach((id, change) -> out.put(id, change.inverse()));
    return out;
  }

  /** The IDs of all changed records, sorted. */
  public SortedSet<UUID> changedIds() {
    var ids = new TreeSet<UUID>();
    ids.addAll(items.keySet());
    ids.addAll(diagrams.keySet());
    ids.addAll(nodes.keySet());
    ids.addAll(edges.keySet());
    return Collections.unmodifiableSortedSet(ids);
  }

  /**
   * IDs of records whose current value differs from this delta's {@code before}, sorted; the model
   * ID stands for a binding that changed since.
   */
  public SortedSet<UUID> conflictsWith(Snapshot snapshot) {
    var conflicts = new TreeSet<UUID>();
    if (binding != null && !binding.before().equals(snapshot.binding()))
      conflicts.add(snapshot.modelId());
    check(items, snapshot.itemMap(), conflicts);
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

  /** Applies this delta; fails if any record or the binding no longer has its before value. */
  public Snapshot applyTo(Snapshot snapshot) {
    var conflicts = conflictsWith(snapshot);
    if (!conflicts.isEmpty())
      throw new IllegalStateException("Records changed since the delta was computed: " + conflicts);
    if (isEmpty()) return snapshot;
    var b = snapshot.edit();
    if (binding != null) b.binding(binding.after());
    apply(edges, b::put, b::removeView);
    apply(nodes, b::put, b::removeView);
    apply(diagrams, b::put, b::removeDiagram);
    apply(items, b::put, b::removeItem);
    return b.build();
  }

  private static <T> void apply(
      Map<UUID, Change<T>> changes, Consumer<T> put, Consumer<UUID> remove) {
    changes.forEach(
        (id, change) -> {
          if (change.after() == null) remove.accept(id);
          else put.accept(change.after());
        });
  }

  /** This delta followed by {@code next}; records that end where they started are dropped. */
  public Delta then(Delta next) {
    Change<Binding> combined;
    if (binding == null) combined = next.binding;
    else if (next.binding == null) combined = binding;
    else
      combined =
          binding.before().equals(next.binding.after())
              ? null
              : new Change<>(binding.before(), next.binding.after());
    return new Delta(
        combined,
        compose(items, next.items),
        compose(diagrams, next.diagrams),
        compose(nodes, next.nodes),
        compose(edges, next.edges));
  }

  private static <T> SortedMap<UUID, Change<T>> compose(
      Map<UUID, Change<T>> first, Map<UUID, Change<T>> second) {
    var out = new TreeMap<UUID, Change<T>>(first);
    second.forEach(
        (id, change) -> {
          var earlier = out.get(id);
          var before = earlier == null ? change.before() : earlier.before();
          if (Objects.equals(before, change.after())) out.remove(id);
          else out.put(id, new Change<>(before, change.after()));
        });
    return out;
  }
}
