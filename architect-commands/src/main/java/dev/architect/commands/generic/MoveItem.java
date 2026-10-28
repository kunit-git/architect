package dev.architect.commands.generic;

import java.util.*;

/**
 * Gives an item a new storage owner, in {@code ownerRole} when the owner offers several. An ordered
 * item that changes order group is appended to the new one. For a connection whose source is its
 * owner (ADR 0009) this is the source retargeting: no stored field changes, the owner-derived end
 * follows, and its edge views are re-attached to a view of the new source on the same diagram or
 * removed, all in one undoable transaction.
 */
public record MoveItem(UUID item, UUID owner, String ownerRole) implements Edit {
  public MoveItem {
    Objects.requireNonNull(item);
    Objects.requireNonNull(owner);
  }

  public MoveItem(UUID item, UUID owner) {
    this(item, owner, null);
  }

  @Override
  public void execute(EditScope scope) {
    var before = scope.require(item);
    if (before.ownerId() == null)
      throw Reject.of(Reject.ROOT_IMMUTABLE, "The root cannot be moved", item);
    scope.require(owner);
    if (Support.owns(scope.snapshot(), item, owner))
      throw Reject.of(Reject.OWNERSHIP_CYCLE, "An item cannot be moved into itself", item, owner);
    var after = before.withOwner(owner, ownerRole);
    if (after.equals(before)) return;
    var was = scope.snapshot();
    scope.put(after);
    var keyed = Support.rekey(scope, was, before, after);
    if (!keyed.equals(after)) scope.put(keyed);
    if (scope.env().isConnection(before.stereotype())) Support.repairEdges(scope, item);
  }

  @Override
  public String label() {
    return "Move";
  }
}
