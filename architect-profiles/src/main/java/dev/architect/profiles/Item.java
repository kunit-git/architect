package dev.architect.profiles;

import java.util.*;

/**
 * A generic semantic record (ADR 0011 §1): identity, storage owner, the owner's containment role
 * when it is not derivable, the stereotype and typed property values by key. What the values mean
 * comes from the compiled {@link ProfileEnvironment}; an absent value is an absent key.
 */
public record Item(
    UUID id,
    UUID ownerId,
    String ownerRole,
    StereotypeId stereotype,
    SortedMap<String, Value> values) {
  public Item {
    Objects.requireNonNull(id);
    Objects.requireNonNull(stereotype);
    values = Collections.unmodifiableSortedMap(new TreeMap<>(values));
  }

  public Item(UUID id, UUID ownerId, StereotypeId stereotype, Map<String, Value> values) {
    this(id, ownerId, null, stereotype, new TreeMap<>(values));
  }

  public Optional<Value> get(String key) {
    return Optional.ofNullable(values.get(key));
  }

  /** A copy with {@code key} set, or removed when {@code value} is null. */
  public Item with(String key, Value value) {
    var copy = new TreeMap<>(values);
    if (value == null) copy.remove(key);
    else copy.put(key, value);
    return new Item(id, ownerId, ownerRole, stereotype, copy);
  }

  public Item withOwner(UUID owner, String role) {
    return new Item(id, owner, role, stereotype, values);
  }
}
