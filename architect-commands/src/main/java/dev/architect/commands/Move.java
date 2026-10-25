package dev.architect.commands;

import static dev.architect.commands.Problems.*;

import dev.architect.model.*;
import java.util.*;

/**
 * Moves an element or diagram to a new owner, or reorders an ordered member among its siblings.
 * Only the moved record changes: descendants keep their owner, so moving a package rewrites one
 * file. Ordered members get a key for their new position; other elements accept only {@link
 * Placement#END}. A relationship is owned by its source (ADR 0009), so moving one changes its
 * source; edge views that no longer match are removed. Moving a message to an interaction or
 * operand instead moves it among that one's fragments ({@code enclosingId}), keeping its source.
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
    Element moved;
    if (element instanceof Message
        && (owner instanceof UmlInteraction || owner instanceof InteractionOperand)) {
      moved = ElementProperties.with(element, "enclosingId", ownerId);
    } else {
      CommandSupport.checkOwner(owner, element.kind(), id);
      CommandSupport.checkNoCycle(ctx, id, ownerId);
      // Also when the owner stays: an association's end 0 is retyped to it.
      moved = ElementProperties.withOwner(element, ownerId);
    }
    if (element instanceof Element.Ordered ordered) {
      var scope = ((Element.Ordered) moved).orderScope();
      if (!scope.equals(ordered.orderScope()) || placement != null)
        moved =
            ElementProperties.withOrder(
                moved,
                CommandSupport.orderKey(
                    ctx, scope, element.kind(), placement == null ? Placement.END : placement, id));
    } else {
      CommandSupport.requireEndPlacement(element, placement);
    }
    // The references the move sets (a message's fragment owner, an association's end 0), and all
    // of them when the owner's kind changes (a generalization's general and a tag definition's
    // type follow it); otherwise another command of the transaction may still repair them.
    var previousOwner = ctx.element(element.ownerId()).map(Element::kind).orElse(null);
    for (var ref : moved.references())
      if (previousOwner != owner.kind() || !element.references().contains(ref))
        CommandSupport.checkReference(ctx, moved, ref.field());
    ctx.put(moved);
    if (element.kind().isRelationship() && !moved.equals(element)) ctx.endsChanged(id);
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
