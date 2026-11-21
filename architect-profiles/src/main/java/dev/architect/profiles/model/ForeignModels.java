package dev.architect.profiles.model;

import dev.architect.model.generic.Item;
import dev.architect.profiles.ProfileEnvironment;
import java.util.Optional;
import java.util.UUID;

/**
 * The other models a model may reference (docs/projects.md, cross-model references): the models of
 * its project, read-only. A model's own items always win; a foreign item is found by its ID, which
 * is unique across models. {@link #NONE} is a model opened outside a project.
 */
public interface ForeignModels {
  ForeignModels NONE = id -> Optional.empty();

  /** An item of another model and the model it belongs to. */
  record Foreign(UUID model, String modelName, Item item) {}

  /** The owning profile supplies the name of an element shown in a generic reference box. */
  default String sourceName(Foreign target, ProfileEnvironment fallback) {
    return Names.storedName(fallback, target.item());
  }

  /** The item with this ID in another model of the project, if there is one. */
  Optional<Foreign> find(UUID item);

  /**
   * The items that {@code owner}, an item of another model, owns in that model, read-only; empty
   * when the owner is unknown or its contents are not available.
   */
  default java.util.List<Item> children(UUID owner) {
    return java.util.List.of();
  }

  /** Every item of the other models, for reference pickers; empty when not enumerable. */
  default java.util.List<Foreign> all() {
    return java.util.List.of();
  }
}
