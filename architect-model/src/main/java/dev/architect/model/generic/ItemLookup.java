package dev.architect.model.generic;

import java.util.*;

/**
 * The generic lookup contract over a model's items that profile services use: by ID, by owner and
 * all items, in a deterministic order (ID order until order keys arrive with the generic model in
 * milestone 2). Implementations are snapshots; nothing here mutates a model.
 */
public interface ItemLookup {
  Optional<Item> item(UUID id);

  /** The items owned by {@code owner}, by ID. */
  List<Item> children(UUID owner);

  /** Every item, by ID. */
  List<Item> items();

  default Optional<StereotypeId> stereotypeOf(UUID id) {
    return item(id).map(Item::stereotype);
  }

  /**
   * True if {@code id} is an item of another model that this model references (docs/projects.md): a
   * reference to it that cannot be resolved is a warning, not a dangling reference.
   */
  default boolean isForeign(UUID id) {
    return false;
  }

  /**
   * The children of {@code owner} when it is an item of another model this model references
   * (docs/projects.md), read-only and as that model holds them; empty for the model's own items and
   * everything else. Only for reading a foreign element's contents, as inheritance does: {@link
   * #children} stays the model's own, so ownership, deletion and edits never see these, and a
   * profile decides which of them it exposes.
   */
  default List<Item> foreignChildren(UUID owner) {
    return List.of();
  }

  /** An in-memory lookup of {@code items}; a later item replaces an earlier one with its ID. */
  static ItemLookup of(Collection<Item> items) {
    var byId = new TreeMap<UUID, Item>();
    for (var i : items) byId.put(i.id(), i);
    var children = new HashMap<UUID, List<Item>>();
    for (var i : byId.values())
      if (i.ownerId() != null) children.computeIfAbsent(i.ownerId(), k -> new ArrayList<>()).add(i);
    var all = List.copyOf(byId.values());
    return new ItemLookup() {
      @Override
      public Optional<Item> item(UUID id) {
        return Optional.ofNullable(byId.get(id));
      }

      @Override
      public List<Item> children(UUID owner) {
        return List.copyOf(children.getOrDefault(owner, List.of()));
      }

      @Override
      public List<Item> items() {
        return all;
      }
    };
  }

  /** This lookup with {@code added} items added or replaced. */
  default ItemLookup with(Collection<Item> added) {
    var all = new ArrayList<>(items());
    all.addAll(added);
    return of(all);
  }
}
