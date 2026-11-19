package dev.architect.diagrams.profile;

import dev.architect.diagrams.Colors;
import dev.architect.diagrams.OrthogonalRouter;
import dev.architect.diagrams.Pt;
import dev.architect.diagrams.Rect;
import dev.architect.diagrams.Routing;
import dev.architect.diagrams.TextMetrics;
import dev.architect.model.Style;
import dev.architect.model.generic.Diagram;
import dev.architect.model.generic.EdgeView;
import dev.architect.model.generic.Item;
import dev.architect.model.generic.NodeView;
import dev.architect.model.generic.Value;
import dev.architect.profiles.Appearance;
import dev.architect.profiles.DiagramType;
import dev.architect.profiles.IconImage;
import dev.architect.profiles.Labels;
import dev.architect.profiles.Notation.Shape;
import dev.architect.profiles.VectorSymbol;
import dev.architect.profiles.VectorSymbol.Segment;
import dev.architect.profiles.model.*;
import java.util.*;

/**
 * The computed view of one diagram of a format-2 model (docs/profile-definition.md): every node and
 * edge view resolved to its presentation's notation and drawn as {@link Mark}s, with hit testing,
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
  public static final double LINE = TextMetrics.LINE_HEIGHT;

  /** Default fill of a node whose view, presentation and profile set none. */
  public static final String NODE_FILL = Colors.CLASSIFIER_FILL;

  private static final double BASELINE = 12;

  /** Space before each wrapped text that follows other text. */
  private static final double WRAP_GAP = 4;

  private static final double SYMBOL_HEIGHT = 16;
  private static final double SYMBOL_WIDTH = 24;

  /** Space between a ball and the socket wrapping it. */
  private static final double SOCKET_GAP = 4;

  /**
   * One drawn node view.
   *
   * @param bounds absolute bounds after layout
   * @param shape the outline shape, or null when the presentation is unknown
   * @param accessibility the screen-reader label rendered from the presentation's template
   * @param overflow how far the node's wrapped text reaches below its bounds, which an editor may
   *     scroll its labels by; zero when it fits
   */
  public record NodeShape(
      UUID id,
      UUID itemId,
      UUID parentId,
      String presentation,
      Rect bounds,
      Shape shape,
      String accessibility,
      List<Mark> marks,
      List<Mark> outside,
      double overflow) {
    public NodeShape {
      marks = List.copyOf(marks);
      outside = List.copyOf(outside);
    }

    public NodeShape(
        UUID id,
        UUID itemId,
        UUID parentId,
        String presentation,
        Rect bounds,
        Shape shape,
        String accessibility,
        List<Mark> marks,
        List<Mark> outside) {
      this(id, itemId, parentId, presentation, bounds, shape, accessibility, marks, outside, 0);
    }

    public NodeShape(
        UUID id,
        UUID itemId,
        UUID parentId,
        String presentation,
        Rect bounds,
        Shape shape,
        String accessibility,
        List<Mark> marks) {
      this(id, itemId, parentId, presentation, bounds, shape, accessibility, marks, List.of());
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
      List<Mark> marks,
      double hubSize,
      List<Pt> bends,
      boolean bendable) {
    /**
     * {@code bends} are the line's bend points as drawn, each on {@code path}; {@code bendable} is
     * true if the user may add, move and remove them (a line not routed by the diagram's layout).
     */
    public EdgeShape {
      path = List.copyOf(path);
      spokes = spokes.stream().map(List::copyOf).toList();
      marks = List.copyOf(marks);
      bends = List.copyOf(bends);
    }

    public EdgeShape(
        UUID id,
        UUID itemId,
        String presentation,
        List<Pt> path,
        Pt hub,
        List<List<Pt>> spokes,
        String accessibility,
        List<Mark> marks,
        double hubSize) {
      this(
          id,
          itemId,
          presentation,
          path,
          hub,
          spokes,
          accessibility,
          marks,
          hubSize,
          List.of(),
          false);
    }

    public EdgeShape(
        UUID id,
        UUID itemId,
        String presentation,
        List<Pt> path,
        Pt hub,
        List<List<Pt>> spokes,
        String accessibility,
        List<Mark> marks) {
      this(id, itemId, presentation, path, hub, spokes, accessibility, marks, Outlines.HUB);
    }

    /** Where a line attaches to this edge: its hub, or the middle of its line. */
    public Pt anchor() {
      return hub != null ? hub : Routing.midpoint(path);
    }

    public Rect hubBounds() {
      return hub == null
          ? null
          : new Rect(hub.x() - hubSize / 2, hub.y() - hubSize / 2, hubSize, hubSize);
    }
  }

  /** A view the scene could not draw as stored, for example an edge whose end has no view. */
  public record Problem(String code, UUID view, String message) {}

  /**
   * The diagram frame of a diagram type that declares one: a rectangle around everything drawn with
   * the heading in a name tab at its top-left corner. It is not a view, so it is neither selected
   * nor moved; it follows the content.
   */
  public record Frame(Rect bounds, String heading, List<Mark> marks) {
    public Frame {
      marks = List.copyOf(marks);
    }
  }

  /** Space between a diagram frame and the content it encloses. */
  public static final double FRAME_MARGIN = 20;

  /** Marks a node showing an item of another model of the project (docs/projects.md). */
  public static final String FOREIGN_MARK = "↗";

  private final Snapshot snapshot;
  private final Diagram diagram;
  private final DiagramType type;
  private final SceneLayout layout;
  private final SceneLayout.Input input;
  private final Map<UUID, Rect> laidOut;
  private final Map<UUID, Pt> bendShifts;
  private final Map<UUID, List<Pt>> bendOverrides;

  /** The label being dragged drawn at its dragged offset, or null; for previews. */
  private final LabelMove labelMove;

  private final Map<UUID, List<Pt>> routes;
  private final Map<UUID, List<Mark>> decorations;
  private final List<SceneLayout.ContextRegion> contextRegions;
  private final LinkedHashMap<UUID, NodeShape> nodes = new LinkedHashMap<>();
  private final LinkedHashMap<UUID, EdgeShape> edges = new LinkedHashMap<>();
  private final Map<UUID, List<UUID>> nested = new HashMap<>();
  private final List<Problem> problems = new ArrayList<>();
  private final List<ViewLabel> edgeLabels = new ArrayList<>();
  private final List<ViewLabel> nodeLabels = new ArrayList<>();
  private final Frame frame;

  /** Routes right-angle lines around shapes and earlier lines; null for straight lines. */
  private final OrthogonalRouter router;

  private ProfileScene(
      Snapshot snapshot,
      Diagram diagram,
      DiagramType type,
      SceneLayout layout,
      SceneLayout.Input input,
      Map<UUID, Rect> laidOut,
      Map<UUID, Pt> bendShifts,
      Map<UUID, List<Pt>> bendOverrides,
      LabelMove labelMove,
      List<Problem> earlier) {
    this.snapshot = snapshot;
    this.bendShifts = Map.copyOf(bendShifts);
    this.bendOverrides = Map.copyOf(bendOverrides);
    this.labelMove = labelMove;
    this.diagram = diagram;
    this.type = type;
    this.layout = layout;
    this.input = input;
    this.laidOut = Map.copyOf(laidOut);
    this.routes = Map.copyOf(layout.routes(input, this.laidOut));
    this.decorations = Map.copyOf(layout.decorations(input, this.laidOut));
    this.contextRegions = List.copyOf(layout.contextRegions(input, this.laidOut));
    problems.addAll(earlier);
    for (var n : input.nodes()) {
      nodes.put(n.id(), node(n, laidOut.get(n.id())));
      if (n.parentId() != null && input.stored().containsKey(n.parentId()))
        nested.computeIfAbsent(n.parentId(), k -> new ArrayList<>()).add(n.id());
    }
    router = diagram != null && diagram.orthogonal() ? new OrthogonalRouter() : null;
    resolveEdges();
    links();
    var drawnFrame = frame();
    if (diagram != null && diagram.monochrome()) {
      nodes.replaceAll((id, n) -> monochrome(n));
      edges.replaceAll((id, e) -> monochrome(e));
      edgeLabels.replaceAll(
          l -> new ViewLabel(l.view(), l.key(), Monochrome.label(l.mark()), l.offset()));
      nodeLabels.replaceAll(
          l -> new ViewLabel(l.view(), l.key(), Monochrome.label(l.mark()), l.offset()));
      if (drawnFrame != null)
        drawnFrame =
            new Frame(drawnFrame.bounds(), drawnFrame.heading(), Monochrome.of(drawnFrame.marks()));
    }
    frame = drawnFrame;
  }

  private static NodeShape monochrome(NodeShape n) {
    return new NodeShape(
        n.id(),
        n.itemId(),
        n.parentId(),
        n.presentation(),
        n.bounds(),
        n.shape(),
        n.accessibility(),
        Monochrome.of(n.marks()),
        Monochrome.of(n.outside()),
        n.overflow());
  }

  private static EdgeShape monochrome(EdgeShape e) {
    return new EdgeShape(
        e.id(),
        e.itemId(),
        e.presentation(),
        e.path(),
        e.hub(),
        e.spokes(),
        e.accessibility(),
        Monochrome.of(e.marks()),
        e.hubSize(),
        e.bends(),
        e.bendable());
  }

  /**
   * Adds the lines of each node's {@link dev.architect.profiles.Notation.Link}s to its unclipped
   * marks: a line to the nearest other view of each referenced item, or to the nearest line or hub
   * of the item itself, labelled at its middle. Runs after the edges are resolved.
   */
  private void links() {
    var env = snapshot.environment();
    for (var node : List.copyOf(nodes.values())) {
      if (!node.known()) continue;
      var item = snapshot.item(node.itemId()).orElse(null);
      if (item == null
          || !(env.notation(node.presentation()).orElse(null)
              instanceof dev.architect.profiles.Notation.Node notation)
          || notation.links().isEmpty()) continue;
      var view = snapshot.nodes().get(node.id());
      var color = Colors.text(view.style());
      var stroke = first(view.style().lineColor(), Colors.LINE);
      var marks = new ArrayList<>(node.outside());
      for (var link : Labels.links(env, snapshot, notation, item)) {
        var centre = node.bounds().center();
        UUID target =
            link.toLine()
                ? edges.values().stream()
                    .filter(e -> e.itemId().equals(link.target()))
                    .min(Comparator.comparingDouble((EdgeShape e) -> e.anchor().distance(centre)))
                    .map(EdgeShape::id)
                    .orElse(null)
                : nodes.values().stream()
                    .filter(n -> n.itemId().equals(link.target()) && !n.id().equals(node.id()))
                    .min(
                        Comparator.comparingDouble(
                            (NodeShape n) -> n.bounds().center().distance(centre)))
                    .map(NodeShape::id)
                    .orElse(null);
        if (target == null) continue;
        var path = new ArrayList<>(route(node.id(), target, List.of()));
        if (path.size() < 2) continue;
        var mid = Routing.midpoint(path);
        var decorations = new ArrayList<Mark>();
        decorate(link.sourceEnd(), path, true, node.id(), stroke, decorations);
        decorate(link.targetEnd(), path, false, target, stroke, decorations);
        marks.add(new Mark.Polyline(path, stroke, link.line()));
        marks.addAll(decorations);
        if (!link.label().isBlank()) {
          marks.add(
              new Mark.Label(
                  link.label(),
                  new Pt(mid.x() + 4, mid.y() - 4),
                  Mark.Anchor.START,
                  dev.architect.profiles.Notation.TextStyle.NORMAL,
                  color));
        }
      }
      nodes.put(
          node.id(),
          new NodeShape(
              node.id(),
              node.itemId(),
              node.parentId(),
              node.presentation(),
              node.bounds(),
              node.shape(),
              node.accessibility(),
              node.marks(),
              marks,
              node.overflow()));
    }
  }

  private Frame frame() {
    if (diagram == null || type == null || type.frameOf().isEmpty()) return null;
    var heading = type.frameOf().get().heading(diagram.name());
    double tab = TextMetrics.textWidth(heading) + 2 * PADDING + 8;
    var content = nodes.isEmpty() && edges.isEmpty() ? new Rect(0, 0, 0, 0) : extent();
    double top = Outlines.FRAME_TAB_HEIGHT + FRAME_MARGIN / 2;
    var r =
        new Rect(
            content.x() - FRAME_MARGIN,
            content.y() - FRAME_MARGIN - top,
            Math.max(content.width() + 2 * FRAME_MARGIN, tab + FRAME_MARGIN),
            content.height() + 2 * FRAME_MARGIN + top);
    double th = Outlines.FRAME_TAB_HEIGHT;
    var marks = new ArrayList<Mark>();
    marks.add(
        new Mark.Outline(
            Outlines.shape(Shape.FRAME, r),
            null,
            Colors.LINE,
            dev.architect.profiles.Notation.LineStyle.SOLID,
            1));
    marks.add(
        new Mark.Polyline(
            List.of(
                new Pt(r.x(), r.y() + th),
                new Pt(r.x() + tab - 6, r.y() + th),
                new Pt(r.x() + tab, r.y() + th - 6),
                new Pt(r.x() + tab, r.y())),
            Colors.LINE,
            null));
    marks.add(
        new Mark.Label(
            heading,
            new Pt(r.x() + PADDING, r.y() + BASELINE + 2),
            Mark.Anchor.START,
            dev.architect.profiles.Notation.TextStyle.BOLD,
            Colors.TEXT));
    return new Frame(r, heading, marks);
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
    // Siblings are painted largest first, so a frame is behind the shapes drawn over it even when
    // they are not nested in it; hit testing, in reverse paint order, finds the smaller shape.
    Comparator<NodeView> behind =
        Comparator.comparing(
                (NodeView v) -> -v.bounds().width().multiply(v.bounds().height()).doubleValue())
            .thenComparing(NodeView::id);
    roots.sort(behind);
    children.values().forEach(list -> list.sort(behind));
    var queue = new ArrayDeque<Map.Entry<NodeView, Rect>>();
    for (var r : roots) queue.add(Map.entry(r, new Rect(0, 0, 0, 0)));
    while (!queue.isEmpty()) {
      var next = queue.poll();
      var v = next.getKey();
      var parent = next.getValue();
      var b = Rect.of(v.bounds()).translate(parent.x(), parent.y());
      // A child on its parent's border is stored where it was dropped and drawn on the border, so
      // dragging it slides it along the border and it follows the parent when that is resized.
      if (v.parentId() != null && onBoundary(snapshot, type, byId.get(v.parentId()), v))
        b = onBorder(parent, b, stemmed(snapshot, v) ? STUB_LENGTH : -1);
      ordered.add(v);
      stored.put(v.id(), b);
      for (var c : children.getOrDefault(v.id(), List.of())) queue.add(Map.entry(c, b));
    }
    var in = new SceneLayout.Input(snapshot, diagram, ordered, stored);
    var arranged = new LinkedHashMap<>(stored);
    arranged.putAll(layout.arrange(in));
    return new ProfileScene(
        snapshot, diagram, type, layout, in, arranged, Map.of(), Map.of(), null, problems);
  }

  /**
   * True if {@code type} draws {@code child} on the border of {@code parent}. A boundary rule that
   * makes the parent the owner applies only to a child the parent's item owns, so an entry point of
   * a state machine sits on its frame while an initial state drawn in it does not.
   */
  private static boolean onBoundary(
      Snapshot snapshot, DiagramType type, NodeView parent, NodeView child) {
    if (type == null || parent == null) return false;
    var p = snapshot.item(parent.itemId()).orElse(null);
    var c = snapshot.item(child.itemId()).orElse(null);
    if (p == null || c == null) return false;
    var rule = snapshot.environment().nesting(type, p.stereotype(), c.stereotype()).orElse(null);
    return rule != null && rule.boundary() && (!rule.ownsChild() || p.id().equals(c.ownerId()));
  }

  /** {@code child} moved so its centre is the point of {@code parent}'s border nearest to it. */
  static Rect onBorder(Rect parent, Rect child) {
    return onBorder(parent, child, -1);
  }

  /**
   * {@code child} moved onto the point of {@code parent}'s border nearest to it: centred on it, or,
   * with a {@code stem} of zero or more, that far outside it (a ball or socket on its stem).
   */
  static Rect onBorder(Rect parent, Rect child, double stem) {
    var c = child.center();
    double x = Math.clamp(c.x(), parent.x(), parent.maxX());
    double y = Math.clamp(c.y(), parent.y(), parent.maxY());
    var side = side(parent, new Pt(x, y));
    double out = stem < 0 ? 0 : stem;
    double w = child.width() / 2, h = child.height() / 2;
    switch (side) {
      case LEFT -> x = parent.x() - (stem < 0 ? 0 : out + w);
      case RIGHT -> x = parent.maxX() + (stem < 0 ? 0 : out + w);
      case TOP -> y = parent.y() - (stem < 0 ? 0 : out + h);
      case BOTTOM -> y = parent.maxY() + (stem < 0 ? 0 : out + h);
    }
    return new Rect(x - w, y - h, child.width(), child.height());
  }

  /** True if {@code view}'s presentation is a shape drawn on a stem beyond its parent's border. */
  private static boolean stemmed(Snapshot snapshot, NodeView view) {
    return snapshot.environment().notation(view.presentation()).orElse(null)
            instanceof dev.architect.profiles.Notation.Node n
        && Outlines.stemmed(n.shape());
  }

  private enum Side {
    LEFT,
    RIGHT,
    TOP,
    BOTTOM
  }

  /** The side of {@code r} nearest {@code p}; left, right, top, bottom on a tie. */
  private static Side side(Rect r, Pt p) {
    double left = Math.abs(p.x() - r.x());
    double right = Math.abs(r.maxX() - p.x());
    double top = Math.abs(p.y() - r.y());
    double bottom = Math.abs(r.maxY() - p.y());
    double min = Math.min(Math.min(left, right), Math.min(top, bottom));
    if (min == left) return Side.LEFT;
    if (min == right) return Side.RIGHT;
    return min == top ? Side.TOP : Side.BOTTOM;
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
    if (item != null && NodeView.FOREIGN_REFERENCE.equals(view.presentation())) {
      var foreign = snapshot.foreignRefs().get(view.itemId());
      if (foreign != null) return foreignNode(view, r, foreign);
    }
    var notation =
        env.notation(view.presentation()).orElse(null)
                instanceof dev.architect.profiles.Notation.Node n
            ? n
            : null;
    var marks = new ArrayList<Mark>();
    if (notation == null || item == null) {
      var foreign = snapshot.foreignRefs().get(view.itemId());
      var reason =
          item != null
              ? "unknown presentation " + view.presentation()
              : foreign != null
                  ? FOREIGN_MARK + " " + foreignLabel(foreign) + " (other model not available)"
                  : "missing item";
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
    notation =
        (dev.architect.profiles.Notation.Node) Appearance.effective(env, snapshot, notation, item);
    var style = notation.style();
    var fill =
        first(
            view.style().fillColor(),
            style == null ? null : style.fill(),
            env.defaultFill(notation).orElse(null),
            NODE_FILL);
    if (dev.architect.profiles.Notation.NO_FILL.equals(fill)) fill = null;
    var stroke =
        first(view.style().lineColor(), style == null ? null : style.stroke(), Colors.LINE);
    var text = Colors.text(view.style());
    var border = style == null || style.border() == null ? null : style.border();
    boolean outlined = border != dev.architect.profiles.Notation.LineStyle.NONE;
    var outline = Outlines.shape(notation.shape(), r);
    if (Outlines.stemmed(notation.shape()) && attachedTo(view)) {
      // A ball or socket on its parent's border hangs on a stem from that border, a socket opening
      // away from the parent.
      var away = outward(view, r);
      double ux = away == Side.RIGHT ? 1 : away == Side.LEFT ? -1 : 0;
      double uy = away == Side.BOTTOM ? 1 : away == Side.TOP ? -1 : 0;
      double half = Math.min(r.width(), r.height()) / 2;
      var c = r.center();
      var near = new Pt(c.x() - ux * half, c.y() - uy * half);
      var root = new Pt(near.x() - ux * STUB_LENGTH, near.y() - uy * STUB_LENGTH);
      marks.add(new Mark.Polyline(List.of(root, near), stroke, null));
      if (notation.shape() == Shape.SOCKET) outline = Outlines.socket(r, near);
    }
    if (notation.shape() == Shape.SOCKET) fill = null;
    marks.add(
        new Mark.Outline(outline, fill, outlined ? stroke : null, outlined ? border : null, 1));
    for (var detail : Outlines.details(notation.shape(), r))
      marks.add(
          new Mark.Outline(
              detail.path(),
              detail.filled() ? stroke : null,
              stroke,
              detail.line() != null ? detail.line() : outlined ? border : null,
              1));
    var rendered = Labels.render(env, snapshot, notation, item);
    if (notation.symbol() != null) symbol(notation, r, stroke, marks);
    var icon = notation.icon() == null ? null : icon(notation, item, r, stroke, marks);
    boolean centred =
        notation.compartments().isEmpty()
            && switch (notation.shape()) {
              case ELLIPSE, DIAMOND, HEXAGON -> true;
              default -> false;
            };
    // An empty text line (a keyword line with no keywords) takes no space.
    var shown = new ArrayList<Integer>();
    var outsideLines = new ArrayList<Integer>();
    var cornerLines = new ArrayList<Integer>();
    var wrapLines = new ArrayList<Integer>();
    for (int i = 0; i < rendered.lines().size(); i++)
      if (!rendered.lines().get(i).isEmpty()) {
        var line = notation.text().get(i);
        (line.outside()
                ? outsideLines
                : line.corner() ? cornerLines : line.wrap() ? wrapLines : shown)
            .add(i);
      }
    double y = r.y() + Outlines.top(notation.shape(), r) + PADDING;
    if (centred) y = r.y() + (r.height() - shown.size() * LINE) / 2 - 2;
    boolean tabbed = Outlines.tabbed(notation.shape());
    double cx = r.center().x();
    if (icon != null) {
      for (int line = 0; line < shown.size(); line++) {
        double width = TextMetrics.textWidth(rendered.lines().get(shown.get(line)));
        double left = tabbed ? r.x() + PADDING : cx - width / 2;
        double top = y + line * LINE;
        if (left < icon.maxX()
            && left + width > icon.x()
            && top < icon.maxY()
            && top + LINE > icon.y()) {
          y = icon.maxY() + PADDING;
          break;
        }
      }
    }
    // A frame's first line is its name tab; any further lines are centred in its body (a UML
    // interaction use's "ref" tab and the interaction it refers to).
    var body = tabbed && shown.size() > 1 ? shown.subList(1, shown.size()) : List.<Integer>of();
    if (!body.isEmpty()) {
      double top =
          r.y()
              + Outlines.FRAME_TAB_HEIGHT
              + (r.height() - Outlines.FRAME_TAB_HEIGHT - body.size() * LINE) / 2;
      for (int k = 0; k < body.size(); k++)
        marks.add(
            new Mark.Label(
                rendered.lines().get(body.get(k)),
                new Pt(cx, top + k * LINE + BASELINE),
                Mark.Anchor.MIDDLE,
                notation.text().get(body.get(k)).style(),
                text));
      shown = new ArrayList<>(shown.subList(0, 1));
    }
    for (var i : shown) {
      marks.add(
          tabbed
              ? new Mark.Label(
                  rendered.lines().get(i),
                  new Pt(r.x() + PADDING, y + BASELINE - 2),
                  Mark.Anchor.START,
                  notation.text().get(i).style(),
                  text)
              : new Mark.Label(
                  rendered.lines().get(i),
                  new Pt(cx, y + BASELINE),
                  Mark.Anchor.MIDDLE,
                  notation.text().get(i).style(),
                  text));
      y += LINE;
    }
    if (tabbed) y = Math.max(y, r.y() + Outlines.FRAME_TAB_HEIGHT);
    // Wrapped text follows, left-aligned, a little apart from the lines above and from each other.
    double overflow = 0;
    if (!wrapLines.isEmpty()) {
      if (icon != null) y = Math.max(y, icon.maxY() + PADDING);
      double width = r.width() - 2 * PADDING;
      boolean first = true;
      for (var i : wrapLines) {
        if (rendered.lines().get(i).isBlank()) continue;
        if (!first || !shown.isEmpty()) y += WRAP_GAP;
        first = false;
        for (var piece : TextMetrics.wrap(rendered.lines().get(i), width)) {
          marks.add(
              new Mark.Label(
                  piece,
                  new Pt(r.x() + PADDING, y + BASELINE),
                  Mark.Anchor.START,
                  notation.text().get(i).style(),
                  text));
          y += LINE;
        }
      }
      overflow = Math.max(0, y + PADDING - r.maxY());
    }
    if (icon != null && !rendered.sections().isEmpty()) y = Math.max(y, icon.maxY());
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
    // A layout's text may lie beyond the node (a communication diagram's message labels), so it is
    // not clipped; its other marks are drawn with the node's own.
    var outside = new ArrayList<Mark>();
    for (var m : decorations.getOrDefault(view.id(), List.of()))
      (m instanceof Mark.Label ? outside : marks).add(m);
    var stubSide = outward(view, r);
    boolean stubbed = stubs(notation, item, r, stubSide, stroke, text, outside);
    if (!outsideLines.isEmpty()) {
      var lines = new ArrayList<String>();
      var styles = new ArrayList<dev.architect.profiles.Notation.TextStyle>();
      for (var i : outsideLines) {
        lines.add(rendered.lines().get(i));
        styles.add(notation.text().get(i).style());
      }
      // Beside its stubs the name turns a quarter, so the two do not cross; so does the name of a
      // ball or socket a line leaves from, the line continuing its stem.
      var side = view.parentId() == null || !attachedTo(view) ? Side.BOTTOM : stubSide;
      if (stubbed || (Outlines.stemmed(notation.shape()) && attachedTo(view) && joined(view)))
        side =
            switch (side) {
              case LEFT, RIGHT -> Side.BOTTOM;
              case TOP, BOTTOM -> stubSide == Side.RIGHT ? Side.BOTTOM : Side.RIGHT;
            };
      var block = new ArrayList<Mark>();
      outside(side, r, lines, styles, text, block);
      outside.addAll(placeOutside(view, block));
    }
    if (!cornerLines.isEmpty())
      corner(r, rendered.lines(), cornerLines, notation, stroke, text, outside);
    var accessibility = rendered.accessibility();
    // An item of another model of the project is shown read-only, marked in its top right corner.
    if (snapshot.foreignRefs().containsKey(item.id())) {
      marks.add(
          new Mark.Label(
              FOREIGN_MARK,
              new Pt(r.maxX() - PADDING, r.y() + PADDING + BASELINE),
              Mark.Anchor.END,
              dev.architect.profiles.Notation.TextStyle.NORMAL,
              text));
      accessibility += " (from another model)";
    }
    return new NodeShape(
        view.id(),
        view.itemId(),
        view.parentId(),
        view.presentation(),
        r,
        notation.shape(),
        accessibility,
        marks,
        outside,
        overflow);
  }

  /**
   * Text drawn outside a node: beyond its parent's border when it sits on that border (left of a
   * shape on the left side, above one on the top), else below it.
   */
  private static void outside(
      Side side,
      Rect r,
      List<String> lines,
      List<dev.architect.profiles.Notation.TextStyle> styles,
      String color,
      List<Mark> out) {
    double gap = 3;
    double height = lines.size() * LINE;
    double top =
        switch (side) {
          case LEFT, RIGHT -> r.center().y() - height / 2;
          case TOP -> r.y() - gap - height;
          case BOTTOM -> r.maxY() + gap;
        };
    for (int i = 0; i < lines.size(); i++) {
      double baseline = top + i * LINE + BASELINE;
      var at =
          switch (side) {
            case LEFT ->
                new Mark.Label(
                    lines.get(i),
                    new Pt(r.x() - gap, baseline),
                    Mark.Anchor.END,
                    styles.get(i),
                    color);
            case RIGHT ->
                new Mark.Label(
                    lines.get(i),
                    new Pt(r.maxX() + gap, baseline),
                    Mark.Anchor.START,
                    styles.get(i),
                    color);
            case TOP, BOTTOM ->
                new Mark.Label(
                    lines.get(i),
                    new Pt(r.center().x(), baseline),
                    Mark.Anchor.MIDDLE,
                    styles.get(i),
                    color);
          };
      out.add(at);
    }
  }

  /** True if a line on the diagram ends at {@code view}. */
  private boolean joined(NodeView view) {
    for (var e : snapshot.edges().values())
      if (e.diagramId().equals(view.diagramId()))
        for (var end : e.ends()) if (view.id().equals(end.viewId())) return true;
    return false;
  }

  /** True if {@code view} is drawn on its parent's border. */
  private boolean attachedTo(NodeView view) {
    return view.parentId() != null
        && laidOut.containsKey(view.parentId())
        && onBoundary(snapshot, type, snapshot.nodes().get(view.parentId()), view);
  }

  /** The side a node's stubs and outside text leave by: away from its parent, else right. */
  private Side outward(NodeView view, Rect r) {
    return attachedTo(view) ? side(laidOut.get(view.parentId()), r.center()) : Side.RIGHT;
  }

  private static final double STUB_LENGTH = 18;
  private static final double STUB_SPACING = 30;
  private static final double BALL_RADIUS = 6;

  /**
   * Draws a node's {@link dev.architect.profiles.Notation.Stub}s: for each item a stub's property
   * names, a line leaving the node by {@code side} that ends in a ball or a socket, labelled with
   * the item's name. Stubs are spread across that side, centred on the node. Returns whether any
   * was drawn.
   */
  private boolean stubs(
      dev.architect.profiles.Notation.Node notation,
      Item item,
      Rect r,
      Side side,
      String stroke,
      String color,
      List<Mark> out) {
    var ends = new ArrayList<Map.Entry<String, dev.architect.profiles.Notation.StubEnd>>();
    for (var stub : notation.stubs())
      if (snapshot.environment().value(snapshot, item, stub.property()).orElse(null)
          instanceof Value.Many many)
        for (var v : many.values())
          if (v instanceof Value.Ref ref)
            ends.add(
                Map.entry(
                    snapshot
                        .item(ref.target())
                        .map(
                            i ->
                                dev.architect.profiles.model.Names.storedName(
                                    snapshot.environment(), i))
                        .orElse(""),
                    stub.end()));
    if (ends.isEmpty()) return false;
    double ux = side == Side.RIGHT ? 1 : side == Side.LEFT ? -1 : 0;
    double uy = side == Side.BOTTOM ? 1 : side == Side.TOP ? -1 : 0;
    double px = -uy, py = ux;
    var c = r.center();
    double half = ux != 0 ? r.width() / 2 : r.height() / 2;
    for (int i = 0; i < ends.size(); i++) {
      double offset = (i - (ends.size() - 1) / 2.0) * STUB_SPACING;
      var start = new Pt(c.x() + ux * half + px * offset, c.y() + uy * half + py * offset);
      var neck = new Pt(start.x() + ux * STUB_LENGTH, start.y() + uy * STUB_LENGTH);
      out.add(new Mark.Polyline(List.of(start, neck), stroke, null));
      double reach;
      if (ends.get(i).getValue() == dev.architect.profiles.Notation.StubEnd.BALL) {
        var centre = new Pt(neck.x() + ux * BALL_RADIUS, neck.y() + uy * BALL_RADIUS);
        out.add(
            new Mark.Outline(
                dev.architect.profiles.VectorSymbol.ellipse(
                    centre.x(), centre.y(), BALL_RADIUS, BALL_RADIUS),
                Colors.CANVAS,
                stroke,
                null,
                1));
        reach = 2 * BALL_RADIUS;
      } else {
        double radius = Outlines.SOCKET_RADIUS;
        var centre = new Pt(neck.x() + ux * radius, neck.y() + uy * radius);
        out.add(
            new Mark.Outline(Outlines.socket(centre, radius, neck).path(), null, stroke, null, 1));
        reach = radius;
      }
      var name = ends.get(i).getKey();
      if (name.isEmpty()) continue;
      var tip = new Pt(neck.x() + ux * (reach + 3), neck.y() + uy * (reach + 3));
      out.add(
          switch (side) {
            case RIGHT ->
                new Mark.Label(
                    name,
                    new Pt(tip.x(), tip.y() + 4),
                    Mark.Anchor.START,
                    dev.architect.profiles.Notation.TextStyle.NORMAL,
                    color);
            case LEFT ->
                new Mark.Label(
                    name,
                    new Pt(tip.x(), tip.y() + 4),
                    Mark.Anchor.END,
                    dev.architect.profiles.Notation.TextStyle.NORMAL,
                    color);
            case TOP ->
                new Mark.Label(
                    name,
                    new Pt(tip.x(), tip.y() - 2),
                    Mark.Anchor.MIDDLE,
                    dev.architect.profiles.Notation.TextStyle.NORMAL,
                    color);
            case BOTTOM ->
                new Mark.Label(
                    name,
                    new Pt(tip.x(), tip.y() + BASELINE),
                    Mark.Anchor.MIDDLE,
                    dev.architect.profiles.Notation.TextStyle.NORMAL,
                    color);
          });
    }
    return true;
  }

  /** How far a corner box reaches beyond its node's top-right corner. */
  private static final double CORNER_OVERLAP = 10;

  /**
   * Text in a dashed box over the node's top-right corner, reaching {@link #CORNER_OVERLAP} beyond
   * it to the right and above, and as far into the node: a UML template's parameters.
   */
  private static void corner(
      Rect r,
      List<String> rendered,
      List<Integer> lines,
      dev.architect.profiles.Notation.Node notation,
      String stroke,
      String color,
      List<Mark> out) {
    double width = 0;
    for (var i : lines) width = Math.max(width, TextMetrics.textWidth(rendered.get(i)));
    width += 2 * PADDING;
    double height = lines.size() * LINE + PADDING;
    var box =
        new Rect(r.maxX() + CORNER_OVERLAP - width, r.y() + CORNER_OVERLAP - height, width, height);
    out.add(
        new Mark.Outline(
            Outlines.shape(Shape.RECTANGLE, box),
            Colors.CANVAS,
            stroke,
            dev.architect.profiles.Notation.LineStyle.DASHED,
            1));
    double y = box.y() + PADDING / 2;
    for (var i : lines) {
      out.add(
          new Mark.Label(
              rendered.get(i),
              new Pt(box.x() + PADDING, y + BASELINE),
              Mark.Anchor.START,
              notation.text().get(i).style(),
              color));
      y += LINE;
    }
  }

  /** Draws the symbol at the top-right corner. */
  private void symbol(
      dev.architect.profiles.Notation.Node notation, Rect r, String stroke, List<Mark> marks) {
    var bytes = snapshot.environment().asset(notation, notation.symbol()).orElse(null);
    if (bytes == null) return;
    double top =
        bottomSymbol(notation)
            ? r.maxY() - PADDING - SYMBOL_HEIGHT
            : r.y() + Outlines.top(notation.shape(), r) + PADDING;
    boolean png = notation.symbol().toLowerCase(Locale.ROOT).endsWith(".png");
    figure(bytes, png, r.maxX() - PADDING, top, stroke, marks);
  }

  /**
   * Draws the item's icon, the text of the notation's {@code icon} property (SVG markup or a PNG
   * data URI), at the top-right corner, left of the symbol when there is one. An icon that is not
   * drawable by {@link IconImage} is not drawn. Returns the occupied header area.
   */
  private Rect icon(
      dev.architect.profiles.Notation.Node notation,
      Item item,
      Rect r,
      String stroke,
      List<Mark> marks) {
    if (!(snapshot.environment().value(snapshot, item, notation.icon()).orElse(null)
        instanceof Value.Text t)) return null;
    var icon = IconImage.parse(t.value()).orElse(null);
    if (icon == null) return null;
    double right =
        r.maxX()
            - PADDING
            - (notation.symbol() == null || bottomSymbol(notation) ? 0 : SYMBOL_WIDTH + PADDING);
    double top = r.y() + Outlines.top(notation.shape(), r) + PADDING;
    if (icon.png() != null) {
      var box = new Rect(right - SYMBOL_HEIGHT, top, SYMBOL_HEIGHT, SYMBOL_HEIGHT);
      marks.add(new Mark.Image(box, icon.png()));
      return box;
    }
    return vector(icon.vector(), right, top, stroke, marks);
  }

  private static boolean bottomSymbol(dev.architect.profiles.Notation.Node notation) {
    return notation.symbolPlacement()
        == dev.architect.profiles.Notation.SymbolPlacement.BOTTOM_RIGHT;
  }

  /** Draws a PNG or SVG figure {@link #SYMBOL_HEIGHT} high, its right edge at {@code right}. */
  private static void figure(
      byte[] bytes, boolean png, double right, double top, String stroke, List<Mark> marks) {
    if (png) {
      var box = new Rect(right - SYMBOL_HEIGHT, top, SYMBOL_HEIGHT, SYMBOL_HEIGHT);
      marks.add(new Mark.Image(box, bytes));
      return;
    }
    var parsed = VectorSymbol.parse(bytes);
    if (!parsed.ok()) return;
    vector(parsed.symbol(), right, top, stroke, marks);
  }

  private static Rect vector(
      VectorSymbol s, double right, double top, String stroke, List<Mark> marks) {
    double width = Math.min(SYMBOL_WIDTH, SYMBOL_HEIGHT * s.width() / s.height());
    var placed = s.fit(right - width, top, width, SYMBOL_HEIGHT);
    for (var f : placed.figures())
      marks.add(
          new Mark.Outline(
              f.path(),
              current(f.fill(), stroke),
              current(f.stroke(), stroke),
              null,
              f.strokeWidth()));
    return new Rect(right - width, top, width, SYMBOL_HEIGHT);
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

  private static NodeShape foreignNode(NodeView view, Rect r, ForeignRefs.Entry entry) {
    var text = Colors.text(view.style());
    var kind = entry.stereotype().name();
    var label = foreignLabel(entry);
    var marks = new ArrayList<Mark>();
    marks.add(
        new Mark.Outline(
            Outlines.shape(Shape.RECTANGLE, r),
            first(view.style().fillColor(), NODE_FILL),
            first(view.style().lineColor(), Colors.LINE),
            null,
            1));
    double y = r.y() + PADDING + BASELINE;
    marks.add(
        new Mark.Label(FOREIGN_MARK, new Pt(r.maxX() - PADDING, y), Mark.Anchor.END, null, text));
    marks.add(new Mark.Label(kind, new Pt(r.x() + PADDING, y), Mark.Anchor.START, null, text));
    if (!entry.name().isBlank())
      marks.add(
          new Mark.Label(
              entry.name(),
              new Pt(r.center().x(), y + LINE),
              Mark.Anchor.MIDDLE,
              dev.architect.profiles.Notation.TextStyle.BOLD,
              text));
    var accessible = (entry.name().isBlank() ? kind : kind + " " + label) + " (from another model)";
    return new NodeShape(
        view.id(),
        view.itemId(),
        view.parentId(),
        view.presentation(),
        r,
        Shape.RECTANGLE,
        accessible,
        marks);
  }

  /** A foreign target by its last known name, else its kind (an unnamed relationship). */
  private static String foreignLabel(dev.architect.profiles.model.ForeignRefs.Entry e) {
    return e.name().isBlank() ? e.stereotype().name() : e.name();
  }

  private EdgeShape edge(EdgeView view) {
    var env = snapshot.environment();
    var item = snapshot.item(view.itemId()).orElse(null);
    var notation =
        env.notation(view.presentation()).orElse(null)
                instanceof dev.architect.profiles.Notation.Edge n
            ? n
            : null;
    if (notation != null && item != null)
      notation =
          (dev.architect.profiles.Notation.Edge)
              Appearance.effective(env, snapshot, notation, item);
    if (notation == null || item == null) {
      var foreign = snapshot.foreignRefs().get(view.itemId());
      problems.add(
          new Problem(
              "VIEW_NOT_DRAWABLE",
              view.id(),
              item != null
                  ? "unknown presentation " + view.presentation()
                  : foreign != null
                      ? FOREIGN_MARK + " " + foreignLabel(foreign) + " (other model not available)"
                      : "missing item"));
    }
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
    // A layout may route a connection with one end as a line (a UML lost message).
    var layoutRoute = routes.get(view.id());
    if (view.hub() != null && (layoutRoute == null || layoutRoute.size() < 2)) {
      var hub = Pt.of(view.hub());
      double size =
          notation == null || notation.hubSize() == null
              ? Outlines.HUB
              : notation.hubSize().doubleValue();
      var hubRect = new Rect(hub.x() - size / 2, hub.y() - size / 2, size, size);
      var hubShape = notation == null || notation.hub() == null ? Shape.ELLIPSE : notation.hub();
      var hubFill = notation == null || notation.hubFill() == null ? stroke : notation.hubFill();
      var spokes = new ArrayList<List<Pt>>();
      var endMarks = new ArrayList<Mark>();
      for (int index = 0; index < view.ends().size(); index++) {
        var end = view.ends().get(index);
        var far = endPoint(end.viewId(), hub);
        var near = Outlines.onto(hubShape, hubRect, far, hubRect.boundaryToward(far));
        var spoke = new ArrayList<>(List.of(far, near));
        // A spoke shows its member end at the far end, as a binary line does; decorations placed
        // opposite a member have no single other end on a hub and are not drawn.
        if (notation != null
            && item != null
            && notation.memberEnds() != null
            && end.memberId() != null) {
          var member = Appearance.memberEnd(env, snapshot, notation, item, end.memberId(), null);
          if (member.decoration() != null)
            decorate(member.decoration(), spoke, true, end.viewId(), stroke, endMarks);
          endLabel(view, EdgeView.endLabel(index), member.label(), far, near, text, endMarks);
        }
        spokes.add(List.of(far, near));
        marks.add(new Mark.Polyline(spoke, stroke, line));
      }
      marks.addAll(endMarks);
      marks.add(new Mark.Outline(Outlines.shape(hubShape, hubRect), hubFill, stroke, null, 1));
      if (!label.isEmpty())
        marks.add(
            place(
                view,
                EdgeView.LABEL,
                new Mark.Label(
                    label,
                    new Pt(hub.x(), hubRect.maxY() + BASELINE + 2),
                    Mark.Anchor.MIDDLE,
                    dev.architect.profiles.Notation.TextStyle.NORMAL,
                    text)));
      return new EdgeShape(
          view.id(),
          view.itemId(),
          view.presentation(),
          List.of(),
          hub,
          spokes,
          accessibility,
          marks,
          size);
    }
    var ends = view.ends();
    var source = ends.get(0);
    var target = ends.size() > 1 ? ends.get(1) : ends.getFirst();
    boolean reversed =
        notation != null
            && notation.sourceRole() != null
            && !notation.sourceRole().equals(source.role())
            && notation.sourceRole().equals(target.role());
    var shift = bendShifts.getOrDefault(view.id(), new Pt(0, 0));
    var bends =
        bendOverrides.containsKey(view.id())
            ? bendOverrides.get(view.id())
            : view.points().stream().map(p -> Pt.of(p).plus(shift.x(), shift.y())).toList();
    var routed = routes.get(view.id());
    boolean bendable = routed == null || routed.size() < 2;
    var path = new ArrayList<>(bendable ? route(source.viewId(), target.viewId(), bends) : routed);
    var sourceEnd =
        notation == null ? null : reversed ? notation.targetEnd() : notation.sourceEnd();
    var targetEnd =
        notation == null ? null : reversed ? notation.sourceEnd() : notation.targetEnd();
    Appearance.End sourceMember = null, targetMember = null;
    if (notation != null && item != null && notation.memberEnds() != null) {
      var lineEnds =
          Appearance.lineEnds(env, snapshot, notation, item, source.memberId(), target.memberId());
      // Members of a referred connection are in the item's source-target order, not the view's.
      boolean swap = reversed && notation.memberEnds().of() != null;
      sourceMember = lineEnds.get(swap ? 1 : 0);
      targetMember = lineEnds.get(swap ? 0 : 1);
      if (sourceMember.decoration() != null) sourceEnd = sourceMember.decoration();
      if (targetMember.decoration() != null) targetEnd = targetMember.decoration();
    }
    var tips = List.of(path.getFirst(), path.getLast());
    var nearTips = List.of(Routing.approach(path, true), Routing.approach(path, false));
    var decorations = new ArrayList<Mark>();
    if (sourceEnd != null) decorate(sourceEnd, path, true, source.viewId(), stroke, decorations);
    if (targetEnd != null) decorate(targetEnd, path, false, target.viewId(), stroke, decorations);
    var middle = notation == null ? dev.architect.profiles.Notation.Middle.NONE : notation.middle();
    boolean middleMark = middle != dev.architect.profiles.Notation.Middle.NONE;
    // The marks belong to the drawn source and target, which are the view's ends reversed.
    boolean ballAtSource =
        (middle == dev.architect.profiles.Notation.Middle.BALL_SOCKET) != reversed;
    if (middleMark) ballAndSocket(path, ballAtSource, stroke, line, marks);
    else marks.add(new Mark.Polyline(path, stroke, line));
    marks.addAll(decorations);
    if (sourceMember != null)
      endLabel(
          view,
          EdgeView.endLabel(0),
          sourceMember.label(),
          tips.getFirst(),
          nearTips.getFirst(),
          text,
          marks);
    if (targetMember != null)
      endLabel(
          view,
          EdgeView.endLabel(1),
          targetMember.label(),
          tips.getLast(),
          nearTips.getLast(),
          text,
          marks);
    if (!label.isEmpty())
      marks.add(
          place(
              view,
              EdgeView.LABEL,
              new Mark.Label(
                  label,
                  Routing.midpoint(path).plus(0, middleMark ? -6 - MIDDLE_SOCKET : -6),
                  Mark.Anchor.MIDDLE,
                  dev.architect.profiles.Notation.TextStyle.NORMAL,
                  text)));
    return new EdgeShape(
        view.id(),
        view.itemId(),
        view.presentation(),
        path,
        null,
        List.of(),
        accessibility,
        marks,
        Outlines.HUB,
        bendable ? bends : List.of(),
        bendable);
  }

  /** The radius of the ball and of the socket at the middle of an assembly line. */
  static final double MIDDLE_BALL = 6, MIDDLE_SOCKET = 10;

  /**
   * A line broken at its middle by a ball held in a socket: a UML assembly connector. The ball is
   * on the source's half with {@code ballAtSource}, else on the target's; the socket's half ends at
   * its apex and the ball's at the ball. A line too short to hold them is drawn whole under them.
   */
  private static void ballAndSocket(
      List<Pt> path,
      boolean ballAtSource,
      String stroke,
      dev.architect.profiles.Notation.LineStyle line,
      List<Mark> out) {
    var halves = Routing.split(path);
    var centre = halves.getFirst().getLast();
    var toSource = Routing.approach(halves.getFirst(), false);
    var toTarget = Routing.approach(halves.getLast(), true);
    var source = new ArrayList<>(halves.getFirst());
    var target = new ArrayList<>(halves.getLast());
    double sourceGap = ballAtSource ? MIDDLE_BALL : MIDDLE_SOCKET;
    double targetGap = ballAtSource ? MIDDLE_SOCKET : MIDDLE_BALL;
    if (centre.distance(toSource) > sourceGap && centre.distance(toTarget) > targetGap) {
      source.set(source.size() - 1, towards(centre, toSource, sourceGap));
      target.set(0, towards(centre, toTarget, targetGap));
      out.add(new Mark.Polyline(source, stroke, line));
      out.add(new Mark.Polyline(target, stroke, line));
    } else out.add(new Mark.Polyline(path, stroke, line));
    // The socket bulges towards its own half and opens towards the ball's.
    var socket = Outlines.socket(centre, MIDDLE_SOCKET, ballAtSource ? toTarget : toSource);
    out.add(new Mark.Outline(socket.path(), null, stroke, null, 1));
    var ball =
        new Rect(
            centre.x() - MIDDLE_BALL, centre.y() - MIDDLE_BALL, 2 * MIDDLE_BALL, 2 * MIDDLE_BALL);
    out.add(new Mark.Outline(Outlines.shape(Shape.ELLIPSE, ball), Colors.CANVAS, stroke, null, 1));
  }

  /** The point {@code distance} from {@code from} in the direction of {@code to}. */
  private static Pt towards(Pt from, Pt to, double distance) {
    double length = from.distance(to);
    if (length == 0) return from;
    double t = distance / length;
    return new Pt(from.x() + (to.x() - from.x()) * t, from.y() + (to.y() - from.y()) * t);
  }

  /**
   * A member end's label (an association end's name and multiplicity), beside the line just off its
   * tip, on the side away from the line's direction so two ends' labels do not collide.
   */
  private void endLabel(
      EdgeView view, String key, String label, Pt tip, Pt from, String color, List<Mark> out) {
    if (label == null || label.isBlank()) return;
    double dx = from.x() - tip.x(), dy = from.y() - tip.y();
    double length = Math.hypot(dx, dy);
    if (length == 0) return;
    double ux = dx / length, uy = dy / length;
    var at = new Pt(tip.x() + ux * 18 - uy * 10, tip.y() + uy * 18 + ux * 10 + 4);
    out.add(
        place(
            view,
            key,
            new Mark.Label(
                label.strip(),
                at,
                ux >= 0 ? Mark.Anchor.START : Mark.Anchor.END,
                dev.architect.profiles.Notation.TextStyle.NORMAL,
                color)));
  }

  /**
   * One label of a view as drawn (UB-S13): its key ({@link EdgeView#LABEL} or an end label of an
   * edge view, {@link NodeView#OUTSIDE} for each line of a node's outside text), the label mark,
   * and the offset moved by hand from where it is drawn by default.
   */
  public record ViewLabel(UUID view, String key, Mark.Label mark, Pt offset) {}

  /** The label {@code key} of the view {@code view} drawn at {@code offset}; for dragging. */
  private record LabelMove(UUID view, String key, Pt offset) {}

  /**
   * A preview with the label {@code key} of the line or node {@code view} drawn moved by {@code
   * offset} from where it is drawn by default; for dragging the label (UB-S13).
   */
  public ProfileScene relabeled(UUID view, String key, Pt offset) {
    return new ProfileScene(
        snapshot,
        diagram,
        type,
        layout,
        input,
        laidOut,
        bendShifts,
        bendOverrides,
        new LabelMove(view, key, offset),
        List.of());
  }

  /**
   * The outside text of {@code view}, moved as one block by the offset stored for it, each line
   * recorded for {@link #labelAt}.
   */
  private List<Mark> placeOutside(NodeView view, List<Mark> block) {
    var stored = view.labels().get(NodeView.OUTSIDE);
    var offset = stored == null ? new Pt(0, 0) : Pt.of(stored);
    if (labelMove != null
        && labelMove.view().equals(view.id())
        && labelMove.key().equals(NodeView.OUTSIDE)) offset = labelMove.offset();
    var out = new ArrayList<Mark>();
    for (var m : block) {
      var l = (Mark.Label) m;
      var moved =
          new Mark.Label(
              l.text(),
              l.baseline().plus(offset.x(), offset.y()),
              l.anchor(),
              l.style(),
              l.color());
      out.add(moved);
      nodeLabels.add(new ViewLabel(view.id(), NodeView.OUTSIDE, moved, offset));
    }
    return out;
  }

  /** {@code label} moved by the offset stored for it, recorded for {@link #labelAt}. */
  private Mark.Label place(EdgeView view, String key, Mark.Label label) {
    var stored = view.labels().get(key);
    var offset = stored == null ? new Pt(0, 0) : Pt.of(stored);
    if (labelMove != null && labelMove.view().equals(view.id()) && labelMove.key().equals(key))
      offset = labelMove.offset();
    var moved =
        new Mark.Label(
            label.text(),
            label.baseline().plus(offset.x(), offset.y()),
            label.anchor(),
            label.style(),
            label.color());
    edgeLabels.add(new ViewLabel(view.id(), key, moved, offset));
    return moved;
  }

  /**
   * Adds an end decoration and pulls the line back to where the decoration starts. A socket at a
   * line end on an ellipse (a UML interface drawn as a ball) wraps the ellipse instead, the line
   * meeting the socket's apex.
   */
  private void decorate(
      dev.architect.profiles.Notation.Decoration kind,
      List<Pt> path,
      boolean atStart,
      UUID endView,
      String stroke,
      List<Mark> out) {
    int tipIndex = atStart ? 0 : path.size() - 1;
    var tip = path.get(tipIndex);
    var from = Routing.approach(path, atStart);
    var ball = endView == null ? null : nodes.get(endView);
    if (kind == dev.architect.profiles.Notation.Decoration.SOCKET
        && ball != null
        && ball.shape() == Shape.ELLIPSE) {
      var b = ball.bounds();
      double radius = Math.max(b.width(), b.height()) / 2 + SOCKET_GAP;
      var centre = b.center();
      var socket = Outlines.socket(centre, radius, from);
      out.add(new Mark.Outline(socket.path(), null, stroke, null, 1));
      double length = centre.distance(from);
      if (length > radius) {
        double t = radius / length;
        path.set(
            tipIndex,
            new Pt(
                centre.x() + (from.x() - centre.x()) * t,
                centre.y() + (from.y() - centre.y()) * t));
      }
      return;
    }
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
    var path =
        new ArrayList<>(
            router != null
                ? router.route(
                    sourceRect, targetRect, bends, self, obstacles(sourceView, targetView))
                : Routing.route(sourceRect, targetRect, bends, self, 0, 0));
    if (sourceNode != null && path.size() >= 2)
      path.set(
          0,
          Outlines.onto(sourceNode.shape(), sourceRect, Routing.approach(path, true), path.get(0)));
    if (targetNode != null && path.size() >= 2) {
      int last = path.size() - 1;
      path.set(
          last,
          Outlines.onto(
              targetNode.shape(), targetRect, Routing.approach(path, false), path.get(last)));
    }
    return path;
  }

  /**
   * The shapes a line between two views must go around: every node except the ends themselves, the
   * nodes enclosing either end and the nodes nested in either end. An end on another line counts as
   * the line's nearest enclosing nodes: those of the line's own ends are passable too.
   */
  private List<Rect> obstacles(UUID sourceView, UUID targetView) {
    var ends = new HashSet<UUID>();
    endNodes(sourceView, ends, new HashSet<>());
    endNodes(targetView, ends, new HashSet<>());
    var passable = new HashSet<UUID>(ends);
    for (var end : ends) passable.addAll(ancestors(end));
    var out = new ArrayList<Rect>();
    for (var n : nodes.values())
      if (!passable.contains(n.id()) && Collections.disjoint(ancestors(n.id()), ends))
        out.add(n.bounds());
    return out;
  }

  /** The nodes enclosing a node, innermost first. */
  private List<UUID> ancestors(UUID node) {
    var out = new ArrayList<UUID>();
    var p = nodes.get(node).parentId();
    while (p != null && nodes.containsKey(p) && out.size() < nodes.size() && !p.equals(node)) {
      out.add(p);
      p = nodes.get(p).parentId();
    }
    return out;
  }

  /** The nodes a view stands for as a line's end: itself, or the ends of a line it is. */
  private void endNodes(UUID view, Set<UUID> out, Set<UUID> seen) {
    if (!seen.add(view)) return;
    if (nodes.containsKey(view)) {
      out.add(view);
      return;
    }
    var edge = snapshot.edges().get(view);
    if (edge != null) for (var v : edge.endViews()) endNodes(v, out, seen);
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

  /** The diagram frame, drawn behind every view, when the diagram type declares one. */
  public Optional<Frame> diagramFrame() {
    return Optional.ofNullable(frame);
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

  /** The labels of edge views as drawn, in paint order. */
  public List<ViewLabel> edgeLabels() {
    return List.copyOf(edgeLabels);
  }

  /** The outside text of node views as drawn, a label per line, in paint order. */
  public List<ViewLabel> nodeLabels() {
    return List.copyOf(nodeLabels);
  }

  /**
   * The label that can be moved by hand drawn at {@code p} (within {@code tolerance}): an edge
   * label or a line of a node's outside text, the last painted first.
   */
  public Optional<ViewLabel> labelAt(Pt p, double tolerance) {
    for (var labels : List.of(edgeLabels, nodeLabels))
      for (int i = labels.size() - 1; i >= 0; i--)
        if (extent(labels.get(i).mark()).grow(tolerance).contains(p))
          return Optional.of(labels.get(i));
    return Optional.empty();
  }

  /** The area of the outside text of the node view {@code view} as drawn, if it has any. */
  public Optional<Rect> outsideLabelBounds(UUID view) {
    Rect r = null;
    for (var l : nodeLabels) if (l.view().equals(view)) r = union(r, extent(l.mark()));
    return Optional.ofNullable(r);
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

  /** Recipe context items at {@code p}: layout regions first, then the visible nodes. */
  public List<UUID> contextItemsAt(Pt p) {
    var out = new LinkedHashSet<UUID>();
    for (var region : contextRegions)
      if (region.bounds().contains(p) && snapshot.item(region.itemId()).isPresent())
        out.add(region.itemId());
    for (var view : nodesAt(p)) itemOf(view).ifPresent(out::add);
    return List.copyOf(out);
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

  /** True if the node {@code viewId} is drawn on its parent's border (a boundary nesting). */
  public boolean attached(UUID viewId) {
    var view = snapshot.nodes().get(viewId);
    return view != null
        && view.parentId() != null
        && nodes.containsKey(view.parentId())
        && onBoundary(snapshot, type, snapshot.nodes().get(view.parentId()), view);
  }

  /**
   * {@code bounds} for the node {@code viewId} moved onto the nearest point of its parent's border,
   * as it is drawn there; {@code bounds} unchanged if the node is not {@link #attached}.
   */
  public Rect onParentBorder(UUID viewId, Rect bounds) {
    if (!attached(viewId)) return bounds;
    var view = snapshot.nodes().get(viewId);
    var parent = nodes.get(view.parentId()).bounds();
    return onBorder(parent, bounds, stemmed(snapshot, view) ? STUB_LENGTH : -1);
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
    for (var n : nodes.values()) {
      r = union(r, n.bounds());
      for (var m : n.outside()) r = union(r, extent(m));
    }
    for (var e : edges.values()) for (var m : e.marks()) r = union(r, extent(m));
    return r == null ? new Rect(0, 0, 0, 0) : r;
  }

  /** The area drawn: the views and labels, and the diagram frame around them. */
  public Rect drawnExtent() {
    return frame == null ? extent() : extent().union(frame.bounds());
  }

  /**
   * The exported area, the same for SVG and PNG: the diagram frame with a one-unit margin for its
   * stroke, else the extent with a margin; at least 100 by 100.
   */
  public Rect exportBounds() {
    var e = frame == null ? extent().grow(20) : frame.bounds().grow(1);
    return new Rect(e.x(), e.y(), Math.max(100, e.width()), Math.max(100, e.height()));
  }

  private static Rect union(Rect a, Rect b) {
    return a == null ? b : b == null ? a : a.union(b);
  }

  /** The area one mark covers. */
  public static Rect extent(Mark mark) {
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
        double width = TextMetrics.textWidth(l.text());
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
    // A port, ball or socket whose parent stays put slides along that parent's border instead of
    // moving freely.
    for (var id : views) {
      var parent = parent(id).orElse(null);
      var r = next.get(id);
      if (parent == null || r == null || moving.contains(parent) || !attached(id)) continue;
      var on = onParentBorder(id, r);
      double ox = on.x() - r.x(), oy = on.y() - r.y();
      for (var d : descendants(List.of(id))) {
        var dr = next.get(d);
        if (dr != null) next.put(d, dr.translate(ox, oy));
      }
    }
    var shifts = new HashMap<UUID, Pt>();
    for (var e : linesBetween(moving)) shifts.put(e, new Pt(dx, dy));
    return new ProfileScene(
        snapshot, diagram, type, layout, input, next, shifts, Map.of(), null, List.of());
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
    return new ProfileScene(
        snapshot, diagram, type, layout, input, next, Map.of(), Map.of(), null, List.of());
  }

  /** A preview with the line {@code edge} drawn through {@code bends}; for editing its bends. */
  public ProfileScene rebent(UUID edge, List<Pt> bends) {
    return new ProfileScene(
        snapshot,
        diagram,
        type,
        layout,
        input,
        laidOut,
        Map.of(),
        Map.of(edge, bends),
        null,
        List.of());
  }

  /**
   * Where a bend added at {@code p} on the line {@code edge} goes among its bends: after the bends
   * before the segment of the drawn line nearest to {@code p}.
   */
  public int bendIndexAt(UUID edge, Pt p) {
    var e = edges.get(edge);
    if (e == null) return 0;
    return Routing.bendIndex(e.path(), e.bends(), Routing.nearestSegment(e.path(), p));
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
