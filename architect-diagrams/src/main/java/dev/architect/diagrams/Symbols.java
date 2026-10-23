package dev.architect.diagrams;

import dev.architect.model.ElementKind;
import java.util.*;

/**
 * Derived symbols of component notation (ADR 0006): the component icon, ports' balls (provided
 * interfaces) and sockets (required interfaces), and an assembly connector's ball-and-socket; and
 * of use case notation (ADR 0008): an actor's stick figure; and of deployment notation (ADR 0008
 * §8): a node's three-dimensional box faces and the artifact icon; and of activity notation (§9):
 * control node figures and the call behavior rake; and of state machine notation (§10): pseudostate
 * figures. Deterministic geometry, shared by the painter and the SVG export through {@link Glyph}s.
 */
final class Symbols {
  static final double STEM = 14;
  static final double BALL = 5;
  static final double SOCKET = 8;

  /** Angle between the symbols of one port, in degrees. */
  static final double FAN = 35;

  private Symbols() {}

  /**
   * @param showInterfaces whether a port draws its balls and sockets (not when a connector from
   *     outside its component already shows them)
   */
  static List<Glyph> node(
      DiagramScene.NodeShape node, Optional<DiagramScene.NodeShape> host, boolean showInterfaces) {
    var out = new ArrayList<Glyph>();
    var b = node.bounds();
    if (node.kind() == ElementKind.COMPONENT && b.width() >= 60 && b.height() >= 30) {
      double x = b.maxX() - 18, y = b.y() + 6;
      out.add(new Glyph.Box(new Rect(x, y, 12, 14)));
      out.add(new Glyph.Box(new Rect(x - 3, y + 3, 6, 3)));
      out.add(new Glyph.Box(new Rect(x - 3, y + 8, 6, 3)));
    }
    if (node.kind() == ElementKind.ARTIFACT && b.width() >= 60 && b.height() >= 30)
      out.addAll(document(b.maxX() - 18, b.y() + 6));
    if (node.content().shape() == NodeContent.Shape.NODE) out.addAll(nodeFaces(b));
    if (node.kind() == ElementKind.CALL_BEHAVIOR_ACTION && b.width() >= 60 && b.height() >= 30)
      out.addAll(rake(b.maxX() - 20, b.maxY() - 16));
    out.addAll(control(node.content().shape(), b));
    if (node.kind() == ElementKind.ACTOR)
      out.addAll(stickFigure(b, node.content().keywords().size()));
    var interfaces = node.content().interfaces();
    if (node.kind() == ElementKind.PORT && showInterfaces && !interfaces.isEmpty()) {
      var side = host.map(h -> Ports.side(h.bounds(), b.center())).orElse(Ports.Side.RIGHT);
      double base = Math.atan2(side.ny, side.nx);
      int n = interfaces.size();
      for (int i = 0; i < n; i++) {
        double angle = base + Math.toRadians((i - (n - 1) / 2.0) * FAN);
        double ux = Math.cos(angle), uy = Math.sin(angle);
        var start = b.boundaryToward(b.center().plus(ux * 100, uy * 100));
        var stemEnd = start.plus(ux * STEM, uy * STEM);
        out.add(new Glyph.Polyline(List.of(start, stemEnd)));
        var item = interfaces.get(i);
        double radius = item.provided() ? BALL : SOCKET;
        var center = stemEnd.plus(ux * radius, uy * radius);
        if (item.provided()) out.add(new Glyph.Circle(center, BALL));
        else out.add(new Glyph.Polyline(halfCircle(center, SOCKET, angle + Math.PI)));
        out.add(label(item.name(), center.plus(ux * (radius + 4), uy * (radius + 4)), ux, uy));
      }
    }
    return List.copyOf(out);
  }

  /**
   * An actor's stick figure above its name and {@code keywords} keyword lines: head, body, arms and
   * legs.
   */
  static List<Glyph> stickFigure(Rect b, int keywords) {
    double top = b.y() + 2;
    double bottom = b.maxY() - Notation.NAME_HEIGHT - keywords * Notation.LINE_HEIGHT - 2;
    double height = bottom - top;
    if (height < 12) return List.of();
    double cx = b.x() + b.width() / 2;
    double head = Math.min(height * 0.13, b.width() / 4);
    double neck = top + 2 * head;
    double hip = neck + height * 0.4;
    double reach = Math.min(b.width() / 2 - 2, height * 0.28);
    double shoulders = neck + height * 0.12;
    return List.of(
        new Glyph.Circle(new Pt(cx, top + head), head),
        new Glyph.Polyline(List.of(new Pt(cx, neck), new Pt(cx, hip))),
        new Glyph.Polyline(List.of(new Pt(cx - reach, shoulders), new Pt(cx + reach, shoulders))),
        new Glyph.Polyline(
            List.of(new Pt(cx - reach, bottom), new Pt(cx, hip), new Pt(cx + reach, bottom))));
  }

  /** A node's top and right faces, which with its front face make a three-dimensional box. */
  static List<Glyph> nodeFaces(Rect b) {
    double d = NodeLayout.nodeDepth(b);
    if (d <= 0) return List.of();
    var frontTopRight = new Pt(b.maxX() - d, b.y() + d);
    return List.of(
        new Glyph.Polygon(
            List.of(
                new Pt(b.x(), b.y() + d),
                new Pt(b.x() + d, b.y()),
                new Pt(b.maxX(), b.y()),
                frontTopRight)),
        new Glyph.Polygon(
            List.of(
                frontTopRight,
                new Pt(b.maxX(), b.y()),
                new Pt(b.maxX(), b.maxY() - d),
                new Pt(b.maxX() - d, b.maxY()))));
  }

  /**
   * The figure of a control node, final state or pseudostate of {@code shape} in bounds {@code b};
   * empty for other shapes.
   */
  static List<Glyph> control(NodeContent.Shape shape, Rect b) {
    var c = b.center();
    double r = Math.min(b.width(), b.height()) / 2;
    return switch (shape) {
      case INITIAL -> List.of(new Glyph.Disc(c, r));
      case ACTIVITY_FINAL -> List.of(new Glyph.Circle(c, r), new Glyph.Disc(c, r * 0.6));
      case FLOW_FINAL -> {
        double d = r * Math.sqrt(0.5);
        yield List.of(
            new Glyph.Circle(c, r),
            new Glyph.Polyline(List.of(c.plus(-d, -d), c.plus(d, d))),
            new Glyph.Polyline(List.of(c.plus(-d, d), c.plus(d, -d))));
      }
      case DIAMOND -> List.of(new Glyph.Polygon(diamond(b)));
      case BAR -> List.of(new Glyph.Bar(bar(b)));
      case JUNCTION -> List.of(new Glyph.Disc(c, r));
      case SHALLOW_HISTORY, DEEP_HISTORY ->
          List.of(
              new Glyph.Circle(c, r),
              new Glyph.Text(
                  shape == NodeContent.Shape.SHALLOW_HISTORY ? "H" : "H*",
                  c.plus(0, 4),
                  NodeLayout.Anchor.MIDDLE));
      case TERMINATE -> List.copyOf(cross(b));
      default -> List.of();
    };
  }

  /** The terminate strokes, shared by painting and endpoint clipping. */
  static List<Glyph.Polyline> cross(Rect bounds) {
    var c = bounds.center();
    double d = Math.min(bounds.width(), bounds.height()) / 2 * Math.sqrt(0.5);
    return List.of(
        new Glyph.Polyline(List.of(c.plus(-d, -d), c.plus(d, d))),
        new Glyph.Polyline(List.of(c.plus(-d, d), c.plus(d, -d))));
  }

  /** The square a circular control node is drawn in: centred, its side the shorter one. */
  static Rect circle(Rect b) {
    double side = Math.min(b.width(), b.height());
    return new Rect(b.center().x() - side / 2, b.center().y() - side / 2, side, side);
  }

  /** A decision or merge node's diamond: the midpoints of its bounds' sides. */
  static List<Pt> diamond(Rect b) {
    var c = b.center();
    return List.of(
        new Pt(c.x(), b.y()),
        new Pt(b.maxX(), c.y()),
        new Pt(c.x(), b.maxY()),
        new Pt(b.x(), c.y()));
  }

  /** A fork or join bar: at most 8 units thick, centred along the longer side of its bounds. */
  static Rect bar(Rect b) {
    if (b.width() >= b.height()) {
      double t = Math.min(8, b.height());
      return new Rect(b.x(), b.center().y() - t / 2, b.width(), t);
    }
    double t = Math.min(8, b.width());
    return new Rect(b.center().x() - t / 2, b.y(), t, b.height());
  }

  /** The call behavior rake: a trident 12 × 12 from its top-left corner. */
  static List<Glyph> rake(double x, double y) {
    return List.of(
        new Glyph.Polyline(List.of(new Pt(x + 6, y), new Pt(x + 6, y + 12))),
        new Glyph.Polyline(
            List.of(
                new Pt(x, y + 12),
                new Pt(x, y + 5),
                new Pt(x + 12, y + 5),
                new Pt(x + 12, y + 12))));
  }

  /** The artifact icon: a sheet with a folded corner, 12 × 15 from its top-left corner. */
  static List<Glyph> document(double x, double y) {
    return List.of(
        new Glyph.Polygon(
            List.of(
                new Pt(x, y),
                new Pt(x + 8, y),
                new Pt(x + 12, y + 4),
                new Pt(x + 12, y + 15),
                new Pt(x, y + 15))),
        new Glyph.Polyline(List.of(new Pt(x + 8, y), new Pt(x + 8, y + 4), new Pt(x + 12, y + 4))));
  }

  static List<Glyph> edge(DiagramScene.EdgeShape edge) {
    var middle = edge.notation().middle();
    if (middle == EdgeNotation.Middle.NONE) return List.of();
    var path = edge.path();
    var m = Routing.midpoint(path);
    int segment = Routing.nearestSegment(path, m);
    var a = path.get(segment);
    var c = path.get(segment + 1);
    double dx = c.x() - a.x(), dy = c.y() - a.y();
    double length = Math.hypot(dx, dy);
    if (length == 0) return List.of();
    // u points from the requiring end towards the providing end.
    double ux = dx / length, uy = dy / length;
    if (middle == EdgeNotation.Middle.SOCKET_AT_TARGET) {
      ux = -ux;
      uy = -uy;
    }
    var ball = m.plus(ux * 3, uy * 3);
    double toRequirer = Math.atan2(-uy, -ux);
    return List.of(
        new Glyph.Polyline(halfCircle(ball, SOCKET + 1, toRequirer)), new Glyph.Circle(ball, BALL));
  }

  /** Nine points on the half circle around {@code center} centred on direction {@code angle}. */
  static List<Pt> halfCircle(Pt center, double radius, double angle) {
    var points = new ArrayList<Pt>();
    for (int k = 0; k <= 8; k++) {
      double t = angle - Math.PI / 2 + Math.PI * k / 8;
      points.add(new Pt(center.x() + radius * Math.cos(t), center.y() + radius * Math.sin(t)));
    }
    return points;
  }

  private static Glyph.Text label(String text, Pt at, double ux, double uy) {
    if (ux > 0.3) return new Glyph.Text(text, at.plus(0, 4), NodeLayout.Anchor.START);
    if (ux < -0.3) return new Glyph.Text(text, at.plus(0, 4), NodeLayout.Anchor.END);
    return new Glyph.Text(text, at.plus(0, uy < 0 ? -2 : 10), NodeLayout.Anchor.MIDDLE);
  }
}
