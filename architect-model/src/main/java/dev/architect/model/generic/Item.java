package dev.architect.model.generic;

import dev.architect.model.Extensions;
import dev.architect.model.OrderKey;
import java.util.*;

/**
 * A generic semantic record (ADR 0011 §1): identity, storage owner, the owner's containment role
 * when it is not derivable, an order key when its stereotype declares an order scope, the
 * stereotype, typed property values by key and opaque namespaced extensions. What the values mean
 * comes from the compiled {@link ProfileEnvironment}; an absent value is an absent key.
 */
public record Item(
    UUID id,
    UUID ownerId,
    String ownerRole,
    OrderKey order,
    StereotypeId stereotype,
    SortedMap<String, Value> values,
    Extensions extensions) {
  public Item {
    Objects.requireNonNull(id);
    Objects.requireNonNull(stereotype);
    values = Collections.unmodifiableSortedMap(new TreeMap<>(values));
    extensions = extensions == null ? Extensions.NONE : extensions;
  }

  public Item(
      UUID id,
      UUID ownerId,
      String ownerRole,
      StereotypeId stereotype,
      SortedMap<String, Value> values) {
    this(id, ownerId, ownerRole, null, stereotype, values, Extensions.NONE);
  }

  public Item(UUID id, UUID ownerId, StereotypeId stereotype, Map<String, Value> values) {
    this(id, ownerId, null, null, stereotype, new TreeMap<>(values), Extensions.NONE);
  }

  public Optional<Value> get(String key) {
    return Optional.ofNullable(values.get(key));
  }

  /** A copy with {@code key} set, or removed when {@code value} is null. */
  public Item with(String key, Value value) {
    var copy = new TreeMap<>(values);
    if (value == null) copy.remove(key);
    else copy.put(key, value);
    return new Item(id, ownerId, ownerRole, order, stereotype, copy, extensions);
  }

  public Item withValues(Map<String, Value> newValues) {
    return new Item(
        id, ownerId, ownerRole, order, stereotype, new TreeMap<>(newValues), extensions);
  }

  public Item withOwner(UUID owner, String role) {
    return new Item(id, owner, role, order, stereotype, values, extensions);
  }

  public Item withOrder(OrderKey key) {
    return new Item(id, ownerId, ownerRole, key, stereotype, values, extensions);
  }

  public Item withExtensions(Extensions newExtensions) {
    return new Item(id, ownerId, ownerRole, order, stereotype, values, newExtensions);
  }

  public Item withId(UUID newId) {
    return new Item(newId, ownerId, ownerRole, order, stereotype, values, extensions);
  }
}
