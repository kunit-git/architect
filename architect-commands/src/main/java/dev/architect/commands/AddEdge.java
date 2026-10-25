package dev.architect.commands;

import static dev.architect.commands.Problems.*;

import dev.architect.model.*;
import java.util.*;

/**
 * Adds an edge view of a relationship between two node views of the same diagram. The source and
 * target views must show the relationship's ends in its direction (specific → general, implementer
 * → contract, client → supplier); an association may be drawn in either direction.
 *
 * @param id the view's ID, or null to generate one; it is reported by {@link
 *     CommitResult#created()}
 * @param points bend points in order; empty for a straight edge
 */
public record AddEdge(
    UUID id, UUID diagramId, UUID relationshipId, UUID sourceId, UUID targetId, List<Point> points)
    implements Command {
  public AddEdge {
    Objects.requireNonNull(diagramId);
    Objects.requireNonNull(relationshipId);
    Objects.requireNonNull(sourceId);
    Objects.requireNonNull(targetId);
    points = List.copyOf(points);
  }

  @Override
  public void execute(EditContext ctx) {
    var diagram = ViewSupport.requireDiagram(ctx, diagramId);
    var relationship = ctx.requireElement(relationshipId);
    ViewSupport.checkInteraction(ctx, diagram, relationship);
    var newId = id == null ? ctx.newId() : id;
    if (ctx.inUse(newId)) throw reject(DUPLICATE_ID, "ID " + newId + " is already in use", newId);
    if (!relationship.kind().isRelationship())
      throw reject(
          INVALID_VIEW_KIND,
          "A " + relationship.kind().jsonName() + " cannot be shown as an edge",
          relationshipId);
    for (var nodeId : List.of(sourceId, targetId))
      if (ctx.node(nodeId).filter(n -> n.diagramId().equals(diagramId)).isEmpty())
        throw reject(
            EDGE_ENDPOINT_MISSING,
            "Node view " + nodeId + " is not on diagram " + diagramId,
            nodeId,
            diagramId);
    var edge =
        new DiagramEdge(
            newId,
            diagramId,
            relationshipId,
            sourceId,
            targetId,
            points,
            Style.DEFAULT,
            Extensions.NONE);
    if (!CommandSupport.edgeMatches(ctx, edge, relationship))
      throw reject(
          EDGE_ENDPOINT_MISMATCH,
          "The source and target views do not show the ends of '"
              + relationship.label()
              + "' in its direction",
          relationshipId,
          sourceId,
          targetId);
    ctx.put(edge);
    ctx.created(newId);
  }

  @Override
  public String label() {
    return "Add connector to diagram";
  }
}
