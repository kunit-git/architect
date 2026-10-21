package dev.architect.commands;

import dev.architect.model.*;
import java.util.*;

/**
 * Replaces an edge view's bend points (a route edit). An empty list makes the edge straight. Routes
 * set this way are kept until the user edits them again: moving one end node never recomputes them.
 */
public record SetRoute(UUID edgeId, List<Point> points) implements Command {
  public SetRoute {
    Objects.requireNonNull(edgeId);
    points = List.copyOf(points);
  }

  @Override
  public void execute(EditContext ctx) {
    ctx.put(ViewSupport.requireEdge(ctx, edgeId).withPoints(points));
  }

  @Override
  public String label() {
    return points.isEmpty() ? "Straighten connector" : "Edit connector route";
  }
}
