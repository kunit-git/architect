package dev.architect.commands;

import dev.architect.model.*;
import java.util.*;

/**
 * Nests a node view in another node view of its diagram, or makes it top-level ({@code parentId}
 * null), keeping where it is drawn: its stored position is recomputed relative to the new parent.
 * The new parent must show an element that contains the view's element ({@link ViewNesting}) and
 * must not be nested in the view. Ports attached to the view move into the same frame (ADR 0006).
 * Views nested in the view keep their relative positions.
 */
public record SetParent(UUID nodeId, UUID parentId) implements Command {
  public SetParent {
    Objects.requireNonNull(nodeId);
  }

  @Override
  public void execute(EditContext ctx) {
    var node = ViewSupport.requireNode(ctx, nodeId);
    if (Objects.equals(node.parentId(), parentId)) return;
    var diagram = ViewSupport.requireDiagram(ctx, node.diagramId());
    if (parentId != null) {
      var element = ctx.requireElement(node.elementId());
      ViewSupport.requireParent(ctx, diagram, parentId, element, nodeId);
    }
    var target = ViewSupport.origin(ctx, parentId);
    for (var view : withPorts(ctx, node)) {
      var r = ViewSupport.absolute(ctx, view).translate(-target.x(), -target.y());
      ctx.put(view.withParent(parentId, r.toBounds()));
    }
  }

  private static List<DiagramNode> withPorts(EditContext ctx, DiagramNode node) {
    var out = new ArrayList<DiagramNode>();
    out.add(node);
    out.addAll(ViewSupport.attachedPorts(ctx, node));
    return out;
  }

  @Override
  public String label() {
    return parentId == null ? "Move out of shape" : "Move into shape";
  }
}
