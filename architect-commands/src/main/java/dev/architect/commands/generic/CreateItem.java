package dev.architect.commands.generic;

import dev.architect.profiles.*;
import java.util.*;

/**
 * Creates an item of a concrete stereotype owned by {@code owner}, with the declared defaults
 * overridden by {@code values}. Identified structures without member IDs get fresh ones; an ordered
 * item is appended to its order group. {@code id} may be null to generate one. Whether the owner
 * may hold the item, in which role, and whether the values conform is checked by the transaction's
 * validation, so a file-defined rule rejects the edit like a built-in one.
 */
public record CreateItem(
    UUID id, StereotypeId stereotype, UUID owner, String ownerRole, Map<String, Value> values)
    implements Edit {
  public CreateItem {
    Objects.requireNonNull(stereotype);
    Objects.requireNonNull(owner);
    values = Map.copyOf(values);
  }

  public CreateItem(StereotypeId stereotype, UUID owner, Map<String, Value> values) {
    this(null, stereotype, owner, null, values);
  }

  @Override
  public void execute(EditScope scope) {
    scope.concrete(stereotype);
    scope.require(owner);
    var all = scope.defaults(stereotype);
    for (var e : new TreeMap<>(values).entrySet())
      all.put(
          e.getKey(), scope.withMemberIds(scope.property(stereotype, e.getKey()), e.getValue()));
    var item = new Item(scope.claim(id), owner, ownerRole, stereotype, all);
    scope.put(Support.appendOrder(scope, item));
    scope.created(item.id());
  }

  @Override
  public String label() {
    return "Create " + stereotype.name();
  }
}
