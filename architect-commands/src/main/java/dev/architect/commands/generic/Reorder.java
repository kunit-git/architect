package dev.architect.commands.generic;

import dev.architect.model.OrderKey;
import dev.architect.profiles.Ordering;
import java.util.*;

/**
 * Places an ordered item directly after {@code after} in its order group, or first when {@code
 * after} is null. The group is the declared order scope (ADR 0011 §5), not the storage owner: a
 * message is reordered among the fragments and messages of its enclosing fragment.
 */
public record Reorder(UUID item, UUID after) implements Edit {
  public Reorder {
    Objects.requireNonNull(item);
  }

  @Override
  public void execute(EditScope scope) {
    var current = scope.require(item);
    var group =
        Ordering.scope(scope.env(), scope.snapshot(), current)
            .orElseThrow(
                () ->
                    Reject.of(Reject.NOT_ORDERED, current.stereotype() + " is not ordered", item));
    var members = scope.index().ordered(group).stream().filter(i -> !i.id().equals(item)).toList();
    int at = 0;
    if (after != null) {
      at = -1;
      for (int i = 0; i < members.size(); i++) if (members.get(i).id().equals(after)) at = i + 1;
      if (at < 0)
        throw Reject.of(
            Reject.INVALID_PLACEMENT, after + " is not in the same order group", item, after);
    }
    OrderKey low = at == 0 ? null : members.get(at - 1).order();
    OrderKey high = at == members.size() ? null : members.get(at).order();
    if (low != null && high != null && low.compareTo(high) >= 0)
      throw Reject.of(
          Reject.INVALID_PLACEMENT, "The group has duplicate order keys; rebalance it first", item);
    var key = OrderKey.between(low, high);
    var placed = current.withOrder(key);
    if (!placed.equals(current)) scope.put(placed);
  }

  @Override
  public String label() {
    return "Reorder";
  }
}
