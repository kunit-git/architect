package dev.architect.profiles;

import dev.architect.model.generic.Item;
import dev.architect.model.generic.ItemLookup;
import dev.architect.model.generic.Value;

/**
 * The contract of a derived-value capability (ADR 0014 §2): a reviewed Java service, installed with
 * Architect under a stable ID and version, that computes the value of a derived property the rule
 * language cannot, for example a UML operation's signature or a port's provided interfaces. It
 * reads the snapshot and the compiled environment and never changes the model; the value is never
 * stored. It must be deterministic: the same model gives the same value.
 */
@FunctionalInterface
public interface Derivation {
  /** The value of {@code property} of {@code item}; null when it has none. */
  Value derive(ProfileEnvironment env, ItemLookup model, Item item, PropertyDescriptor property);

  /** Whether this derived text on an item displays the given property of its child. */
  default boolean showsChildProperty(
      ProfileEnvironment env, Item item, String key, Item child, String childKey) {
    return false;
  }
}
