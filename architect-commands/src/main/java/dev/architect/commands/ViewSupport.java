package dev.architect.commands;

import static dev.architect.commands.Problems.*;

import dev.architect.diagrams.*;
import dev.architect.model.*;
import java.util.*;

/** Lookups shared by the view commands. */
final class ViewSupport {
  private ViewSupport() {}

  static Diagram requireDiagram(EditContext ctx, UUID diagramId) {
    return ctx.diagram(diagramId)
        .orElseThrow(() -> reject(NOT_FOUND, "No diagram has ID " + diagramId, diagramId));
  }

  /** Sequence views belong to exactly one interaction; its frame is the diagram itself. */
  static void checkInteraction(EditContext ctx, Diagram diagram, Element element) {
    if (diagram.kind() != DiagramKind.SEQUENCE_DIAGRAM) return;
    if (element instanceof UmlInteraction)
      throw reject(INVALID_VIEW_KIND, "The diagram itself is the interaction frame", element.id());
    var lookup = lookup(ctx);
    var interaction = Interactions.interactionOf(lookup, element.id()).orElse(null);
    if (interaction == null) return;
    var owner = ctx.element(diagram.ownerId()).orElse(null);
    UUID expected = owner instanceof UmlInteraction ? owner.id() : null;
    for (var id : ctx.diagramViews(diagram.id())) {
      var node = ctx.node(id).orElse(null);
      if (node == null) continue;
      var shown = Interactions.interactionOf(lookup, node.elementId()).orElse(null);
      if (shown == null) continue;
      if (!interaction.equals(shown))
        throw reject(
            INVALID_VIEW_KIND, "A sequence diagram shows a single interaction", element.id());
      expected = shown;
    }
    if (owner instanceof UmlInteraction) expected = owner.id();
    if (expected != null && !interaction.equals(expected))
      throw reject(
          INVALID_VIEW_KIND, "A sequence diagram shows a single interaction", element.id());
    if (!(owner instanceof UmlInteraction))
      ctx.put(
          new Diagram(
              diagram.id(),
              interaction,
              diagram.kind(),
              diagram.name(),
              diagram.documentation(),
              diagram.extensions()));
  }

  static DiagramNode requireNode(EditContext ctx, UUID id) {
    return ctx.node(id).orElseThrow(() -> reject(NOT_FOUND, "No node view has ID " + id, id));
  }

  static DiagramEdge requireEdge(EditContext ctx, UUID id) {
    return ctx.edge(id).orElseThrow(() -> reject(NOT_FOUND, "No edge view has ID " + id, id));
  }

  /**
   * Port views attached to node view {@code host} (ADR 0006): views on the same diagram of ports
   * owned by the host's component whose center is on the host's boundary. As in {@link
   * DiagramScene#host}, a port on the boundary of several views of its component belongs to the one
   * with the smallest ID.
   */
  static List<DiagramNode> attachedPorts(EditContext ctx, DiagramNode host) {
    var component = ctx.element(host.elementId()).orElse(null);
    if (!(component instanceof UmlComponent)) return List.of();
    var hosts = sameDiagramNodes(ctx, host.diagramId(), component.id());
    var out = new ArrayList<DiagramNode>();
    for (var child : ctx.children(component.id())) {
      if (!(child instanceof UmlPort)) continue;
      for (var port : sameDiagramNodes(ctx, host.diagramId(), child.id())) {
        var portRect = absolute(ctx, port);
        hosts.stream()
            .filter(h -> Ports.isAttached(absolute(ctx, h), portRect))
            .map(DiagramNode::id)
            .min(Comparator.naturalOrder())
            .filter(host.id()::equals)
            .ifPresent(h -> out.add(port));
      }
    }
    return out;
  }

  /** Node views of {@code elementId} on diagram {@code diagramId}, sorted by ID. */
  static List<DiagramNode> sameDiagramNodes(EditContext ctx, UUID diagramId, UUID elementId) {
    return ctx.views(elementId).stream()
        .map(id -> ctx.node(id).orElse(null))
        .filter(n -> n != null && n.diagramId().equals(diagramId))
        .toList();
  }

  /** The transaction's current elements, for notation (default sizes include new members). */
  static Notation.Lookup lookup(EditContext ctx) {
    return new Notation.Lookup() {
      @Override
      public Optional<Element> element(UUID id) {
        return ctx.element(id);
      }

      @Override
      public List<Element> children(UUID ownerId) {
        return ctx.children(ownerId).stream().sorted(ModelSnapshot.TREE_ORDER).toList();
      }

      @Override
      public List<Element> referrers(UUID targetId, String field) {
        return ctx.incoming(targetId).stream()
            .filter(u -> u.field().equals(field))
            .map(u -> ctx.element(u.sourceId()).orElse(null))
            .filter(Objects::nonNull)
            .toList();
      }
    };
  }

  /** The views nested directly in node view {@code parent}, sorted by ID. */
  static List<DiagramNode> nested(EditContext ctx, DiagramNode parent) {
    return ctx.diagramViews(parent.diagramId()).stream()
        .map(id -> ctx.node(id).orElse(null))
        .filter(n -> n != null && parent.id().equals(n.parentId()))
        .sorted(Comparator.comparing(DiagramNode::id))
        .toList();
  }

  /** Every view nested in node view {@code parent}, directly or through other nested views. */
  static Set<UUID> descendants(EditContext ctx, DiagramNode parent) {
    var out = new TreeSet<UUID>();
    var queue = new ArrayDeque<DiagramNode>(List.of(parent));
    while (!queue.isEmpty())
      for (var child : nested(ctx, queue.poll())) if (out.add(child.id())) queue.add(child);
    return out;
  }

  /** The diagram position of node view {@code id}'s top-left corner; (0, 0) for null. */
  static Pt origin(EditContext ctx, UUID id) {
    double x = 0, y = 0;
    var seen = new HashSet<UUID>();
    for (var n = id == null ? null : ctx.node(id).orElse(null);
        n != null && seen.add(n.id());
        n = n.parentId() == null ? null : ctx.node(n.parentId()).orElse(null)) {
      x += n.x().doubleValue();
      y += n.y().doubleValue();
    }
    return new Pt(x, y);
  }

  /** A node view's bounds in diagram coordinates. */
  static Rect absolute(EditContext ctx, DiagramNode node) {
    var origin = origin(ctx, node.parentId());
    return Rect.of(node.bounds()).translate(origin.x(), origin.y());
  }

  /**
   * Rejects nesting a view of {@code element} in node view {@code parentId} on diagram {@code
   * diagram} unless the parent is a node of that diagram showing an element that contains it
   * ({@link ViewNesting}). {@code viewId} is the nested view, which the parent must not be nested
   * in; null for a new view.
   */
  static DiagramNode requireParent(
      EditContext ctx, Diagram diagram, UUID parentId, Element element, UUID viewId) {
    var parent =
        ctx.node(parentId)
            .filter(p -> p.diagramId().equals(diagram.id()))
            .orElseThrow(
                () ->
                    reject(NOT_FOUND, "No node view of this diagram has ID " + parentId, parentId));
    if (!ViewNesting.allowed(diagram.kind()))
      throw reject(INVALID_NESTING, "Views on a sequence diagram cannot be nested", parentId);
    var container = ctx.element(parent.elementId()).orElse(null);
    if (container == null || !ViewNesting.canNest(lookup(ctx), element, container))
      throw reject(
          INVALID_NESTING,
          "'"
              + element.label()
              + "' cannot be drawn inside '"
              + (container == null ? parent.elementId() : container.label())
              + "': only views of elements that contain it (owners and partitions) can hold it",
          parentId);
    if (viewId != null) {
      var seen = new HashSet<UUID>();
      for (var n = parent;
          n != null && seen.add(n.id());
          n = n.parentId() == null ? null : ctx.node(n.parentId()).orElse(null))
        if (n.id().equals(viewId))
          throw reject(INVALID_NESTING, "A view cannot be nested in itself", viewId);
    }
    return parent;
  }
}
