package dev.architect.diagrams;

import dev.architect.model.ElementKind;
import java.util.*;

/**
 * Derived symbols of component notation (ADR 0006): the component icon, ports' balls (provided
 * interfaces) and sockets (required interfaces), and an assembly connector's ball-and-socket.
 * Deterministic geometry, shared by the painter and the SVG export through {@link Glyph}s.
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
