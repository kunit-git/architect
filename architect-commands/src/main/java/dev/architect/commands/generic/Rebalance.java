package dev.architect.commands.generic;

import dev.architect.model.OrderKey;
import dev.architect.profiles.Ordering;
import java.util.*;

/**
 * Rewrites the order keys of the group {@code member} belongs to as evenly spaced short keys,
 * keeping the order (duplicates by ID). Used after many insertions lengthened keys, or to repair
 * duplicate keys from a merge.
 */
public record Rebalance(UUID member) implements Edit {
  public Rebalance {
    Objects.requireNonNull(member);
  }

  @Override
  public void execute(EditScope scope) {
    var item = scope.require(member);
    var group =
        Ordering.scope(scope.env(), scope.snapshot(), item)
            .orElseThrow(
                () -> Reject.of(Reject.NOT_ORDERED, item.stereotype() + " is not ordered", member));
    var members = scope.index().ordered(group);
    var keys = OrderKey.sequence(members.size());
    for (int i = 0; i < members.size(); i++) {
      var m = members.get(i);
      if (!keys.get(i).equals(m.order())) scope.put(m.withOrder(keys.get(i)));
    }
  }

  @Override
  public String label() {
    return "Rebalance order";
  }
}
