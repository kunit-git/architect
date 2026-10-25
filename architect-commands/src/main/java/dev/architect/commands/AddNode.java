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
 * @param parentId the node view to draw the new view inside, or null for a top-level view; its
 *     element must contain the element ({@link ViewNesting})
 * @param position the top-left corner, relative to the parent view's top-left corner when {@code
 *     parentId} is set
 * @param width the width, or null (with {@code height}) for the notation's default size of the
 *     element's current content ({@link Notation#defaultSize}), so desktop and agent edits create
 *     the same geometry. A default-sized port is placed on the boundary of its component's view
 *     nearest to {@code position} when the diagram shows the component (ADR 0006), in that view's
 *     frame: it takes the component view's parent.
 */
public record AddNode(
    UUID id,
    UUID diagramId,
    UUID elementId,
    UUID parentId,
    Point position,
    BigDecimal width,
    BigDecimal height)
    implements Command {
  public AddNode {
    Objects.requireNonNull(diagramId);
    Objects.requireNonNull(elementId);
    Objects.requireNonNull(position);
    if ((width == null) != (height == null))
      throw new IllegalArgumentException("Give both width and height, or neither");
  }

  /** A top-level view. */
  public AddNode(
      UUID id,
      UUID diagramId,
      UUID elementId,
      Point position,
      BigDecimal width,
      BigDecimal height) {
    this(id, diagramId, elementId, null, position, width, height);
  }

  public AddNode(UUID id, UUID diagramId, UUID elementId, Bounds bounds) {
    this(id, diagramId, elementId, null, bounds);
  }

  /** A view with stored {@code bounds}, nested in {@code parentId} when not null. */
  public AddNode(UUID id, UUID diagramId, UUID elementId, UUID parentId, Bounds bounds) {
    this(
        id,
        diagramId,
        elementId,
        parentId,
        new Point(bounds.x(), bounds.y()),
        bounds.width(),
        bounds.height());
  }

  /** A top-level node of the default size at {@code position}. */
  public static AddNode defaultSize(UUID id, UUID diagramId, UUID elementId, Point position) {
    return defaultSize(id, diagramId, elementId, null, position);
  }

  /** A node of the default size at {@code position}, nested in {@code parentId} when not null. */
  public static AddNode defaultSize(
      UUID id, UUID diagramId, UUID elementId, UUID parentId, Point position) {
    return new AddNode(id, diagramId, elementId, parentId, position, null, null);
  }

  @Override
  public void execute(EditContext ctx) {
    var diagram = ViewSupport.requireDiagram(ctx, diagramId);
    var element = ctx.requireElement(elementId);
    ViewSupport.checkInteraction(ctx, diagram, element);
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
    var parent = parentId;
    if (parent != null && !(element instanceof UmlPort))
      ViewSupport.requireParent(ctx, diagram, parent, element, null);
    Bounds bounds;
    if (width != null) bounds = new Bounds(position.x(), position.y(), width, height);
    else {
      var size =
          Notation.defaultSize(Notation.node(ViewSupport.lookup(ctx), element, diagram.kind()));
      bounds =
          new Bounds(
              position.x(),
              position.y(),
              Geometry.round(size.width()),
              Geometry.round(size.height()));
      if (element instanceof UmlPort port) {
        var placed = attach(ctx, port, bounds, parent);
        bounds = placed.getKey();
        parent = placed.getValue().orElse(null);
      }
    }
    // A port sits on its component's boundary, in the frame of that component's view.
    if (element instanceof UmlPort port && parent != null) {
      var frames = new HashSet<UUID>();
      for (var host : ViewSupport.sameDiagramNodes(ctx, diagramId, port.ownerId()))
        if (host.parentId() != null) frames.add(host.parentId());
      if (!frames.contains(parent))
        throw reject(
            INVALID_NESTING,
            "A port is not drawn inside a shape: it sits on its component's boundary",
            parent);
    }
    ctx.put(
        new DiagramNode(
            newId,
            diagramId,
            elementId,
            parent,
            bounds.x(),
            bounds.y(),
            bounds.width(),
            bounds.height(),
            Style.DEFAULT,
            Extensions.NONE));
    ctx.created(newId);
  }

  /**
   * {@code bounds} (relative to {@code parent}) moved onto the nearest boundary of a view of the
   * port's component, in that view's frame, with the parent the port view takes: the component
   * view's. Unchanged when the diagram does not show the component.
   */
  private Map.Entry<Bounds, Optional<UUID>> attach(
      EditContext ctx, UmlPort port, Bounds bounds, UUID parent) {
    var origin = ViewSupport.origin(ctx, parent);
    var rect = Rect.of(bounds).translate(origin.x(), origin.y());
    var corner = new Pt(rect.x(), rect.y());
    DiagramNode best = null;
    Rect bestRect = null;
    double distance = Double.POSITIVE_INFINITY;
    for (var host : ViewSupport.sameDiagramNodes(ctx, diagramId, port.ownerId())) {
      var hostRect = ViewSupport.absolute(ctx, host);
      double d = Ports.nearest(hostRect, corner).distance(corner);
      if (d < distance) {
        distance = d;
        best = host;
        bestRect = hostRect;
      }
    }
    if (best == null) return Map.entry(bounds, Optional.ofNullable(parent));
    var frame = ViewSupport.origin(ctx, best.parentId());
    var attached = Ports.attach(bestRect, rect, corner).translate(-frame.x(), -frame.y());
    return Map.entry(attached.toBounds(), Optional.ofNullable(best.parentId()));
  }

  @Override
  public String label() {
    return "Add to diagram";
  }
}
