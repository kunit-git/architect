package dev.architect.model;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * A node view of an element on one diagram. {@code diagramId} is implied by the record's directory
 * and is not written inside the record.
 */
public record DiagramNode(
    UUID id,
    UUID diagramId,
    UUID elementId,
    BigDecimal x,
    BigDecimal y,
    BigDecimal width,
    BigDecimal height,
    Style style,
    Extensions extensions) {
  public DiagramNode {
    Element.requireValues(id, diagramId, elementId, style, extensions);
    x = Geometry.canonical(x);
    y = Geometry.canonical(y);
    width = Geometry.canonical(width);
    height = Geometry.canonical(height);
    if (width.signum() <= 0 || height.signum() <= 0)
      throw new IllegalArgumentException("Node width and height must be positive");
  }

  public Bounds bounds() {
    return new Bounds(x, y, width, height);
  }

  public DiagramNode withBounds(Bounds b) {
    return new DiagramNode(
        id, diagramId, elementId, b.x(), b.y(), b.width(), b.height(), style, extensions);
  }

  public DiagramNode withStyle(Style newStyle) {
    return new DiagramNode(id, diagramId, elementId, x, y, width, height, newStyle, extensions);
  }

  public DiagramNode movedTo(double newX, double newY) {
    return new DiagramNode(
        id,
        diagramId,
        elementId,
        Geometry.round(newX),
        Geometry.round(newY),
        width,
        height,
        style,
        extensions);
  }
}
