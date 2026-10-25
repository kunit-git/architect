package dev.architect.commands;

import static dev.architect.commands.Problems.*;

import dev.architect.model.*;
import java.util.*;

/**
 * Explicitly reassigns evenly spaced order keys to one owner's ordered members of one kind (with
 * the kinds ordered together with it: the combined fragments of an interaction or operand and the
 * messages it encloses, by their {@code enclosingId}), keeping their current order (key, then ID).
 * This resolves keys shared after a merge but may rewrite every member's record, which is why it is
 * never done implicitly.
 */
public record RebalanceOrder(UUID ownerId, ElementKind kind) implements Command {
  public RebalanceOrder {
    Objects.requireNonNull(ownerId);
    Objects.requireNonNull(kind);
  }

  @Override
  public void execute(EditContext ctx) {
    ctx.requireElement(ownerId);
    if (!UmlRules.isOrdered(kind))
      throw reject(INVALID_VALUE, kind.jsonName() + " elements have no order", ownerId);
    var siblings = ctx.siblings(ownerId, kind);
    var keys = OrderKey.sequence(siblings.size());
    for (int i = 0; i < siblings.size(); i++)
      ctx.put(ElementProperties.withOrder(siblings.get(i), keys.get(i)));
  }

  @Override
  public String label() {
    return "Rebalance " + kind.jsonName() + " order";
  }
}
