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
        var portRect = Rect.of(port.bounds());
        hosts.stream()
            .filter(h -> Ports.isAttached(Rect.of(h.bounds()), portRect))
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
    };
  }
}
