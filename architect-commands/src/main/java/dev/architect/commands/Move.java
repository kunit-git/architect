package dev.architect.commands;

import static dev.architect.commands.Problems.*;

import dev.architect.model.*;
import java.util.*;

/**
 * Moves an element or diagram to a new owner, or reorders an ordered member among its siblings.
 * Only the moved record changes: descendants keep their owner, so moving a package rewrites one
 * file. Ordered members get a key for their new position; other elements accept only {@link
 * Placement#END}. Moving a generalization or interface realization changes its source; edge views
 * that no longer match are removed.
 *
 * @param newOwnerId the new owner, or null to keep the current owner (reorder)
 * @param placement the position among ordered siblings, or null for the end
 */
public record Move(UUID id, UUID newOwnerId, Placement placement) implements Command {
  public Move {
    Objects.requireNonNull(id);
  }

  public static Move to(UUID id, UUID newOwnerId) {
    return new Move(id, newOwnerId, null);
  }

  public static Move reorder(UUID id, Placement placement) {
    return new Move(id, null, Objects.requireNonNull(placement));
  }

  @Override
  public void execute(EditContext ctx) {
    var diagram = ctx.diagram(id);
    if (diagram.isPresent()) {
      moveDiagram(ctx, diagram.get());
      return;
    }
    var element = ctx.requireElement(id);
    if (element instanceof UmlModel)
      throw reject(ROOT_IMMUTABLE, "The model root cannot be moved", id);
    var ownerId = newOwnerId == null ? element.ownerId() : newOwnerId;
    var owner = ctx.requireElement(ownerId);
    CommandSupport.checkOwner(owner, element.kind(), id);
    CommandSupport.checkNoCycle(ctx, id, ownerId);
    var moved =
        ownerId.equals(element.ownerId()) ? element : ElementProperties.withOwner(element, ownerId);
    if (element instanceof Element.Ordered) {
      boolean sameOwner = ownerId.equals(element.ownerId());
      if (!sameOwner || placement != null)
        moved =
            ElementProperties.withOrder(
                moved,
                CommandSupport.orderKey(
                    ctx,
                    ownerId,
                    element.kind(),
                    placement == null ? Placement.END : placement,
                    id));
    } else {
      CommandSupport.requireEndPlacement(element, placement);
    }
    CommandSupport.checkReferences(ctx, moved);
    ctx.put(moved);
    if (element.kind().isRelationship()) ctx.endsChanged(id);
  }

  private void moveDiagram(EditContext ctx, Diagram d) {
    if (newOwnerId == null) return;
    var owner = ctx.requireElement(newOwnerId);
    if (!UmlRules.DIAGRAM_OWNERS.contains(owner.kind()))
      throw reject(
          INVALID_OWNER_KIND, "A diagram cannot be owned by a " + owner.kind().jsonName(), id);
    ctx.put(new Diagram(d.id(), newOwnerId, d.kind(), d.name(), d.documentation(), d.extensions()));
  }

  @Override
  public String label() {
    return newOwnerId == null ? "Reorder" : "Move";
  }
}
