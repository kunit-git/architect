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
 * <p>Node bounds are in diagram coordinates: a nested view's stored position, relative to its
 * parent view, is resolved here, so a parent and everything drawn inside it move together.
 *
 * <p>Paint order: parents before the views nested in them, then packages first (they act as
 * backgrounds), then larger nodes before smaller ones, ties broken by view ID; edges are painted
 * after all nodes, ordered by view ID. Hit testing uses the reverse order, so the topmost item
 * wins.
 *
 * <p>On a sequence diagram the vertical geometry is derived ({@link SequenceLayout}): lifelines
 * extend over the messages' rows, messages are drawn at their rows, and combined fragments get
 * derived bounds. Every diagram has a separate resizable frame containing its complete content. The
 * frame also defines the export bounds.
 */
public final class DiagramScene {
  /**
   * A node view as drawn. {@code kind} is null when the element is missing; {@code parentId} is the
   * view it is nested in, or null (also when the stored parent is not on this diagram).
   */
  public record NodeShape(
      UUID id,
      UUID elementId,
      ElementKind kind,
      Rect bounds,
      Style style,
      NodeContent content,
      UUID parentId) {
    NodeShape withBounds(Rect r) {
      return new NodeShape(id, elementId, kind, r, style, content, parentId);
    }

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

  private static final Comparator<NodeShape> SIBLING_ORDER =
      Comparator.<NodeShape>comparingInt(n -> n.kind() == ElementKind.PACKAGE ? 0 : 1)
          .thenComparing(n -> -(n.bounds().width() * n.bounds().height()))
          .thenComparing(NodeShape::id);

  private final Diagram diagram;
  private final NodeShape frame;
  private final List<NodeShape> nodes;
  private final Map<UUID, NodeShape> nodesById = new HashMap<>();
  private final Map<UUID, List<UUID>> nested = new HashMap<>();
  private final List<EdgeBase> edgeBases;
  private final List<EdgeShape> edges = new ArrayList<>();
  private final Map<UUID, EdgeShape> edgesById = new HashMap<>();

  /** Owning element of each port element shown, for attaching port views to their component. */
  private final Map<UUID, UUID> portOwners;

  private final Map<UUID, UUID> hosts = new HashMap<>();
  private final Map<UUID, List<UUID>> attached = new HashMap<>();
  private final Map<UUID, List<Glyph>> glyphs = new HashMap<>();

  /** The derived layout of a sequence diagram; null for other diagram kinds. */
  private final SequenceLayout sequence;

  private DiagramScene(
      Diagram diagram,
      Collection<NodeShape> nodes,
      List<EdgeBase> edgeBases,
      Map<UUID, UUID> portOwners,
      SequenceLayout sequence) {
    this.diagram = diagram;
    this.sequence = sequence;
    this.nodes = paintOrder(nodes);
    for (var n : this.nodes) nodesById.put(n.id(), n);
    for (var n : this.nodes)
      if (n.parentId() != null)
        nested.computeIfAbsent(n.parentId(), k -> new ArrayList<>()).add(n.id());
    nested.values().forEach(Collections::sort);
    this.edgeBases = edgeBases.stream().sorted(Comparator.comparing(EdgeBase::id)).toList();
    this.portOwners = portOwners;
    attachPorts();
    route();
    for (var n : this.nodes) {
      var list =
          new ArrayList<>(
              Symbols.node(n, host(n.id()).map(nodesById::get), !connectedOutward(n.id())));
      if (sequence != null) list.addAll(sequence.glyphs(n));
      glyphs.put(n.id(), List.copyOf(list));
    }
    for (var e : edges) glyphs.put(e.id(), Symbols.edge(e));
    frame =
        diagram == null
            ? null
            : DiagramFrame.shape(
                diagram, DiagramFrame.enclosing(DiagramFrame.bounds(diagram), contentExtent()));
    if (frame != null) {
      nodesById.put(frame.id(), frame);
      glyphs.put(frame.id(), DiagramFrame.glyphs(frame));
    }
  }

  /**
   * Parents before their nested views (depth first, in sibling order), so a view nested in a
   * smaller or later sibling is still drawn over it.
   */
  private static List<NodeShape> paintOrder(Collection<NodeShape> nodes) {
    var byParent = new HashMap<UUID, List<NodeShape>>();
    var ids = new HashSet<UUID>();
    for (var n : nodes) ids.add(n.id());
    var roots = new ArrayList<NodeShape>();
    for (var n : nodes)
      if (n.parentId() == null || !ids.contains(n.parentId())) roots.add(n);
      else byParent.computeIfAbsent(n.parentId(), k -> new ArrayList<>()).add(n);
    var out = new ArrayList<NodeShape>(nodes.size());
    var queue = new ArrayList<>(roots.stream().sorted(SIBLING_ORDER).toList());
    // Breadth-first by depth: every view after all views of smaller depth.
    for (int i = 0; i < queue.size(); i++) {
      var n = queue.get(i);
      out.add(n);
      var children = byParent.remove(n.id());
      if (children != null) queue.addAll(children.stream().sorted(SIBLING_ORDER).toList());
    }
    return List.copyOf(out);
  }

  /** The scene of diagram {@code diagramId}; empty if the diagram does not exist. */
  public static DiagramScene of(ModelSnapshot snapshot, ModelIndex index, UUID diagramId) {
    var diagram = snapshot.diagrams().get(diagramId);
    var lookup = Notation.lookup(snapshot, index);
    var nodes = new ArrayList<NodeShape>();
    var edges = new ArrayList<EdgeBase>();
    var portOwners = new HashMap<UUID, UUID>();
    var stored = new HashMap<UUID, DiagramNode>();
    for (var viewId : index.diagramViews(diagramId))
      Optional.ofNullable(snapshot.nodes().get(viewId)).ifPresent(n -> stored.put(n.id(), n));
    boolean nesting = diagram == null || ViewNesting.allowed(diagram.kind());
    var origins = new HashMap<UUID, Pt>();
    for (var viewId : index.diagramViews(diagramId)) {
      var node = stored.get(viewId);
      if (node != null) {
        var element = snapshot.elements().get(node.elementId());
        if (element instanceof UmlPort p) portOwners.put(p.id(), p.ownerId());
        var parent = nesting ? parentOf(stored, node) : null;
        var origin = parent == null ? new Pt(0, 0) : origin(stored, parent, origins);
        nodes.add(
            new NodeShape(
                node.id(),
                node.elementId(),
                element == null ? null : element.kind(),
                Rect.of(node.bounds()).translate(origin.x(), origin.y()),
                node.style(),
                Notation.node(lookup, element, diagram == null ? null : diagram.kind()),
                parent));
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
      if (relationship != null
          && UmlRules.isUndirected(relationship.kind())
          && sourceElement != null
          && targetElement != null) {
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
                  : Notation.edge(lookup, relationship, reversed),
              edge.style()));
    }
    // An interaction is the sequence diagram's frame, never a separate node on its canvas.
    if (diagram != null && diagram.kind() == DiagramKind.SEQUENCE_DIAGRAM)
      nodes.removeIf(n -> n.kind() == ElementKind.INTERACTION);
    SequenceLayout sequence = null;
    if (diagram != null && diagram.kind() == DiagramKind.SEQUENCE_DIAGRAM) {
      sequence =
          SequenceLayout.of(
              lookup,
              nodes.stream()
                  .map(n -> new SequenceLayout.NodeView(n.id(), n.elementId(), n.bounds()))
                  .toList(),
              edges.stream()
                  .map(
                      e ->
                          new SequenceLayout.EdgeView(
                              e.id(), e.elementId(), e.sourceId(), e.targetId()))
                  .toList());
      var placed = new ArrayList<NodeShape>();
      for (var n : nodes) {
        var bounds = sequence.bounds(n.id()).orElse(n.bounds());
        placed.add(n.withBounds(bounds));
      }
      nodes = placed;
    }
    return new DiagramScene(diagram, nodes, edges, Map.copyOf(portOwners), sequence);
  }

  /** Builds the index first; for exports and tests. */
  public static DiagramScene of(ModelSnapshot snapshot, UUID diagramId) {
    return of(snapshot, ModelIndex.of(snapshot), diagramId);
  }

  /** The node's parent on the diagram, or null when it has none there or nesting is cyclic. */
  private static UUID parentOf(Map<UUID, DiagramNode> stored, DiagramNode node) {
    if (node.parentId() == null || !stored.containsKey(node.parentId())) return null;
    var seen = new HashSet<UUID>();
    for (var n = node; n != null && n.parentId() != null; n = stored.get(n.parentId()))
      if (!seen.add(n.id())) return null;
    return node.parentId();
  }

  /** The diagram position of view {@code id}'s top-left corner, resolved through its parents. */
  private static Pt origin(Map<UUID, DiagramNode> stored, UUID id, Map<UUID, Pt> origins) {
    var known = origins.get(id);
    if (known != null) return known;
    var node = stored.get(id);
    var parent = parentOf(stored, node);
    var base = parent == null ? new Pt(0, 0) : origin(stored, parent, origins);
    var p = new Pt(base.x() + node.x().doubleValue(), base.y() + node.y().doubleValue());
    origins.put(id, p);
    return p;
  }

  /**
   * Attaches each port view to the view of its owning component whose boundary it sits on; with
   * several candidates the one with the smallest view ID wins.
   */
  private void attachPorts() {
    var byElement = new HashMap<UUID, List<NodeShape>>();
    for (var n : nodes) byElement.computeIfAbsent(n.elementId(), k -> new ArrayList<>()).add(n);
    for (var port : nodes) {
      var owner = portOwners.get(port.elementId());
      if (owner == null) continue;
      byElement.getOrDefault(owner, List.of()).stream()
          .filter(host -> Ports.isAttached(host.bounds(), port.bounds()))
          .map(NodeShape::id)
          .min(Comparator.naturalOrder())
          .ifPresent(
              host -> {
                hosts.put(port.id(), host);
                attached.computeIfAbsent(host, k -> new ArrayList<>()).add(port.id());
              });
    }
    attached.values().forEach(Collections::sort);
  }

  /**
   * True if a connector edge leaves an attached port view towards something outside its component
   * view, as a delegation from the enclosing component's port does: such an inner port's interfaces
   * are shown by that connector, so the port draws no balls or sockets over it.
   */
  private boolean connectedOutward(UUID portId) {
    var host = hosts.get(portId);
    if (host == null) return false;
    var hostBounds = nodesById.get(host).bounds();
    for (var e : edges) {
      if (e.kind() != ElementKind.CONNECTOR) continue;
      UUID other =
          e.sourceId().equals(portId)
              ? e.targetId()
              : e.targetId().equals(portId) ? e.sourceId() : null;
      if (other == null || other.equals(portId)) continue;
      var node = nodesById.get(other);
      if (node != null && !hostBounds.contains(node.bounds().center())) return true;
    }
    return false;
  }

  /**
   * The layout of a node shape of this scene: an attached port's name goes outside its component.
   */
  public NodeLayout layout(NodeShape node) {
    var host = hosts.get(node.id());
    var side =
        host == null ? null : Ports.side(nodesById.get(host).bounds(), node.bounds().center());
    return NodeLayout.of(node.bounds(), node.content(), side);
  }

  /** The component view a port view is attached to, if any. */
  public Optional<UUID> host(UUID portViewId) {
    return Optional.ofNullable(hosts.get(portViewId));
  }

  /** Port views attached to node view {@code nodeId}, sorted by ID. */
  public List<UUID> attachedPorts(UUID nodeId) {
    return Collections.unmodifiableList(attached.getOrDefault(nodeId, List.of()));
  }

  /**
   * Candidate component views for a port view: the views of the port's owner on this diagram, by
   * ID; empty if the view does not show a port.
   */
  public List<UUID> hostCandidates(UUID portViewId) {
    var port = nodesById.get(portViewId);
    var owner = port == null ? null : portOwners.get(port.elementId());
    if (owner == null) return List.of();
    return nodes.stream()
        .filter(n -> n.elementId().equals(owner))
        .map(NodeShape::id)
        .sorted()
        .toList();
  }

  /** Derived symbols of a view (component icon, port interfaces, ball-and-socket); never null. */
  public List<Glyph> glyphs(UUID viewId) {
    return glyphs.getOrDefault(viewId, List.of());
  }

  private void route() {
    // Group straight edges by their unordered node pair, and loops by node, for tie-breaks.
    var groups = new HashMap<List<UUID>, List<EdgeBase>>();
    for (var e : edgeBases) {
      if (!nodesById.containsKey(e.sourceId()) || !nodesById.containsKey(e.targetId())) continue;
      if (!e.bends().isEmpty() || sequenceRow(e).isPresent()) continue;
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
      var row = sequenceRow(e);
      if (row.isPresent()) {
        var messagePath = sequence.messagePath(row.get(), source.bounds(), target.bounds(), self);
        var shape =
            new EdgeShape(
                e.id(),
                e.elementId(),
                e.kind(),
                e.sourceId(),
                e.targetId(),
                e.bends(),
                messagePath,
                e.notation(),
                e.style());
        edges.add(shape);
        edgesById.put(e.id(), shape);
        continue;
      }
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
          outlineEnds(
              source,
              target,
              Routing.route(source.bounds(), target.bounds(), e.bends(), self, offset, loopIndex));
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

  /** The row of a message edge on a sequence diagram; empty for other edges and diagrams. */
  private Optional<SequenceLayout.Row> sequenceRow(EdgeBase e) {
    return sequence == null || e.kind() != ElementKind.MESSAGE
        ? Optional.empty()
        : sequence.row(e.elementId());
  }

  /**
   * The derived layout of a sequence diagram, for placing new messages and combined fragments;
   * empty for other diagram kinds.
   */
  public Optional<SequenceLayout> sequence() {
    return Optional.ofNullable(sequence);
  }

  /** Whether a view may be dragged: diagram frames and derived combined fragments stay in place. */
  public boolean movable(UUID viewId) {
    return !isFrame(viewId) && (sequence == null || !sequence.laidOut(viewId));
  }

  /**
   * Whether a node may be resized or an edge's bend points edited: not the lifelines, combined
   * fragments of a sequence diagram, nor the messages drawn at their rows. Diagram frames resize.
   */
  public boolean reshapable(UUID viewId) {
    if (sequence == null) return true;
    var node = nodesById.get(viewId);
    if (node != null) return node.kind() != ElementKind.LIFELINE && !sequence.laidOut(viewId);
    var edge = edgesById.get(viewId);
    return edge == null
        || edge.kind() != ElementKind.MESSAGE
        || sequence.row(edge.elementId()).isEmpty();
  }

  /**
   * A route whose ends lie on the drawn outline rather than the bounds: the ellipse of a use case,
   * the circle of an initial or final node, final state or round pseudostate, the diamond of a
   * decision or merge node or choice, the bar of a fork or join.
   */
  private static List<Pt> outlineEnds(NodeShape source, NodeShape target, List<Pt> path) {
    boolean sourceInset = isInset(source);
    boolean targetInset = isInset(target);
    // Partially overlapping or identical bounds use centers. Containment routes instead reach
    // both boundaries, so their inner endpoint still needs clipping to its glyph.
    boolean nested =
        !source.bounds().equals(target.bounds())
            && (source.bounds().contains(target.bounds())
                || target.bounds().contains(source.bounds()));
    if ((!sourceInset && !targetInset)
        || (path.size() == 2 && source.bounds().intersects(target.bounds()) && !nested))
      return path;
    var out = new ArrayList<>(path);
    if (sourceInset) out.set(0, onto(source, path.get(1), path.get(0)));
    if (targetInset)
      out.set(out.size() - 1, onto(target, path.get(path.size() - 2), path.get(path.size() - 1)));
    return List.copyOf(out);
  }

  private static boolean isInset(NodeShape node) {
    var shape = node.content().shape();
    return shape == NodeContent.Shape.USE_CASE || shape.isControl();
  }

  private static Pt onto(NodeShape node, Pt from, Pt end) {
    var b = node.bounds();
    return switch (node.content().shape()) {
      case USE_CASE -> Routing.ontoEllipse(b, from, end);
      case INITIAL, ACTIVITY_FINAL, FLOW_FINAL, JUNCTION, SHALLOW_HISTORY, DEEP_HISTORY ->
          Routing.ontoEllipse(Symbols.circle(b), from, end);
      case TERMINATE -> Routing.ontoCross(b, from, end);
      case DIAMOND -> Routing.ontoPolygon(Symbols.diamond(b), from, end);
      case BAR -> {
        var bar = Symbols.bar(b);
        var projected =
            Routing.ontoPolygon(
                List.of(
                    new Pt(bar.x(), bar.y()),
                    new Pt(bar.maxX(), bar.y()),
                    new Pt(bar.maxX(), bar.maxY()),
                    new Pt(bar.x(), bar.maxY())),
                from,
                end);
        // Fanning uses the full node bounds, so a parallel route can miss the thinner bar.
        // In that case aim at its center to attach to the outline, keeping stored bends intact.
        yield bar.grow(0.0000001).contains(projected) ? projected : bar.boundaryToward(from);
      }
      default -> end;
    };
  }

  /** The resizable diagram boundary, separate from its element views. */
  public Optional<NodeShape> frame() {
    return Optional.ofNullable(frame);
  }

  public boolean isFrame(UUID id) {
    return frame != null && frame.id().equals(id);
  }

  /** Frame bounds are also the PNG/SVG export bounds. */
  public Rect exportBounds() {
    return frame == null ? new Rect(0, 0, 200, 100) : frame.bounds();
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
    if (frame != null) {
      var b = frame.bounds();
      if (b.grow(tolerance).contains(p)
          && (p.y() <= b.y() + 20
              || p.x() <= b.x() + tolerance
              || p.x() >= b.maxX() - tolerance
              || p.y() >= b.maxY() - tolerance)) return Optional.of(frame.id());
    }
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

  /** The framed diagram extent; null only when the diagram is missing. */
  public Rect extent() {
    return frame == null ? contentExtent() : frame.bounds();
  }

  /** The area covered by all shapes, routes and labels; null when there is no content. */
  public Rect contentExtent() {
    Rect extent = null;
    for (var n : nodes) {
      var r = n.bounds();
      if (n.content().shape().labelledOutside())
        for (var t : layout(n).texts())
          r =
              r.union(
                  Glyph.extent(new Glyph.Text(t.text(), new Pt(t.x(), t.baseline()), t.anchor())));
      extent = extent == null ? r : extent.union(r);
    }
    for (var entry : glyphs.entrySet())
      for (var glyph : isFrame(entry.getKey()) ? List.<Glyph>of() : entry.getValue()) {
        var r = Glyph.extent(glyph);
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
        labels.add(new Routing.Label(e.notation().label(), Routing.labelPoint(path, e.notation())));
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
   * A preview with node views moved by an offset. As in {@code MoveViews}, ports attached to a
   * moved node move with it, and an edge's bend points move with it when the edge is listed or both
   * of its end nodes move.
   */
  public DiagramScene translated(Collection<UUID> viewIds, double dx, double dy) {
    var ids = withAttachedPorts(viewIds);
    var moved = new ArrayList<NodeShape>();
    for (var n : nodes)
      moved.add(ids.contains(n.id()) ? n.withBounds(n.bounds().translate(dx, dy)) : n);
    var bases = new ArrayList<EdgeBase>();
    for (var e : edgeBases) {
      boolean carry =
          ids.contains(e.id()) || (ids.contains(e.sourceId()) && ids.contains(e.targetId()));
      bases.add(carry ? withBends(e, e.bends().stream().map(p -> p.plus(dx, dy)).toList()) : e);
    }
    return new DiagramScene(diagram, moved, bases, portOwners, sequence);
  }

  /**
   * {@code viewIds} plus the ports attached to any listed node and every view nested in a listed
   * node, as {@code MoveViews} moves them.
   */
  public Set<UUID> withAttachedPorts(Collection<UUID> viewIds) {
    var ids = new TreeSet<>(viewIds);
    for (var id : viewIds) ids.addAll(attachedPorts(id));
    ids.addAll(descendants(List.copyOf(ids)));
    return ids;
  }

  /** The view node view {@code id} is nested in, if any. */
  public Optional<UUID> parent(UUID id) {
    return node(id).map(NodeShape::parentId);
  }

  /** The views nested directly in node view {@code id}, sorted by ID. */
  public List<UUID> nested(UUID id) {
    return Collections.unmodifiableList(nested.getOrDefault(id, List.of()));
  }

  /** Every view nested in any of {@code ids}, directly or through other nested views. */
  public Set<UUID> descendants(Collection<UUID> ids) {
    var out = new TreeSet<UUID>();
    var queue = new ArrayDeque<>(ids);
    while (!queue.isEmpty())
      for (var child : nested(queue.poll())) if (out.add(child)) queue.add(child);
    return out;
  }

  /**
   * Converts diagram bounds of a view nested in {@code parentId} (null: top level) to the bounds
   * stored in its record, relative to the parent's top-left corner.
   */
  public Rect stored(UUID parentId, Rect bounds) {
    var parent = parentId == null ? null : nodesById.get(parentId);
    return parent == null ? bounds : bounds.translate(-parent.bounds().x(), -parent.bounds().y());
  }

  /**
   * A preview with one node's bounds replaced (resizing). Ports attached to it keep their side and
   * relative position along it, as {@code SetBounds} keeps them.
   */
  public DiagramScene withNodeBounds(UUID nodeId, Rect bounds) {
    if (isFrame(nodeId))
      return new DiagramScene(
          DiagramFrame.withBounds(diagram, bounds), nodes, edgeBases, portOwners, sequence);
    var before = nodesById.get(nodeId);
    var ports = new HashSet<>(attachedPorts(nodeId));
    var changed = new ArrayList<NodeShape>();
    for (var n : nodes) {
      Rect r = n.bounds();
      if (n.id().equals(nodeId)) r = bounds;
      else if (ports.contains(n.id()) && before != null)
        r = Ports.reattach(before.bounds(), bounds, n.bounds());
      changed.add(r == n.bounds() ? n : n.withBounds(r));
    }
    return new DiagramScene(diagram, changed, edgeBases, portOwners, sequence);
  }

  /** A preview with one edge's bend points replaced (route editing). */
  public DiagramScene withBends(UUID edgeId, List<Pt> bends) {
    var bases = new ArrayList<EdgeBase>();
    for (var e : edgeBases) bases.add(e.id().equals(edgeId) ? withBends(e, bends) : e);
    return new DiagramScene(diagram, nodes, bases, portOwners, sequence);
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
