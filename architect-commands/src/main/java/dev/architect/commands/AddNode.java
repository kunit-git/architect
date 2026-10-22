package dev.architect.commands;

import static dev.architect.commands.Problems.*;

import dev.architect.diagrams.*;
import dev.architect.model.*;
import java.math.BigDecimal;
import java.util.*;

/**
 * Adds a node view of an existing element to a diagram. The element is not changed; an element may
 * have any number of views on any number of diagrams.
 *
 * @param id the view's ID, or null to generate one; it is reported by {@link
 *     CommitResult#created()}
 * @param position the top-left corner
 * @param width the width, or null (with {@code height}) for the notation's default size of the
 *     element's current content ({@link Notation#defaultSize}), so desktop and agent edits create
 *     the same geometry. A default-sized port is placed on the boundary of its component's view
 *     nearest to {@code position} when the diagram shows the component (ADR 0006).
 */
public record AddNode(
    UUID id, UUID diagramId, UUID elementId, Point position, BigDecimal width, BigDecimal height)
    implements Command {
  public AddNode {
    Objects.requireNonNull(diagramId);
    Objects.requireNonNull(elementId);
    Objects.requireNonNull(position);
    if ((width == null) != (height == null))
      throw new IllegalArgumentException("Give both width and height, or neither");
  }

  public AddNode(UUID id, UUID diagramId, UUID elementId, Bounds bounds) {
    this(
        id,
        diagramId,
        elementId,
        new Point(bounds.x(), bounds.y()),
        bounds.width(),
        bounds.height());
  }

  /** A node of the default size at {@code position}. */
  public static AddNode defaultSize(UUID id, UUID diagramId, UUID elementId, Point position) {
    return new AddNode(id, diagramId, elementId, position, null, null);
  }

  @Override
  public void execute(EditContext ctx) {
    ViewSupport.requireDiagram(ctx, diagramId);
    var element = ctx.requireElement(elementId);
    var newId = id == null ? ctx.newId() : id;
    if (ctx.inUse(newId)) throw reject(DUPLICATE_ID, "ID " + newId + " is already in use", newId);
    if (!UmlRules.NODE_ELEMENTS.contains(element.kind()))
      throw reject(
          INVALID_VIEW_KIND,
          "A "
              + element.kind().jsonName()
              + " cannot be shown as a node; node kinds: "
              + UmlRules.NODE_ELEMENTS.stream().map(ElementKind::jsonName).toList(),
          elementId);
    Bounds bounds;
    if (width != null) bounds = new Bounds(position.x(), position.y(), width, height);
    else {
      var size = Notation.defaultSize(Notation.node(ViewSupport.lookup(ctx), element));
      bounds =
          new Bounds(
              position.x(),
              position.y(),
              Geometry.round(size.width()),
              Geometry.round(size.height()));
      if (element instanceof UmlPort port) bounds = attach(ctx, port, bounds);
    }
    ctx.put(
        new DiagramNode(
            newId,
            diagramId,
            elementId,
            bounds.x(),
            bounds.y(),
            bounds.width(),
            bounds.height(),
            Style.DEFAULT,
            Extensions.NONE));
    ctx.created(newId);
  }

  /** {@code bounds} moved onto the nearest boundary of a view of the port's component, if any. */
  private Bounds attach(EditContext ctx, UmlPort port, Bounds bounds) {
    var rect = Rect.of(bounds);
    var corner = new Pt(rect.x(), rect.y());
    Rect best = null;
    double distance = Double.POSITIVE_INFINITY;
    for (var host : ViewSupport.sameDiagramNodes(ctx, diagramId, port.ownerId())) {
      var hostRect = Rect.of(host.bounds());
      double d = Ports.nearest(hostRect, corner).distance(corner);
      if (d < distance) {
        distance = d;
        best = hostRect;
      }
    }
    return best == null ? bounds : Ports.attach(best, rect, corner).toBounds();
  }

  @Override
  public String label() {
    return "Add to diagram";
  }
}
