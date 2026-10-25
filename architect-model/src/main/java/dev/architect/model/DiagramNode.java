package dev.architect.model;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * A node view of an element on one diagram. {@code diagramId} is implied by the record's directory
 * and is not written inside the record.
 *
 * @param parentId the node view of the same diagram this view is drawn inside (the view of an
 *     element that contains this view's element, {@link ViewNesting}), or null for a top-level view
 * @param x the left edge: relative to the parent view's left edge when {@code parentId} is set, so
 *     moving a parent moves its nested views without rewriting them
 * @param y the top edge, relative to the parent view's top edge likewise
 */
public record DiagramNode(
    UUID id,
    UUID diagramId,
    UUID elementId,
    UUID parentId,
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
    if (id.equals(parentId)) throw new IllegalArgumentException("A view cannot be its own parent");
  }

  /** A top-level view. */
  public DiagramNode(
      UUID id,
      UUID diagramId,
      UUID elementId,
      BigDecimal x,
      BigDecimal y,
      BigDecimal width,
      BigDecimal height,
      Style style,
      Extensions extensions) {
    this(id, diagramId, elementId, null, x, y, width, height, style, extensions);
  }

  /** The stored bounds: relative to the parent view when there is one. */
  public Bounds bounds() {
    return new Bounds(x, y, width, height);
  }

  public DiagramNode withBounds(Bounds b) {
    return new DiagramNode(
        id, diagramId, elementId, parentId, b.x(), b.y(), b.width(), b.height(), style, extensions);
  }

  /** This view nested in {@code newParentId} (null: top level) with stored bounds {@code b}. */
  public DiagramNode withParent(UUID newParentId, Bounds b) {
    return new DiagramNode(
        id,
        diagramId,
        elementId,
        newParentId,
        b.x(),
        b.y(),
        b.width(),
        b.height(),
        style,
        extensions);
  }

  public DiagramNode withStyle(Style newStyle) {
    return new DiagramNode(
        id, diagramId, elementId, parentId, x, y, width, height, newStyle, extensions);
  }

  public DiagramNode movedTo(double newX, double newY) {
    return new DiagramNode(
        id,
        diagramId,
        elementId,
        parentId,
        Geometry.round(newX),
        Geometry.round(newY),
        width,
        height,
        style,
        extensions);
  }
}
