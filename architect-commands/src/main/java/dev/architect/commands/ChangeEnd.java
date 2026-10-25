package dev.architect.commands;

import static dev.architect.commands.Problems.*;

import dev.architect.model.*;
import java.util.*;

/**
 * Reconnects one end of a relationship. Source and target follow the relationship's direction:
 * specific → general (generalization), implementer → contract (interface realization), client →
 * supplier (dependency, usage), end 0 → end 1 (association), source → target (connector), including
 * → addition (include), extension → extended case (extend), importing → imported package (package
 * import), receiving → merged package (package merge), artifact → target (deployment), artifact →
 * utilized element (manifestation), source → target (communication path, control and object flow,
 * transition, message, link). The source of every relationship is its owner (ADR 0009), so changing
 * it moves the relationship. Retargeting an extend to another use case clears its extension point
 * when that point belongs to the previous case. Edge views that no longer show the relationship's
 * ends are removed in the same transaction.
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
      case Dependency d -> apply(ctx, source ? null : "supplierId");
      case Association a -> apply(ctx, source ? null : "ends[1].typeId");
      case Usage u -> apply(ctx, source ? null : "supplierId");
      case Connector c -> apply(ctx, source ? null : "targetId");
      case Include i -> apply(ctx, source ? null : "additionId");
      case PackageImport i -> apply(ctx, source ? null : "importedPackageId");
      case PackageMerge m -> apply(ctx, source ? null : "mergedPackageId");
      case Deployment d -> apply(ctx, source ? null : "locationId");
      case Manifestation m -> apply(ctx, source ? null : "utilizedElementId");
      case CommunicationPath c -> apply(ctx, source ? null : "targetId");
      case ActivityEdge f -> apply(ctx, source ? null : "targetId");
      case Transition t -> apply(ctx, source ? null : "targetId");
      case Message m -> apply(ctx, source ? null : "targetId");
      case Link l -> apply(ctx, source ? null : "targetId");
      case Extend x -> {
        apply(ctx, source ? null : "extendedCaseId");
        // An extension point belongs to the extended case; retargeting forgets one of another case.
        if (!source
            && x.extensionPointId() != null
            && ctx.element(x.extensionPointId())
                .map(p -> !p.ownerId().equals(targetId))
                .orElse(false))
          new SetProperty(relationshipId, "extensionPointId", null).execute(ctx);
      }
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
