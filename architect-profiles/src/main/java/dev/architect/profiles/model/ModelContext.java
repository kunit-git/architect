package dev.architect.profiles.model;

import dev.architect.model.generic.Item;
import dev.architect.model.generic.ItemLookup;
import java.util.*;

/**
 * A model with the other models it references (docs/projects.md): its own items, plus the foreign
 * items its {@link ForeignRefs} table declares, resolved read-only through {@link ForeignModels}.
 * {@link #items()} and {@link #children} are the model's own, so validation and edits never touch
 * another model; {@link #item} also finds declared foreign targets.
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
}
