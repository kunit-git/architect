package dev.architect.diagrams;

import dev.architect.model.*;
import java.util.*;

/**
 * The computed view model of one diagram: every node view with its content and bounds, and every
 * drawable edge view with its full route, in paint order. A scene is an immutable value derived
 * from one model snapshot; it is never persisted. Interaction previews (dragging, resizing,
 * rerouting) derive new scenes with {@link #translated}, {@link #withNodeBounds} and {@link
 * #withBends}, so the model is changed once, when the gesture ends.
 *
 * <p>Paint order: packages first (they act as backgrounds), then larger nodes before smaller ones,
 * ties broken by view ID; edges are painted after all nodes, ordered by view ID. Hit testing uses
 * the reverse order, so the topmost item wins.
 */
public final class DiagramScene {
  /** A node view as drawn. {@code kind} is null when the element is missing. */
  public record NodeShape(
      UUID id, UUID elementId, ElementKind kind, Rect bounds, Style style, NodeContent content) {
    public NodeLayout layout() {
      return NodeLayout.of(bounds, content);
    }
  }

  /**
   * An edge view as drawn.
   *
   * @param bends the stored bend points
   * @param path the full polyline: derived source end point, bend points, derived target end point
   */
  public record EdgeShape(
      UUID id,
      UUID elementId,
      ElementKind kind,
      UUID sourceId,
      UUID targetId,
      List<Pt> bends,
      List<Pt> path,
      EdgeNotation notation,
      Style style) {}

  private record EdgeBase(
      UUID id,
      UUID elementId,
      ElementKind kind,
      UUID sourceId,
      UUID targetId,
      List<Pt> bends,
      EdgeNotation notation,
      Style style) {}

  private static final Comparator<NodeShape> PAINT_ORDER =
      Comparator.<NodeShape>comparingInt(n -> n.kind() == ElementKind.PACKAGE ? 0 : 1)
          .thenComparing(n -> -(n.bounds().width() * n.bounds().height()))
          .thenComparing(NodeShape::id);

  private final Diagram diagram;
  private final List<NodeShape> nodes;
  private final Map<UUID, NodeShape> nodesById = new HashMap<>();
  private final List<EdgeBase> edgeBases;
  private final List<EdgeShape> edges = new ArrayList<>();
  private final Map<UUID, EdgeShape> edgesById = new HashMap<>();

  private DiagramScene(Diagram diagram, Collection<NodeShape> nodes, List<EdgeBase> edgeBases) {
    this.diagram = diagram;
    this.nodes = nodes.stream().sorted(PAINT_ORDER).toList();
    for (var n : this.nodes) nodesById.put(n.id(), n);
    this.edgeBases = edgeBases.stream().sorted(Comparator.comparing(EdgeBase::id)).toList();
    route();
  }

  /** The scene of diagram {@code diagramId}; empty if the diagram does not exist. */
  public static DiagramScene of(ModelSnapshot snapshot, ModelIndex index, UUID diagramId) {
    var diagram = snapshot.diagrams().get(diagramId);
    var nodes = new ArrayList<NodeShape>();
    var edges = new ArrayList<EdgeBase>();
    for (var viewId : index.diagramViews(diagramId)) {
      var node = snapshot.nodes().get(viewId);
      if (node != null) {
        var element = snapshot.elements().get(node.elementId());
        nodes.add(
            new NodeShape(
                node.id(),
                node.elementId(),
                element == null ? null : element.kind(),
                Rect.of(node.bounds()),
                node.style(),
                Notation.node(snapshot, index, element)));
      }
    }
    var nodeElements = new HashMap<UUID, UUID>();
    for (var n : nodes) nodeElements.put(n.id(), n.elementId());
    for (var viewId : index.diagramViews(diagramId)) {
      var edge = snapshot.edges().get(viewId);
      if (edge == null) continue;
      var relationship = snapshot.elements().get(edge.elementId());
      var sourceElement = nodeElements.get(edge.sourceId());
      var targetElement = nodeElements.get(edge.targetId());
      boolean reversed = false;
      if (relationship instanceof Association && sourceElement != null && targetElement != null) {
        var ends = UmlRules.relationshipEnds(relationship);
        reversed =
            !ends.equals(List.of(sourceElement, targetElement))
                && ends.equals(List.of(targetElement, sourceElement));
      }
      edges.add(
          new EdgeBase(
              edge.id(),
              edge.elementId(),
              relationship == null ? null : relationship.kind(),
              edge.sourceId(),
              edge.targetId(),
              edge.points().stream().map(Pt::of).toList(),
              relationship == null
                  ? new EdgeNotation(
                      true,
                      EdgeNotation.Decoration.NONE,
                      EdgeNotation.Decoration.NONE,
                      "(missing relationship)",
                      List.of(),
                      List.of())
                  : Notation.edge(relationship, reversed),
              edge.style()));
    }
    return new DiagramScene(diagram, nodes, edges);
  }

  /** Builds the index first; for exports and tests. */
  public static DiagramScene of(ModelSnapshot snapshot, UUID diagramId) {
    return of(snapshot, ModelIndex.of(snapshot), diagramId);
  }

  private void route() {
    // Group straight edges by their unordered node pair, and loops by node, for tie-breaks.
    var groups = new HashMap<List<UUID>, List<EdgeBase>>();
    for (var e : edgeBases) {
      if (!nodesById.containsKey(e.sourceId()) || !nodesById.containsKey(e.targetId())) continue;
      if (!e.bends().isEmpty()) continue;
      var pair =
          e.sourceId().compareTo(e.targetId()) <= 0
              ? List.of(e.sourceId(), e.targetId())
              : List.of(e.targetId(), e.sourceId());
      groups.computeIfAbsent(pair, k -> new ArrayList<>()).add(e);
    }
    for (var e : edgeBases) {
      var source = nodesById.get(e.sourceId());
      var target = nodesById.get(e.targetId());
      if (source == null || target == null) continue;
      boolean self = e.sourceId().equals(e.targetId());
      double offset = 0;
      int loopIndex = 0;
      if (e.bends().isEmpty()) {
        var pair =
            e.sourceId().compareTo(e.targetId()) <= 0
                ? List.of(e.sourceId(), e.targetId())
                : List.of(e.targetId(), e.sourceId());
        var group = groups.get(pair);
        int k = group.indexOf(e);
        if (self) loopIndex = k;
        else {
          offset = (k - (group.size() - 1) / 2.0) * Routing.PARALLEL_SPACING;
          // Measure the shift from the smaller view ID, whatever the edge's direction.
          if (!e.sourceId().equals(pair.getFirst())) offset = -offset;
        }
      }
      var path =
          Routing.route(source.bounds(), target.bounds(), e.bends(), self, offset, loopIndex);
      var shape =
          new EdgeShape(
              e.id(),
              e.elementId(),
              e.kind(),
              e.sourceId(),
              e.targetId(),
              e.bends(),
              path,
              e.notation(),
              e.style());
      edges.add(shape);
      edgesById.put(e.id(), shape);
    }
  }

  /** The diagram record, or null if it does not exist (any more). */
  public Diagram diagram() {
    return diagram;
  }

  /** Node shapes in paint order. */
  public List<NodeShape> nodes() {
    return nodes;
  }

  /** Drawable edge shapes in paint order; edges whose end views are missing are left out. */
  public List<EdgeShape> edges() {
    return Collections.unmodifiableList(edges);
  }

  public Optional<NodeShape> node(UUID id) {
    return Optional.ofNullable(nodesById.get(id));
  }

  public Optional<EdgeShape> edge(UUID id) {
    return Optional.ofNullable(edgesById.get(id));
  }

  public boolean contains(UUID viewId) {
    return nodesById.containsKey(viewId) || edgesById.containsKey(viewId);
  }

  /** IDs of the views showing {@code elementId}, nodes first, each sorted by ID. */
  public List<UUID> viewsOf(UUID elementId) {
    var out = new ArrayList<UUID>();
    nodes.stream()
        .filter(n -> n.elementId().equals(elementId))
        .map(NodeShape::id)
        .sorted()
        .forEach(out::add);
    edges.stream()
        .filter(e -> e.elementId().equals(elementId))
        .map(EdgeShape::id)
        .sorted()
        .forEach(out::add);
    return out;
  }

  /** The topmost view at {@code p}: an edge within {@code tolerance}, else a node containing it. */
  public Optional<UUID> hit(Pt p, double tolerance) {
    for (int i = edges.size() - 1; i >= 0; i--)
      if (Routing.distance(edges.get(i).path(), p) <= tolerance)
        return Optional.of(edges.get(i).id());
    for (int i = nodes.size() - 1; i >= 0; i--)
      if (nodes.get(i).bounds().contains(p)) return Optional.of(nodes.get(i).id());
    return Optional.empty();
  }

  /** Views lying completely inside {@code area} (marquee selection), nodes first, by ID. */
  public List<UUID> within(Rect area) {
    var out = new ArrayList<UUID>();
    nodes.stream()
        .filter(n -> area.contains(n.bounds()))
        .map(NodeShape::id)
        .sorted()
        .forEach(out::add);
    edges.stream()
        .filter(e -> e.path().stream().allMatch(area::contains))
        .map(EdgeShape::id)
        .sorted()
        .forEach(out::add);
    return out;
  }

  /** The area covered by all nodes, routes and labels; null for an empty diagram. */
  public Rect extent() {
    Rect extent = null;
    for (var n : nodes) {
      var r = n.bounds();
      if (n.content().shape() == NodeContent.Shape.PORT)
        r = r.union(new Rect(r.maxX(), r.maxY(), Notation.textWidth(n.content().name()) + 4, 16));
      extent = extent == null ? r : extent.union(r);
    }
    for (var e : edges) {
      var path = e.path();
      for (var p : path) {
        var r = new Rect(p.x(), p.y(), 0, 0).grow(16);
        extent = extent == null ? r : extent.union(r);
      }
      var labels = new ArrayList<Routing.Label>();
      labels.addAll(Routing.endLabels(e.notation().sourceLabels(), path.get(0), path.get(1)));
      labels.addAll(
          Routing.endLabels(
              e.notation().targetLabels(), path.getLast(), path.get(path.size() - 2)));
      if (!e.notation().label().isEmpty())
        labels.add(new Routing.Label(e.notation().label(), Routing.midpoint(path).plus(0, -6)));
      for (var label : labels) {
        double width = Notation.textWidth(label.text());
        var r =
            new Rect(label.baseline().x() - width / 2, label.baseline().y() - 12, width, 16)
                .grow(4);
        extent = extent == null ? r : extent.union(r);
      }
    }
    return extent;
  }

  /**
   * A preview with node views moved by an offset. As in {@code MoveViews}, an edge's bend points
   * move with it when the edge is listed or both of its end nodes move.
   */
  public DiagramScene translated(Collection<UUID> viewIds, double dx, double dy) {
    var ids = new HashSet<>(viewIds);
    var moved = new ArrayList<NodeShape>();
    for (var n : nodes)
      moved.add(
          ids.contains(n.id())
              ? new NodeShape(
                  n.id(),
                  n.elementId(),
                  n.kind(),
                  n.bounds().translate(dx, dy),
                  n.style(),
                  n.content())
              : n);
    var bases = new ArrayList<EdgeBase>();
    for (var e : edgeBases) {
      boolean carry =
          ids.contains(e.id()) || (ids.contains(e.sourceId()) && ids.contains(e.targetId()));
      bases.add(carry ? withBends(e, e.bends().stream().map(p -> p.plus(dx, dy)).toList()) : e);
    }
    return new DiagramScene(diagram, moved, bases);
  }

  /** A preview with one node's bounds replaced (resizing). */
  public DiagramScene withNodeBounds(UUID nodeId, Rect bounds) {
    var changed = new ArrayList<NodeShape>();
    for (var n : nodes)
      changed.add(
          n.id().equals(nodeId)
              ? new NodeShape(n.id(), n.elementId(), n.kind(), bounds, n.style(), n.content())
              : n);
    return new DiagramScene(diagram, changed, edgeBases);
  }

  /** A preview with one edge's bend points replaced (route editing). */
  public DiagramScene withBends(UUID edgeId, List<Pt> bends) {
    var bases = new ArrayList<EdgeBase>();
    for (var e : edgeBases) bases.add(e.id().equals(edgeId) ? withBends(e, bends) : e);
    return new DiagramScene(diagram, nodes, bases);
  }

  private static EdgeBase withBends(EdgeBase e, List<Pt> bends) {
    return new EdgeBase(
        e.id(),
        e.elementId(),
        e.kind(),
        e.sourceId(),
        e.targetId(),
        List.copyOf(bends),
        e.notation(),
        e.style());
  }
}
