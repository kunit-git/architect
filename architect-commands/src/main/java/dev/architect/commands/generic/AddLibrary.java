package dev.architect.commands.generic;

import dev.architect.model.generic.Item;
import java.util.*;

/**
 * Adds a profile library's items to the model under {@code owner} (docs/profile-definition.md):
 * each item keeps its stable library ID and values, the top-level ones are owned by {@code owner}
 * in its default role for them, and ordered items are appended to their groups. A library is added
 * once; adding it again is rejected. The copy is then kept unchanged by {@code
 * LIBRARY_ITEM_CHANGED}, and deleting its top-level items removes it.
 */
public record AddLibrary(String library, UUID owner) implements Edit {
  public AddLibrary {
    Objects.requireNonNull(library);
    Objects.requireNonNull(owner);
  }

  @Override
  public void execute(EditScope scope) {
    var env = scope.env();
    var definition =
        env.library(library)
            .orElseThrow(
                () -> Reject.of(Reject.NOT_FOUND, "The profile has no library " + library));
    if (definition.resident())
      throw Reject.of(
          Reject.LIBRARY_RESIDENT,
          "Library "
              + definition.label()
              + " is resident: every model of the profile already sees its items");
    var target = scope.require(owner);
    for (var item : definition.items())
      if (scope.item(item.id()).isPresent() || scope.inUse(item.id()))
        throw Reject.of(
            Reject.DUPLICATE_ID,
            "Library " + definition.label() + " is already in the model",
            item.id());
    for (var item : definition.items()) {
      var placed = item;
      if (item.ownerId() == null) {
        if (!env.canOwn(target.stereotype(), item.stereotype()))
          throw Reject.of(
              Reject.INVALID_PLACEMENT,
              target.stereotype() + " cannot hold library " + definition.label(),
              owner);
        var roles = env.ownerRoles(target.stereotype(), item.stereotype());
        var role =
            env.defaultRole(target.stereotype(), item.stereotype()) != null || roles.isEmpty()
                ? null
                : roles.getFirst();
        placed =
            new Item(
                item.id(), owner, role, null, item.stereotype(), item.values(), item.extensions());
      }
      scope.claim(placed.id());
      scope.put(placed.order() == null ? Support.appendOrder(scope, placed) : placed);
      scope.created(placed.id());
    }
  }

  @Override
  public String label() {
    return "Add library";
  }
}
