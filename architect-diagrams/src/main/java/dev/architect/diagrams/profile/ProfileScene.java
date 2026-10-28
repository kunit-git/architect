package dev.architect.diagrams.profile;

import dev.architect.diagrams.Colors;
import dev.architect.diagrams.Notation;
import dev.architect.diagrams.Pt;
import dev.architect.diagrams.Rect;
import dev.architect.diagrams.Routing;
import dev.architect.model.Style;
import dev.architect.profiles.DiagramType;
import dev.architect.profiles.Item;
import dev.architect.profiles.Labels;
import dev.architect.profiles.Notation.Shape;
import dev.architect.profiles.VectorSymbol;
import dev.architect.profiles.VectorSymbol.Segment;
import dev.architect.profiles.model.*;
import java.util.*;

/**
 * The computed view of one diagram of a format-2 model (PLAN_PROFILE.md §8.1): every node and edge
 * view resolved to its presentation's notation and drawn as {@link Mark}s, with hit testing,
 * extents and drag previews. Everything comes from the profile's notation descriptors (shapes,
 * styles, text templates, compartments, symbols, line styles, decorations, hubs) and the diagram
 * type's layout, so no stereotype needs code here. Nesting is drawn from the views' parents and
 * never consults semantic ownership; an edge may end on another edge. Immutable; nothing is
 * persisted.
 */
public final class ProfileScene {
  /** Inner spacing of node text. */
  public static final double PADDING = 6;

  /** Distance between text baselines. */
  public static final double LINE = Notation.LINE_HEIGHT;

  /** Default fill of a node whose presentation and view set none. */
  public static final String NODE_FILL = Colors.CLASSIFIER_FILL;

  private static final double BASELINE = 12;
  private static final double SYMBOL_HEIGHT = 16;
  private static final double SYMBOL_WIDTH = 24;

  /**
   * One drawn node view.
   *
   * @param bounds absolute bounds after layout
   * @param shape the outline shape, or null when the presentation is unknown
   * @param accessibility the screen-reader label rendered from the presentation's template
   */
  public record NodeShape(
      UUID id,
      UUID itemId,
      UUID parentId,
      String presentation,
      Rect bounds,
      Shape shape,
      String accessibility,
      List<Mark> marks) {
    public NodeShape {
      marks = List.copyOf(marks);
    }

    /** False when the presentation is not in the profile or the item is missing. */
    public boolean known() {
      return shape != null;
    }
  }

  /**
   * One drawn edge view: a line through {@code path}, or a hub at {@code hub} with one spoke per
   * end.
   */
  public record EdgeShape(
      UUID id,
      UUID itemId,
      String presentation,
      List<Pt> path,
      Pt hub,
      List<List<Pt>> spokes,
      String accessibility,
      List<Mark> marks) {
    public EdgeShape {
      path = List.copyOf(path);
      spokes = spokes.stream().map(List::copyOf).toList();
      marks = List.copyOf(marks);
    }

    /** Where a line attaches to this edge: its hub, or the middle of its line. */
    public Pt anchor() {
      return hub != null ? hub : Routing.midpoint(path);
    }

    public Rect hubBounds() {
      return hub == null
          ? null
          : new Rect(
              hub.x() - Outlines.HUB / 2, hub.y() - Outlines.HUB / 2, Outlines.HUB, Outlines.HUB);
    }
  }

  /** A view the scene could not draw as stored, for example an edge whose end has no view. */
  public record Problem(String code, UUID view, String message) {}

  private final Snapshot snapshot;
  private final Diagram diagram;
  private final DiagramType type;
  private final SceneLayout layout;
  private final SceneLayout.Input input;
  private final Map<UUID, Rect> laidOut;
  private final Map<UUID, Pt> bendShifts;
  private final LinkedHashMap<UUID, NodeShape> nodes = new LinkedHashMap<>();
  private final LinkedHashMap<UUID, EdgeShape> edges = new LinkedHashMap<>();
  private final Map<UUID, List<UUID>> nested = new HashMap<>();
  private final List<Problem> problems = new ArrayList<>();

  private ProfileScene(
      Snapshot snapshot,
      Diagram diagram,
      DiagramType type,
      SceneLayout layout,
      SceneLayout.Input input,
      Map<UUID, Rect> laidOut,
      Map<UUID, Pt> bendShifts,
      List<Problem> earlier) {
    this.snapshot = snapshot;
    this.bendShifts = Map.copyOf(bendShifts);
    this.diagram = diagram;
    this.type = type;
    this.layout = layout;
    this.input = input;
    this.laidOut = Map.copyOf(laidOut);
    problems.addAll(earlier);
    for (var n : input.nodes()) {
      nodes.put(n.id(), node(n, laidOut.get(n.id())));
      if (n.parentId() != null && input.stored().containsKey(n.parentId()))
        nested.computeIfAbsent(n.parentId(), k -> new ArrayList<>()).add(n.id());
    }
    resolveEdges();
  }

  /** The scene of {@code diagramId} with only the free layout installed. */
  public static ProfileScene of(Snapshot snapshot, UUID diagramId) {
    return of(snapshot, diagramId, Layouts.standard());
  }

  /**
   * The scene of {@code diagramId}. A diagram type whose layout is not installed is drawn with the
   * free layout and reports {@code LAYOUT_UNAVAILABLE}; a missing diagram gives an empty scene.
   */
  public static ProfileScene of(Snapshot snapshot, UUID diagramId, Layouts layouts) {
    var diagram = snapshot.diagrams().get(diagramId);
    var problems = new ArrayList<Problem>();
    var type =
        diagram == null ? null : snapshot.environment().diagramType(diagram.type()).orElse(null);
    if (diagram != null && type == null)
      problems.add(
          new Problem(
              "UNKNOWN_DIAGRAM_TYPE",
              diagramId,
              diagram.type() + " is not in the model's profile"));
    var layoutId = type == null ? DiagramType.FREE_LAYOUT : type.layout();
    var layout = layouts.find(layoutId).orElse(null);
    if (layout == null) {
      problems.add(
          new Problem(
              "LAYOUT_UNAVAILABLE",
              diagramId,
              "The layout "
                  + layoutId
                  + " is not installed; views are drawn where they are stored"));
      layout = SceneLayout.FREE;
    }
    var views =
        snapshot.nodes().values().stream()
            .filter(n -> n.diagramId().equals(diagramId))
            .sorted(Comparator.comparing(NodeView::id))
            .toList();
    var byId = new HashMap<UUID, NodeView>();
    for (var v : views) byId.put(v.id(), v);
    var ordered = new ArrayList<NodeView>();
    var stored = new LinkedHashMap<UUID, Rect>();
    var children = new HashMap<UUID, List<NodeView>>();
    var roots = new ArrayList<NodeView>();
    for (var v : views) {
      if (v.parentId() != null && byId.containsKey(v.parentId()) && !cyclic(v, byId))
        children.computeIfAbsent(v.parentId(), k -> new ArrayList<>()).add(v);
      else {
        if (v.parentId() != null)
          problems.add(
              new Problem(
                  "VIEW_PARENT_MISSING", v.id(), "The parent view is missing; drawn at top level"));
        roots.add(v);
      }
    }
    var queue = new ArrayDeque<Map.Entry<NodeView, Pt>>();
    for (var r : roots) queue.add(Map.entry(r, new Pt(0, 0)));
    while (!queue.isEmpty()) {
      var next = queue.poll();
      var v = next.getKey();
      var b = Rect.of(v.bounds()).translate(next.getValue().x(), next.getValue().y());
      ordered.add(v);
      stored.put(v.id(), b);
      for (var c : children.getOrDefault(v.id(), List.of()))
        queue.add(Map.entry(c, new Pt(b.x(), b.y())));
    }
    var in = new SceneLayout.Input(snapshot, diagram, ordered, stored);
    var arranged = new LinkedHashMap<>(stored);
    arranged.putAll(layout.arrange(in));
    return new ProfileScene(snapshot, diagram, type, layout, in, arranged, Map.of(), problems);
  }

  private static boolean cyclic(NodeView v, Map<UUID, NodeView> byId) {
    var seen = new HashSet<UUID>();
    for (var at = v; at != null && at.parentId() != null; at = byId.get(at.parentId()))
      if (!seen.add(at.id())) return true;
    return false;
  }

  // ------------------------------------------------------------------ nodes

  private NodeShape node(NodeView view, Rect r) {
    var env = snapshot.environment();
    var item = snapshot.item(view.itemId()).orElse(null);
    var notation =
        env.notation(view.presentation()).orElse(null)
                instanceof dev.architect.profiles.Notation.Node n
            ? n
            : null;
    var marks = new ArrayList<Mark>();
    if (notation == null || item == null) {
      var reason = item == null ? "missing item" : "unknown presentation " + view.presentation();
      problems.add(new Problem("VIEW_NOT_DRAWABLE", view.id(), reason));
      marks.add(
          new Mark.Outline(
              Outlines.shape(Shape.RECTANGLE, r),
              Colors.MISSING_FILL,
              Colors.LINE,
              dev.architect.profiles.Notation.LineStyle.DASHED,
              1));
      marks.add(
          new Mark.Label(
              "⟨" + reason + "⟩",
              new Pt(r.center().x(), r.y() + PADDING + BASELINE),
              Mark.Anchor.MIDDLE,
              dev.architect.profiles.Notation.TextStyle.ITALIC,
              Colors.TEXT));
      return new NodeShape(
          view.id(), view.itemId(), view.parentId(), view.presentation(), r, null, reason, marks);
    }
    var style = notation.style();
    var fill = first(view.style().fillColor(), style == null ? null : style.fill(), NODE_FILL);
    var stroke =
        first(view.style().lineColor(), style == null ? null : style.stroke(), Colors.LINE);
    var text = Colors.text(view.style());
    var border = style == null || style.border() == null ? null : style.border();
    marks.add(new Mark.Outline(Outlines.shape(notation.shape(), r), fill, stroke, border, 1));
    for (var detail : Outlines.details(notation.shape(), r))
      marks.add(new Mark.Outline(detail, null, stroke, border, 1));
    var rendered = Labels.render(env, snapshot, notation, item);
    if (notation.symbol() != null) symbol(notation, r, stroke, marks);
    boolean centred =
        notation.compartments().isEmpty()
            && switch (notation.shape()) {
              case ELLIPSE, DIAMOND, HEXAGON -> true;
              default -> false;
            };
    double y = r.y() + Outlines.top(notation.shape(), r) + PADDING;
    if (centred) y = r.y() + (r.height() - rendered.lines().size() * LINE) / 2 - 2;
    double cx = r.center().x();
    for (int i = 0; i < rendered.lines().size(); i++) {
      var line = rendered.lines().get(i);
      if (!line.isEmpty())
        marks.add(
            new Mark.Label(
                line,
                new Pt(cx, y + BASELINE),
                Mark.Anchor.MIDDLE,
                notation.text().get(i).style(),
                text));
      y += LINE;
    }
    for (var section : rendered.sections()) {
      y += 2;
      marks.add(new Mark.Polyline(List.of(new Pt(r.x(), y), new Pt(r.maxX(), y)), stroke, null));
      y += 2;
      if (section.label() != null && !section.label().isEmpty()) {
        marks.add(
            new Mark.Label(
                section.label(),
                new Pt(r.center().x(), y + BASELINE),
                Mark.Anchor.MIDDLE,
                dev.architect.profiles.Notation.TextStyle.ITALIC,
                text));
        y += LINE;
      }
      for (var member : section.lines()) {
        marks.add(
            new Mark.Label(
                member,
                new Pt(r.x() + PADDING, y + BASELINE),
                Mark.Anchor.START,
                dev.architect.profiles.Notation.TextStyle.NORMAL,
                text));
        y += LINE;
      }
    }
    return new NodeShape(
        view.id(),
        view.itemId(),
        view.parentId(),
        view.presentation(),
        r,
        notation.shape(),
        rendered.accessibility(),
        marks);
  }

  /** Draws the symbol at the top-right corner. */
  private void symbol(
      dev.architect.profiles.Notation.Node notation, Rect r, String stroke, List<Mark> marks) {
    var bytes = snapshot.environment().asset(notation, notation.symbol()).orElse(null);
    if (bytes == null) return;
    double top = r.y() + Outlines.top(notation.shape(), r) + PADDING;
    if (notation.symbol().toLowerCase(Locale.ROOT).endsWith(".png")) {
      var box = new Rect(r.maxX() - PADDING - SYMBOL_HEIGHT, top, SYMBOL_HEIGHT, SYMBOL_HEIGHT);
      marks.add(new Mark.Image(box, bytes));
      return;
    }
    var parsed = VectorSymbol.parse(bytes);
    if (!parsed.ok()) return;
    var s = parsed.symbol();
    double width = Math.min(SYMBOL_WIDTH, SYMBOL_HEIGHT * s.width() / s.height());
    double x = r.maxX() - PADDING - width;
    var placed = s.fit(x, top, width, SYMBOL_HEIGHT);
    for (var f : placed.figures())
      marks.add(
          new Mark.Outline(
              f.path(),
              current(f.fill(), stroke),
              current(f.stroke(), stroke),
              null,
              f.strokeWidth()));
  }

  private static String current(String color, String stroke) {
    return VectorSymbol.CURRENT_COLOR.equals(color) ? stroke : color;
  }

  private static String first(String... values) {
    for (var v : values) if (v != null) return v;
    return null;
  }

  // ------------------------------------------------------------------ edges

  private void resolveEdges() {
    if (diagram == null) return;
    var pending =
        snapshot.edges().values().stream()
            .filter(e -> e.diagramId().equals(diagram.id()))
            .sorted(Comparator.comparing(EdgeView::id))
            .toList();
    var remaining = new ArrayList<>(pending);
    boolean progress = true;
    while (!remaining.isEmpty() && progress) {
      progress = false;
      for (var it = remaining.iterator(); it.hasNext(); ) {
        var e = it.next();
        if (e.endViews().stream().allMatch(v -> nodes.containsKey(v) || edges.containsKey(v))) {
          edges.put(e.id(), edge(e));
          it.remove();
          progress = true;
        }
      }
    }
    for (var e : remaining)
      problems.add(
          new Problem(
              "EDGE_UNRESOLVED",
              e.id(),
              "An end is not drawn on this diagram, or the edges end on each other in a cycle"));
  }

  private EdgeShape edge(EdgeView view) {
    var env = snapshot.environment();
    var item = snapshot.item(view.itemId()).orElse(null);
    var notation =
        env.notation(view.presentation()).orElse(null)
                instanceof dev.architect.profiles.Notation.Edge n
            ? n
            : null;
    if (notation == null || item == null)
      problems.add(
          new Problem(
              "VIEW_NOT_DRAWABLE",
              view.id(),
              item == null ? "missing item" : "unknown presentation " + view.presentation()));
    var stroke =
        first(view.style().lineColor(), notation == null ? null : notation.stroke(), Colors.LINE);
    var line =
        notation == null ? dev.architect.profiles.Notation.LineStyle.DASHED : notation.line();
    var text = Colors.text(view.style());
    var rendered =
        notation == null || item == null ? null : Labels.render(env, snapshot, notation, item);
    var label = rendered == null || rendered.lines().isEmpty() ? "" : rendered.lines().getFirst();
    var accessibility = rendered == null ? "Unknown connection" : rendered.accessibility();
    var marks = new ArrayList<Mark>();
    if (view.hub() != null) {
      var hub = Pt.of(view.hub());
      var hubRect =
          new Rect(
              hub.x() - Outlines.HUB / 2, hub.y() - Outlines.HUB / 2, Outlines.HUB, Outlines.HUB);
      var hubShape = notation == null || notation.hub() == null ? Shape.ELLIPSE : notation.hub();
      var spokes = new ArrayList<List<Pt>>();
      for (var end : view.ends()) {
        var far = endPoint(end.viewId(), hub);
        var near = Outlines.onto(hubShape, hubRect, far, hubRect.boundaryToward(far));
        spokes.add(List.of(far, near));
        marks.add(new Mark.Polyline(List.of(far, near), stroke, line));
      }
      marks.add(new Mark.Outline(Outlines.shape(hubShape, hubRect), stroke, stroke, null, 1));
      if (!label.isEmpty())
        marks.add(
            new Mark.Label(
                label,
                new Pt(hub.x(), hubRect.maxY() + BASELINE + 2),
                Mark.Anchor.MIDDLE,
                dev.architect.profiles.Notation.TextStyle.NORMAL,
                text));
      return new EdgeShape(
          view.id(),
          view.itemId(),
          view.presentation(),
          List.of(),
          hub,
          spokes,
          accessibility,
          marks);
    }
    var ends = view.ends();
    var source = ends.get(0);
    var target = ends.get(1);
    boolean reversed =
        notation != null
            && notation.sourceRole() != null
            && !notation.sourceRole().equals(source.role())
            && notation.sourceRole().equals(target.role());
    var shift = bendShifts.getOrDefault(view.id(), new Pt(0, 0));
    var bends = view.points().stream().map(p -> Pt.of(p).plus(shift.x(), shift.y())).toList();
    var path = new ArrayList<>(route(source.viewId(), target.viewId(), bends));
    var sourceEnd =
        notation == null ? null : reversed ? notation.targetEnd() : notation.sourceEnd();
    var targetEnd =
        notation == null ? null : reversed ? notation.sourceEnd() : notation.targetEnd();
    var decorations = new ArrayList<Mark>();
    if (sourceEnd != null) decorate(sourceEnd, path, true, stroke, decorations);
    if (targetEnd != null) decorate(targetEnd, path, false, stroke, decorations);
    marks.add(new Mark.Polyline(path, stroke, line));
    marks.addAll(decorations);
    if (!label.isEmpty())
      marks.add(
          new Mark.Label(
              label,
              Routing.midpoint(path).plus(0, -6),
              Mark.Anchor.MIDDLE,
              dev.architect.profiles.Notation.TextStyle.NORMAL,
              text));
    return new EdgeShape(
        view.id(), view.itemId(), view.presentation(), path, null, List.of(), accessibility, marks);
  }

  /** Adds an end decoration and pulls the line back to where the decoration starts. */
  private static void decorate(
      dev.architect.profiles.Notation.Decoration kind,
      List<Pt> path,
      boolean atStart,
      String stroke,
      List<Mark> out) {
    int tipIndex = atStart ? 0 : path.size() - 1;
    var tip = path.get(tipIndex);
    var from = path.get(atStart ? 1 : path.size() - 2);
    var d = Outlines.decoration(kind, tip, from);
    if (d.isEmpty()) return;
    out.add(
        d.get().closed()
            ? new Mark.Outline(
                d.get().path(), d.get().filled() ? stroke : Colors.CANVAS, stroke, null, 1)
            : new Mark.Outline(d.get().path(), null, stroke, null, 1));
    double inset = Outlines.inset(kind);
    double length = tip.distance(from);
    if (inset > 0 && length > inset) {
      double t = inset / length;
      path.set(
          tipIndex, new Pt(tip.x() + (from.x() - tip.x()) * t, tip.y() + (from.y() - tip.y()) * t));
    }
  }

  private List<Pt> route(UUID sourceView, UUID targetView, List<Pt> bends) {
    var sourceNode = nodes.get(sourceView);
    var targetNode = nodes.get(targetView);
    var sourceRect =
        sourceNode != null ? sourceNode.bounds() : point(edges.get(sourceView).anchor());
    var targetRect =
        targetNode != null ? targetNode.bounds() : point(edges.get(targetView).anchor());
    boolean self = sourceView.equals(targetView);
    var path = new ArrayList<>(Routing.route(sourceRect, targetRect, bends, self, 0, 0));
    if (sourceNode != null && path.size() >= 2)
      path.set(0, Outlines.onto(sourceNode.shape(), sourceRect, path.get(1), path.get(0)));
    if (targetNode != null && path.size() >= 2) {
      int last = path.size() - 1;
      path.set(
          last, Outlines.onto(targetNode.shape(), targetRect, path.get(last - 1), path.get(last)));
    }
    return path;
  }

  /** Where a spoke from {@code toward} meets the view {@code viewId}. */
  private Pt endPoint(UUID viewId, Pt toward) {
    var node = nodes.get(viewId);
    if (node == null) return edges.get(viewId).anchor();
    var b = node.bounds();
    return Outlines.onto(node.shape(), b, toward, b.boundaryToward(toward));
  }

  private static Rect point(Pt p) {
    return new Rect(p.x(), p.y(), 0, 0);
  }

  // ------------------------------------------------------------------ queries

  /** The diagram, or null if it does not exist. */
  public Diagram diagram() {
    return diagram;
  }

  /** The diagram type, or null when the diagram or its type is missing. */
  public DiagramType type() {
    return type;
  }

  public Snapshot snapshot() {
    return snapshot;
  }

  /** Node shapes in paint order: every parent before what is nested in it. */
  public List<NodeShape> nodes() {
    return List.copyOf(nodes.values());
  }

  /** Edge shapes in paint order: an edge before the edges ending on it. */
  public List<EdgeShape> edges() {
    return List.copyOf(edges.values());
  }

  public Optional<NodeShape> node(UUID id) {
    return Optional.ofNullable(nodes.get(id));
  }

  public Optional<EdgeShape> edge(UUID id) {
    return Optional.ofNullable(edges.get(id));
  }

  public boolean contains(UUID viewId) {
    return nodes.containsKey(viewId) || edges.containsKey(viewId);
  }

  public List<Problem> problems() {
    return List.copyOf(problems);
  }

  /** The node and edge views showing {@code itemId}, nodes first. */
  public List<UUID> viewsOf(UUID itemId) {
    var out = new ArrayList<UUID>();
    for (var n : nodes.values()) if (n.itemId().equals(itemId)) out.add(n.id());
    for (var e : edges.values()) if (e.itemId().equals(itemId)) out.add(e.id());
    return out;
  }

  /** The item a view shows. */
  public Optional<UUID> itemOf(UUID viewId) {
    var n = nodes.get(viewId);
    if (n != null) return Optional.of(n.itemId());
    var e = edges.get(viewId);
    return e == null ? Optional.empty() : Optional.of(e.itemId());
  }

  /** The view at {@code p}: an edge within {@code tolerance}, else the innermost node. */
  public Optional<UUID> hit(Pt p, double tolerance) {
    var edgeList = new ArrayList<>(edges.values());
    for (int i = edgeList.size() - 1; i >= 0; i--) {
      var e = edgeList.get(i);
      if (e.hub() != null) {
        if (e.hubBounds().grow(tolerance).contains(p)) return Optional.of(e.id());
        for (var spoke : e.spokes())
          if (Routing.distance(spoke, p) <= tolerance) return Optional.of(e.id());
      } else if (Routing.distance(e.path(), p) <= tolerance) return Optional.of(e.id());
    }
    var at = nodesAt(p);
    return at.isEmpty() ? Optional.empty() : Optional.of(at.getFirst());
  }

  /** Node views whose bounds contain {@code p}, innermost (last painted) first. */
  public List<UUID> nodesAt(Pt p) {
    var list = new ArrayList<>(nodes.values());
    var out = new ArrayList<UUID>();
    for (int i = list.size() - 1; i >= 0; i--)
      if (list.get(i).bounds().contains(p)) out.add(list.get(i).id());
    return out;
  }

  /** Views lying completely inside {@code area}. */
  public List<UUID> within(Rect area) {
    var out = new ArrayList<UUID>();
    for (var n : nodes.values()) if (area.contains(n.bounds())) out.add(n.id());
    for (var e : edges.values()) {
      var points = e.hub() != null ? List.of(e.hub()) : e.path();
      if (points.stream().allMatch(area::contains)) out.add(e.id());
    }
    return out;
  }

  /** The parent view a node is nested in, if any. */
  public Optional<UUID> parent(UUID viewId) {
    var n = nodes.get(viewId);
    return n == null || n.parentId() == null || !nodes.containsKey(n.parentId())
        ? Optional.empty()
        : Optional.of(n.parentId());
  }

  /** The node views nested directly in {@code viewId}. */
  public List<UUID> nested(UUID viewId) {
    return List.copyOf(nested.getOrDefault(viewId, List.of()));
  }

  /** {@code ids} and every view nested in them, at any depth. */
  public Set<UUID> descendants(Collection<UUID> ids) {
    var out = new LinkedHashSet<UUID>();
    var queue = new ArrayDeque<>(ids);
    while (!queue.isEmpty()) {
      var id = queue.poll();
      if (out.add(id)) queue.addAll(nested.getOrDefault(id, List.of()));
    }
    return out;
  }

  /** Whether people may move and resize the view directly under the diagram's layout. */
  public boolean movable(UUID viewId) {
    return nodes.containsKey(viewId) && layout.movable(input, viewId);
  }

  /**
   * The bounds to store for a view drawn at absolute {@code bounds} inside {@code parentId}: they
   * are relative to the parent's top-left corner, or absolute when there is no parent.
   */
  public Rect stored(UUID parentId, Rect bounds) {
    var parent = parentId == null ? null : nodes.get(parentId);
    return parent == null ? bounds : bounds.translate(-parent.bounds().x(), -parent.bounds().y());
  }

  /** The area every view and label covers. */
  public Rect extent() {
    Rect r = null;
    for (var n : nodes.values()) r = union(r, n.bounds());
    for (var e : edges.values()) for (var m : e.marks()) r = union(r, extent(m));
    return r == null ? new Rect(0, 0, 0, 0) : r;
  }

  /** The exported area: the extent with a margin, at least 100 by 100. */
  public Rect exportBounds() {
    var e = extent().grow(20);
    return new Rect(e.x(), e.y(), Math.max(100, e.width()), Math.max(100, e.height()));
  }

  private static Rect union(Rect a, Rect b) {
    return a == null ? b : b == null ? a : a.union(b);
  }

  static Rect extent(Mark mark) {
    return switch (mark) {
      case Mark.Polyline p -> bounds(p.points());
      case Mark.Outline o -> {
        var points = new ArrayList<Pt>();
        for (var s : o.path())
          switch (s) {
            case Segment.MoveTo m -> points.add(new Pt(m.x(), m.y()));
            case Segment.LineTo l -> points.add(new Pt(l.x(), l.y()));
            case Segment.CubicTo c -> {
              points.add(new Pt(c.x1(), c.y1()));
              points.add(new Pt(c.x2(), c.y2()));
              points.add(new Pt(c.x(), c.y()));
            }
            case Segment.QuadTo q -> {
              points.add(new Pt(q.x1(), q.y1()));
              points.add(new Pt(q.x(), q.y()));
            }
            case Segment.Close c -> {}
          }
        yield points.isEmpty() ? null : bounds(points);
      }
      case Mark.Label l -> {
        double width = Notation.textWidth(l.text());
        double x =
            switch (l.anchor()) {
              case START -> l.baseline().x();
              case MIDDLE -> l.baseline().x() - width / 2;
              case END -> l.baseline().x() - width;
            };
        yield new Rect(x, l.baseline().y() - BASELINE, width, LINE);
      }
      case Mark.Image i -> i.bounds();
    };
  }

  private static Rect bounds(List<Pt> points) {
    Rect r = null;
    for (var p : points) r = union(r, new Rect(p.x(), p.y(), 0, 0));
    return r;
  }

  /**
   * A preview with {@code views} and what is nested in them moved by ({@code dx}, {@code dy}),
   * their edges re-routed and the bend points of lines between moved views moved with them; for
   * dragging. The layout is not run again.
   */
  public ProfileScene moved(Collection<UUID> views, double dx, double dy) {
    var next = new LinkedHashMap<>(laidOut);
    var moving = descendants(views);
    for (var id : moving) {
      var r = next.get(id);
      if (r != null) next.put(id, r.translate(dx, dy));
    }
    var shifts = new HashMap<UUID, Pt>();
    for (var e : linesBetween(moving)) shifts.put(e, new Pt(dx, dy));
    return new ProfileScene(snapshot, diagram, type, layout, input, next, shifts, List.of());
  }

  /** The lines (not hubs) whose two ends are both among {@code views}, whose bends move along. */
  public List<UUID> linesBetween(Collection<UUID> views) {
    var set = new HashSet<>(views);
    var out = new ArrayList<UUID>();
    for (var e : snapshot.edges().values())
      if (diagram != null
          && e.diagramId().equals(diagram.id())
          && e.hub() == null
          && !e.points().isEmpty()
          && set.containsAll(e.endViews())) out.add(e.id());
    out.sort(null);
    return out;
  }

  /** A preview with one node view drawn at absolute {@code bounds}; for resizing. */
  public ProfileScene resized(UUID view, Rect bounds) {
    var next = new LinkedHashMap<>(laidOut);
    if (next.containsKey(view)) next.put(view, bounds);
    return new ProfileScene(snapshot, diagram, type, layout, input, next, Map.of(), List.of());
  }

  /** The style of a view as stored, for property forms. */
  public Optional<Style> style(UUID viewId) {
    var n = snapshot.nodes().get(viewId);
    if (n != null) return Optional.of(n.style());
    var e = snapshot.edges().get(viewId);
    return e == null ? Optional.empty() : Optional.of(e.style());
  }

  /** The item shown by an edge or node view, if it still exists. */
  public Optional<Item> item(UUID viewId) {
    return itemOf(viewId).flatMap(snapshot::item);
  }
}
