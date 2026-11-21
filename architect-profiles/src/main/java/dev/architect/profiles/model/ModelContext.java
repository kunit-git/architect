package dev.architect.profiles.model;

import dev.architect.model.generic.Item;
import dev.architect.model.generic.ItemLookup;
import java.util.*;

/**
 * A model with the other models it references (docs/projects.md): its own items, plus the foreign
 * items its {@link ForeignRefs} table declares, resolved read-only through {@link ForeignModels}.
 * {@link #items()} and {@link #children} are the model's own, so validation and edits never touch
 * another model; {@link #item} also finds declared foreign targets, and {@link #foreignChildren}
 * reads the contents of items of the models it references, which inheritance from a foreign general
 * needs.
 */
public final class ModelContext implements ItemLookup {
  private final Snapshot snapshot;
  private final ForeignModels foreign;

  public ModelContext(Snapshot snapshot, ForeignModels foreign) {
    this.snapshot = Objects.requireNonNull(snapshot);
    this.foreign = Objects.requireNonNull(foreign);
  }

  /** {@code snapshot} itself when there are no other models to consult. */
  public static ItemLookup of(Snapshot snapshot, ForeignModels foreign) {
    return foreign == ForeignModels.NONE || snapshot.foreignRefs().isEmpty()
        ? snapshot
        : new ModelContext(snapshot, foreign);
  }

  /**
   * {@code snapshot} as its diagrams show it: with the foreign items its node and edge views show
   * (declared in its {@link ForeignRefs} table and found in {@code foreign}) added read-only, so a
   * scene draws them. Only for drawing: validation and edits use the model's own items. {@code
   * snapshot} itself when no view shows a foreign item.
   */
  public static Snapshot shown(Snapshot snapshot, ForeignModels foreign) {
    if (foreign == ForeignModels.NONE || snapshot.foreignRefs().isEmpty()) return snapshot;
    var shown = new LinkedHashSet<UUID>();
    var referenceBoxes = new HashSet<UUID>();
    for (var n : snapshot.nodes().values()) {
      shown.add(n.itemId());
      if (dev.architect.model.generic.NodeView.FOREIGN_REFERENCE.equals(n.presentation()))
        referenceBoxes.add(n.itemId());
    }
    for (var e : snapshot.edges().values()) shown.add(e.itemId());
    Snapshot.Builder builder = null;
    SortedMap<UUID, ForeignRefs.Entry> entries = null;
    for (var id : shown) {
      if (snapshot.contains(id) || !snapshot.isForeign(id)) continue;
      var found = foreign.find(id);
      if (found.isEmpty()) continue;
      if (builder == null) builder = snapshot.edit();
      builder.put(found.get().item());
      if (referenceBoxes.contains(id)) {
        var f = found.get();
        var entry =
            new ForeignRefs.Entry(
                f.model(), f.item().stereotype(), foreign.sourceName(f, snapshot.environment()));
        if (!entry.equals(snapshot.foreignRefs().get(id))) {
          if (entries == null) entries = new TreeMap<>(snapshot.foreignRefs());
          entries.put(id, entry);
        }
      }
    }
    if (builder == null) return snapshot;
    if (entries != null)
      builder.put(ForeignRefs.with(snapshot.item(snapshot.modelId()).orElseThrow(), entries));
    return builder.build();
  }

  public Snapshot snapshot() {
    return snapshot;
  }

  @Override
  public Optional<Item> item(UUID id) {
    var own = snapshot.item(id);
    if (own.isPresent() || !snapshot.isForeign(id)) return own;
    return foreign.find(id).map(ForeignModels.Foreign::item);
  }

  @Override
  public List<Item> children(UUID owner) {
    return snapshot.children(owner);
  }

  @Override
  public List<Item> items() {
    return snapshot.items();
  }

  @Override
  public boolean isForeign(UUID id) {
    return snapshot.isForeign(id);
  }

  @Override
  public List<Item> foreignChildren(UUID owner) {
    return foreignChildren(snapshot, referenced(), foreign, owner);
  }

  private volatile Set<UUID> referenced;

  /** The models the reference table names: the only ones whose contents this model reads. */
  private Set<UUID> referenced() {
    var r = referenced;
    if (r == null) referenced = r = ForeignRefs.models(snapshot);
    return r;
  }

  /**
   * The children of {@code owner} in its own model, when it is not one of {@code own}'s items and
   * belongs to a model in {@code models}.
   */
  private static List<Item> foreignChildren(
      ItemLookup own, Set<UUID> models, ForeignModels foreign, UUID owner) {
    if (owner == null || own.item(owner).isPresent()) return List.of();
    var found = foreign.find(owner);
    if (found.isEmpty() || !models.contains(found.get().model())) return List.of();
    return foreign.children(owner);
  }

  /**
   * This model with {@code added} items added or replaced ({@link Snapshot#with}), still finding
   * declared foreign targets, as a recipe's validation needs.
   */
  @Override
  public ItemLookup with(Collection<Item> added) {
    return new WithForeign(snapshot.with(added), referenced(), foreign);
  }

  /** {@code own}, also finding the foreign items it declares. */
  private record WithForeign(ItemLookup own, Set<UUID> models, ForeignModels foreign)
      implements ItemLookup {
    @Override
    public Optional<Item> item(UUID id) {
      var found = own.item(id);
      if (found.isPresent() || !own.isForeign(id)) return found;
      return foreign.find(id).map(ForeignModels.Foreign::item);
    }

    @Override
    public List<Item> children(UUID owner) {
      return own.children(owner);
    }

    @Override
    public List<Item> items() {
      return own.items();
    }

    @Override
    public boolean isForeign(UUID id) {
      return own.isForeign(id);
    }

    @Override
    public List<Item> foreignChildren(UUID owner) {
      return ModelContext.foreignChildren(own, models, foreign, owner);
    }

    @Override
    public ItemLookup with(Collection<Item> more) {
      return new WithForeign(own.with(more), models, foreign);
    }
  }
}
