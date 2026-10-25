package dev.architect.commands;

import static dev.architect.commands.Problems.*;

import dev.architect.model.*;
import java.math.BigDecimal;
import java.util.*;

/**
 * Moves node views (and optionally edge routes) by one offset: the persistent result of one drag
 * gesture or arrow-key move. Moved nodes keep their size. Ports attached to a moved component view
 * move with it (ADR 0006). Views nested in a moved node move with it without being rewritten, since
 * their positions are relative to it; a listed view nested in another listed view is moved once, by
 * its parent. An edge's bend points move with it when the edge is listed or when both of its end
 * nodes move (directly or with a parent); an edge with only one moving end keeps its manually
 * placed bend points, and its end points follow the node because they are derived from the node
 * bounds, not stored. Nothing else is rewritten.
 */
public record MoveViews(Set<UUID> viewIds, BigDecimal dx, BigDecimal dy) implements Command {
  public MoveViews {
    viewIds = Collections.unmodifiableSortedSet(new TreeSet<>(viewIds));
    if (viewIds.isEmpty()) throw new IllegalArgumentException("Nothing to move");
    dx = Geometry.canonical(dx);
    dy = Geometry.canonical(dy);
  }

  public static MoveViews of(Collection<UUID> viewIds, double dx, double dy) {
    return new MoveViews(new TreeSet<>(viewIds), Geometry.round(dx), Geometry.round(dy));
  }

  @Override
  public void execute(EditContext ctx) {
    if (dx.signum() == 0 && dy.signum() == 0) return;
    var nodes = new TreeSet<UUID>();
    var edges = new TreeSet<UUID>();
    for (var id : viewIds) {
      if (ctx.node(id).isPresent()) nodes.add(id);
      else if (ctx.edge(id).isPresent()) edges.add(id);
      else throw reject(NOT_FOUND, "No node or edge view has ID " + id, id);
    }
    for (var nodeId : List.copyOf(nodes))
      for (var port : ViewSupport.attachedPorts(ctx, ctx.node(nodeId).orElseThrow()))
        nodes.add(port.id());
    var carried = new TreeSet<>(nodes);
    for (var nodeId : nodes)
      carried.addAll(ViewSupport.descendants(ctx, ctx.node(nodeId).orElseThrow()));
    nodes.removeIf(id -> hasMovedAncestor(ctx, id, carried));
    for (var nodeId : carried)
      for (var edgeId : ctx.edgesAt(nodeId)) {
        var edge = ctx.edge(edgeId).orElseThrow();
        if (carried.contains(edge.sourceId()) && carried.contains(edge.targetId()))
          edges.add(edgeId);
      }
    for (var nodeId : nodes) {
      var node = ctx.node(nodeId).orElseThrow();
      ctx.put(node.withBounds(node.bounds().translate(dx, dy)));
    }
    for (var edgeId : edges) {
      var edge = ctx.edge(edgeId).orElseThrow();
      if (!edge.points().isEmpty()) ctx.put(edge.translated(dx, dy));
    }
  }

  /** Whether a view that {@code moved} contains is a parent of {@code id}, directly or not. */
  private static boolean hasMovedAncestor(EditContext ctx, UUID id, Set<UUID> moved) {
    var seen = new HashSet<UUID>();
    for (var parent = ctx.node(id).map(DiagramNode::parentId).orElse(null);
        parent != null && seen.add(parent);
        parent = ctx.node(parent).map(DiagramNode::parentId).orElse(null))
      if (moved.contains(parent)) return true;
    return false;
  }

  @Override
  public String label() {
    return viewIds.size() == 1 ? "Move shape" : "Move " + viewIds.size() + " shapes";
  }
}
