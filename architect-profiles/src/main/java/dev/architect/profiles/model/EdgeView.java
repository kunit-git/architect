package dev.architect.profiles.model;

import dev.architect.model.Extensions;
import dev.architect.model.Point;
import dev.architect.model.Style;
import java.util.*;

/**
 * An edge view of a connection on one diagram (ADR 0011 §4, §8). Each end names the view it is
 * attached to (a node view, or another edge view for relationships between relationships) and the
 * connection role and member it projects, so a projected end keeps its identity. A view with a
 * {@code hub} position draws the connection as a hub with one spoke per end; otherwise it is a line
 * from the first end to the second through {@code points}.
 */
public record EdgeView(
    UUID id,
    UUID diagramId,
    UUID itemId,
    String presentation,
    List<End> ends,
    List<Point> points,
    Point hub,
    Style style,
    Extensions extensions) {
  /** One projected end: the attached view, the role, and the identified end member if any. */
  public record End(UUID viewId, String role, UUID memberId) {
    public End {
      Objects.requireNonNull(viewId);
      Objects.requireNonNull(role);
    }

    public End withView(UUID newView) {
      return new End(newView, role, memberId);
    }
  }

  public EdgeView {
    Objects.requireNonNull(id);
    Objects.requireNonNull(diagramId);
    Objects.requireNonNull(itemId);
    Objects.requireNonNull(presentation);
    ends = List.copyOf(ends);
    points = List.copyOf(points);
    style = style == null ? Style.DEFAULT : style;
    extensions = extensions == null ? Extensions.NONE : extensions;
    if (ends.isEmpty()) throw new IllegalArgumentException("An edge view has at least one end");
    if (hub == null && ends.size() != 2)
      throw new IllegalArgumentException("A line has two ends; a hub has one spoke per end");
    if (hub != null && !points.isEmpty())
      throw new IllegalArgumentException("A hub has no bend points");
    for (var e : ends)
      if (e.viewId().equals(id)) throw new IllegalArgumentException("An edge cannot end on itself");
  }

  public EdgeView withEnds(List<End> newEnds) {
    return new EdgeView(
        id, diagramId, itemId, presentation, newEnds, points, hub, style, extensions);
  }

  public EdgeView withPoints(List<Point> newPoints) {
    return new EdgeView(
        id, diagramId, itemId, presentation, ends, newPoints, hub, style, extensions);
  }

  public EdgeView withHub(Point newHub) {
    return new EdgeView(
        id, diagramId, itemId, presentation, ends, points, newHub, style, extensions);
  }

  public EdgeView withStyle(Style newStyle) {
    return new EdgeView(
        id, diagramId, itemId, presentation, ends, points, hub, newStyle, extensions);
  }

  /** The views this edge is attached to, in end order. */
  public List<UUID> endViews() {
    return ends.stream().map(End::viewId).toList();
  }
}
