package dev.architect.model;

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
}
