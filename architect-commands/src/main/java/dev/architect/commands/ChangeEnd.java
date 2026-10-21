package dev.architect.commands;

import static dev.architect.commands.Problems.*;

import dev.architect.model.*;
import java.util.*;

/**
 * Reconnects one end of a relationship. Source and target follow the relationship's direction:
 * specific → general (generalization), implementer → contract (interface realization), client →
 * supplier (dependency), end 0 → end 1 (association). The source of a generalization or interface
 * realization is its owner, so changing it moves the relationship. Edge views that no longer show
 * the relationship's ends are removed in the same transaction.
 */
public record ChangeEnd(UUID relationshipId, End end, UUID targetId) implements Command {
  public enum End {
    SOURCE,
    TARGET
  }

  public ChangeEnd {
    Objects.requireNonNull(relationshipId);
    Objects.requireNonNull(end);
    Objects.requireNonNull(targetId);
  }

  @Override
  public void execute(EditContext ctx) {
    var relationship = ctx.requireElement(relationshipId);
    var source = end == End.SOURCE;
    switch (relationship) {
      case Generalization g -> apply(ctx, source ? null : "generalId");
      case InterfaceRealization r -> apply(ctx, source ? null : "contractId");
      case Dependency d -> apply(ctx, source ? "clientId" : "supplierId");
      case Association a -> apply(ctx, source ? "ends[0].typeId" : "ends[1].typeId");
      default ->
          throw reject(
              UNSUPPORTED,
              "A " + relationship.kind().jsonName() + " is not a relationship",
              relationshipId);
    }
  }

  /** {@code property} null means the end is the owner. */
  private void apply(EditContext ctx, String property) {
    if (property == null) new Move(relationshipId, targetId, null).execute(ctx);
    else new SetProperty(relationshipId, property, targetId).execute(ctx);
  }

  @Override
  public String label() {
    return "Change " + end.name().toLowerCase(Locale.ROOT) + " of relationship";
  }
}
