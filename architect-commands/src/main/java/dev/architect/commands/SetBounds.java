package dev.architect.commands;

import dev.architect.diagrams.*;
import dev.architect.model.*;
import java.util.*;

/**
 * Sets a node view's stored position and size (a resize gesture), relative to its parent view when
 * it is nested. Connected edges keep their bend points; their end points are derived from the node
 * bounds. Ports attached to the view keep their side and their relative position along it (ADR
 * 0006). Views nested in it stay where they are drawn: when its top-left corner moves, their
 * relative positions are adjusted. Passing a diagram ID resizes its frame, constrained to enclose
 * all of its content.
 */
public record SetBounds(UUID nodeId, Bounds bounds) implements Command {
  public SetBounds {
    Objects.requireNonNull(nodeId);
    Objects.requireNonNull(bounds);
  }

  @Override
  public void execute(EditContext ctx) {
    var diagram = ctx.diagram(nodeId).orElse(null);
    if (diagram != null) {
      var snapshot = ctx.delta().applyTo(ctx.base().snapshot());
      var scene = DiagramScene.of(snapshot, diagram.id());
      ctx.put(
          DiagramFrame.withBounds(
              diagram, DiagramFrame.enclosing(Rect.of(bounds), scene.contentExtent())));
      return;
    }
    var node = ViewSupport.requireNode(ctx, nodeId);
    var ports = ViewSupport.attachedPorts(ctx, node);
    var nested = ViewSupport.nested(ctx, node);
    ctx.put(node.withBounds(bounds));
    var dx = node.x().subtract(bounds.x());
    var dy = node.y().subtract(bounds.y());
    if (dx.signum() != 0 || dy.signum() != 0)
      for (var child : nested) ctx.put(child.withBounds(child.bounds().translate(dx, dy)));
    for (var port : ports) {
      var moved = Ports.reattach(Rect.of(node.bounds()), Rect.of(bounds), Rect.of(port.bounds()));
      ctx.put(port.withBounds(moved.toBounds()));
    }
  }

  @Override
  public String label() {
    return "Resize shape";
  }
}
