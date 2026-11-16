package dev.architect.profiles.model;

import dev.architect.model.generic.Diagram;
import dev.architect.model.generic.EdgeView;
import dev.architect.model.generic.Item;
import dev.architect.model.generic.ItemLookup;
import dev.architect.model.generic.NodeView;
import dev.architect.model.generic.Value;
import dev.architect.profiles.*;
import java.util.*;
import java.util.function.Supplier;

/**
 * Immutable content of a format-2 model (ADR 0011, ADR 0013): its profile {@link Binding}, items,
 * diagrams and views. A snapshot may be structurally invalid (after a merge, or a profile change
 * that is being checked); validation reports such states rather than the snapshot refusing them. It
 * is the {@link ItemLookup} the profile services evaluate against.
 */
public final class Snapshot implements ItemLookup {
  private final Binding binding;
  private final Map<UUID, Item> items;
  private final Map<UUID, Diagram> diagrams;
  private final Map<UUID, NodeView> nodes;
  private final Map<UUID, EdgeView> edges;
  private volatile List<Item> sorted;
  private volatile Map<UUID, List<Item>> children;

  private Snapshot(
      Binding binding,
      Map<UUID, Item> items,
      Map<UUID, Diagram> diagrams,
      Map<UUID, NodeView> nodes,
      Map<UUID, EdgeView> edges) {
    this.binding = Objects.requireNonNull(binding);
    this.items = Collections.unmodifiableMap(new HashMap<>(items));
    this.diagrams = Collections.unmodifiableMap(new HashMap<>(diagrams));
    this.nodes = Collections.unmodifiableMap(new HashMap<>(nodes));
    this.edges = Collections.unmodifiableMap(new HashMap<>(edges));
  }

  /**
   * A new model with only its root item, of the environment's root stereotype, named {@code name}
   * when the stereotype has a {@code name} property, and with the declared defaults.
   */
  public static Snapshot create(UUID modelId, String name, ProfileEnvironment environment) {
    return create(modelId, name, environment, UUID::randomUUID);
  }

  /** Creates the root with the supplied generator for structured member IDs. */
  public static Snapshot create(
      UUID modelId, String name, ProfileEnvironment environment, Supplier<UUID> ids) {
    var root = environment.rootStereotype();
    var values = new TreeMap<String, Value>();
    for (var p : environment.properties(root))
      if (p.defaultValue() != null && !p.derived())
        values.put(p.key(), Values.withMemberIds(p, p.defaultValue(), ids));
    if (environment.property(root, "name").filter(p -> !p.many()).isPresent())
      values.put("name", new Value.Text(name));
    return builder(new Binding(Manifest.of(modelId, environment), environment))
        .put(new Item(modelId, null, root, values))
        .build();
  }

  public static Builder builder(Binding binding) {
    return new Builder(binding);
  }

  public Builder edit() {
    var b = new Builder(binding);
    b.items.putAll(items);
    b.diagrams.putAll(diagrams);
    b.nodes.putAll(nodes);
    b.edges.putAll(edges);
    return b;
  }

  public Binding binding() {
    return binding;
  }

  public Manifest manifest() {
    return binding.manifest();
  }

  public ProfileEnvironment environment() {
    return binding.environment();
  }

  public UUID modelId() {
    return binding.manifest().modelId();
  }

  public Map<UUID, Item> itemMap() {
    return items;
  }

  public Map<UUID, Diagram> diagrams() {
    return diagrams;
  }

  public Map<UUID, NodeView> nodes() {
    return nodes;
  }

  public Map<UUID, EdgeView> edges() {
    return edges;
  }

  @Override
  /**
   * The model's item, or else an item of a resident library of its environment (ADR 0018), which
   * the model sees but does not hold: {@link #items}, {@link #children} and {@link #itemMap} are
   * the model's own.
   */
  public Optional<Item> item(UUID id) {
    var own = items.get(id);
    if (own != null) return Optional.of(own);
    return environment().residentItem(id);
  }

  /**
   * This model with {@code added} items added or replaced, still seeing the resident libraries and
   * the foreign items this model sees, as a recipe's or an import's validation needs.
   */
  @Override
  public ItemLookup with(Collection<Item> added) {
    return new Overlay(this, List.copyOf(added));
  }

  /** The model with items added, resolving the rest as the model does. */
  private static final class Overlay implements ItemLookup {
    private final Snapshot base;
    private final List<Item> added;
    private final Map<UUID, Item> byId = new HashMap<>();
    private ItemLookup plain;

    Overlay(Snapshot base, List<Item> added) {
      this.base = base;
      this.added = added;
      for (var i : added) byId.put(i.id(), i);
    }

    private ItemLookup plain() {
      var p = plain;
      if (p == null) {
        var all = new ArrayList<>(base.items());
        all.addAll(added);
        plain = p = ItemLookup.of(all);
      }
      return p;
    }

    @Override
    public Optional<Item> item(UUID id) {
      var own = byId.get(id);
      return own != null ? Optional.of(own) : base.item(id);
    }

    @Override
    public List<Item> children(UUID owner) {
      return plain().children(owner);
    }

    @Override
    public List<Item> items() {
      return plain().items();
    }

    @Override
    public boolean isForeign(UUID id) {
      return !byId.containsKey(id) && base.isForeign(id);
    }

    @Override
    public ItemLookup with(Collection<Item> more) {
      var all = new ArrayList<>(added);
      all.addAll(more);
      return new Overlay(base, all);
    }
  }

  /** True if {@code id} is not the model's but an item of a resident library. */
  public boolean isResident(UUID id) {
    return !items.containsKey(id) && environment().isResident(id);
  }

  @Override
  public List<Item> children(UUID owner) {
    var index = children;
    if (index == null) {
      var built = new HashMap<UUID, List<Item>>();
      for (var i : items())
        if (i.ownerId() != null) built.computeIfAbsent(i.ownerId(), k -> new ArrayList<>()).add(i);
      built.replaceAll((k, v) -> List.copyOf(v));
      children = index = built;
    }
    return index.getOrDefault(owner, List.of());
  }

  @Override
  public List<Item> items() {
    var result = sorted;
    if (result == null)
      sorted = result = items.values().stream().sorted(Comparator.comparing(Item::id)).toList();
    return result;
  }

  private volatile SortedMap<UUID, ForeignRefs.Entry> foreign;

  /** The foreign targets this model declares ({@link ForeignRefs}), read once. */
  public SortedMap<UUID, ForeignRefs.Entry> foreignRefs() {
    var f = foreign;
    if (f == null) foreign = f = ForeignRefs.of(this);
    return f;
  }

  @Override
  public boolean isForeign(UUID id) {
    return !items.containsKey(id) && foreignRefs().containsKey(id);
  }

  public boolean contains(UUID id) {
    return items.containsKey(id)
        || diagrams.containsKey(id)
        || nodes.containsKey(id)
        || edges.containsKey(id);
  }

  public static final class Builder {
    private Binding binding;
    private final Map<UUID, Item> items = new HashMap<>();
    private final Map<UUID, Diagram> diagrams = new HashMap<>();
    private final Map<UUID, NodeView> nodes = new HashMap<>();
    private final Map<UUID, EdgeView> edges = new HashMap<>();

    private Builder(Binding binding) {
      this.binding = binding;
    }

    public Builder binding(Binding newBinding) {
      binding = Objects.requireNonNull(newBinding);
      return this;
    }

    public Builder put(Item item) {
      items.put(item.id(), item);
      return this;
    }

    public Builder put(Diagram diagram) {
      diagrams.put(diagram.id(), diagram);
      return this;
    }

    public Builder put(NodeView node) {
      nodes.put(node.id(), node);
      return this;
    }

    public Builder put(EdgeView edge) {
      edges.put(edge.id(), edge);
      return this;
    }

    public Builder removeItem(UUID id) {
      items.remove(id);
      return this;
    }

    /** Removes a diagram together with all of its views. */
    public Builder removeDiagram(UUID id) {
      diagrams.remove(id);
      nodes.values().removeIf(n -> n.diagramId().equals(id));
      edges.values().removeIf(e -> e.diagramId().equals(id));
      return this;
    }

    public Builder removeView(UUID id) {
      nodes.remove(id);
      edges.remove(id);
      return this;
    }

    public Snapshot build() {
      return new Snapshot(binding, items, diagrams, nodes, edges);
    }
  }
}
