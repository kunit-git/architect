package dev.architect.commands.generic;

import dev.architect.model.Point;
import java.util.*;

/** Sets a line's bend points, or a hub's position when the edge view is drawn as a hub. */
public record SetRoute(UUID view, List<Point> points, Point hub) implements Edit {
  public SetRoute {
    Objects.requireNonNull(view);
    points = List.copyOf(points);
  }

  @Override
  public void execute(EditScope scope) {
    var e = scope.snapshot().edges().get(view);
    if (e == null) throw Reject.of(Reject.NOT_FOUND, "No edge view " + view, view);
    if ((e.hub() == null) != (hub == null))
      throw Reject.of(
          Reject.INVALID_VALUE,
          e.hub() == null ? "A line has no hub" : "A hub has no bend points",
          view);
    var next = e.hub() == null ? e.withPoints(points) : e.withHub(hub);
    if (!next.equals(e)) scope.put(next);
  }

  @Override
  public String label() {
    return "Route line";
  }
}
