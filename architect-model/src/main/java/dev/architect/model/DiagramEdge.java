package dev.architect.model;

import java.math.BigDecimal;
import java.util.*;

/** An edge view of a relationship between two node views of the same diagram. */
public record DiagramEdge(
    UUID id,
    UUID diagramId,
    UUID elementId,
    UUID sourceId,
    UUID targetId,
    List<Point> points,
    Style style,
    Extensions extensions) {
  public DiagramEdge {
    Element.requireValues(id, diagramId, elementId, sourceId, targetId, style, extensions);
    points = List.copyOf(points);
  }

  public DiagramEdge withPoints(List<Point> newPoints) {
    return new DiagramEdge(
        id, diagramId, elementId, sourceId, targetId, newPoints, style, extensions);
  }

  public DiagramEdge withStyle(Style newStyle) {
    return new DiagramEdge(
        id, diagramId, elementId, sourceId, targetId, points, newStyle, extensions);
  }

  /** The bend points moved by an offset; fails if a result leaves the geometry range. */
  public DiagramEdge translated(BigDecimal dx, BigDecimal dy) {
    return withPoints(points.stream().map(p -> new Point(p.x().add(dx), p.y().add(dy))).toList());
  }
}
