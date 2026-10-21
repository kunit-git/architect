package dev.architect.commands;

import static dev.architect.commands.Problems.*;

import dev.architect.diagrams.Notation;
import dev.architect.model.*;
import java.util.*;

/** Lookups shared by the view commands. */
final class ViewSupport {
  private ViewSupport() {}

  static Diagram requireDiagram(EditContext ctx, UUID diagramId) {
    return ctx.diagram(diagramId)
        .orElseThrow(() -> reject(NOT_FOUND, "No diagram has ID " + diagramId, diagramId));
  }

  static DiagramNode requireNode(EditContext ctx, UUID id) {
    return ctx.node(id).orElseThrow(() -> reject(NOT_FOUND, "No node view has ID " + id, id));
  }

  static DiagramEdge requireEdge(EditContext ctx, UUID id) {
    return ctx.edge(id).orElseThrow(() -> reject(NOT_FOUND, "No edge view has ID " + id, id));
  }

  /** The transaction's current elements, for notation (default sizes include new members). */
  static Notation.Lookup lookup(EditContext ctx) {
    return new Notation.Lookup() {
      @Override
      public Optional<Element> element(UUID id) {
        return ctx.element(id);
      }

      @Override
      public List<Element> children(UUID ownerId) {
        return ctx.children(ownerId).stream().sorted(ModelSnapshot.TREE_ORDER).toList();
      }
    };
  }
}
