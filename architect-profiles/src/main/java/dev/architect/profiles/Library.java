package dev.architect.profiles;

import dev.architect.model.generic.Item;
import java.util.*;

/**
 * Library content of a profile package (docs/profile-definition.md {@code libraries/}): model items
 * with stable IDs that every installation shares, such as UML's primitive types and standard
 * profile. The items are the canonical item records of a model; the top-level ones have no owner
 * and are placed under the item a model adds the library to. A model that adds a library holds a
 * copy of its items under their library IDs, so references to them resolve like any other, and the
 * generic check {@code LIBRARY_ITEM_CHANGED} keeps that copy equal to the definition: library items
 * are not editable model content (docs/profile-definition.md §11).
 *
 * <p>A <em>resident</em> library is not copied (ADR 0018): the environment supplies its items to
 * every model of the profile and of profiles that depend on it. A model finds them by ID ({@link
 * dev.architect.profiles.model.Snapshot#item}) but never stores, iterates or edits them, and {@code
 * AddLibrary} refuses it.
 *
 * @param id the qualified library ID, {@code <namespace>:<Name>}
 * @param items in definition order, owners before what they own
 * @param resident supplied by the environment instead of copied into models
 */
public record Library(
    String id,
    String label,
    String description,
    List<Item> items,
    String source,
    boolean resident) {
  public Library {
    Objects.requireNonNull(id);
    items = List.copyOf(items);
  }

  public Library(String id, String label, String description, List<Item> items, String source) {
    this(id, label, description, items, source, false);
  }

  /** The items without an owner, placed under the item the library is added to. */
  public List<Item> roots() {
    return items.stream().filter(i -> i.ownerId() == null).toList();
  }

  /**
   * The library's item whose default name key ({@link PropertyRole#NAME}) is {@code name}, the
   * first in definition order; {@link #named(ProfileEnvironment, String)} follows the stereotype's
   * declared name property.
   */
  public Optional<Item> named(String name) {
    var key = PropertyRole.NAME.defaultKey();
    return items.stream()
        .filter(
            i ->
                i.values().get(key) instanceof dev.architect.model.generic.Value.Text t
                    && t.value().equals(name))
        .findFirst();
  }

  /** The library's item of {@code name} in {@code env}, the first in definition order. */
  public Optional<Item> named(ProfileEnvironment env, String name) {
    return items.stream()
        .filter(i -> dev.architect.profiles.model.Names.storedName(env, i).equals(name))
        .findFirst();
  }
}
