package dev.architect.diagrams;

import java.util.*;

/**
 * A derived drawing primitive that is not a node outline or an edge line: the component icon, a
 * port's provided (ball) and required (socket) interfaces, an assembly connector's ball-and-socket.
 * The scene computes glyphs from the model and the geometry; the Java2D painter and the SVG export
 * draw the same list in the view's line and text colors, so exports match the screen.
 */
public sealed interface Glyph {
  /** An open polyline (for example a stem or a socket's half circle). */
  record Polyline(List<Pt> points) implements Glyph {
    public Polyline {
      points = List.copyOf(points);
      if (points.size() < 2) throw new IllegalArgumentException("A polyline needs two points");
    }
  }

  /** A circle filled with the canvas color and outlined (an interface ball). */
  record Circle(Pt center, double radius) implements Glyph {}

  /** A rectangle filled with the node's fill color and outlined (the component icon). */
  record Box(Rect bounds) implements Glyph {}

  /** A text line at a baseline (an interface name). */
  record Text(String text, Pt baseline, NodeLayout.Anchor anchor) implements Glyph {}

  /** The area a glyph covers, with text estimated as in {@link Notation}. */
  static Rect extent(Glyph glyph) {
    return switch (glyph) {
      case Polyline p -> {
        Rect r = null;
        for (var point : p.points()) {
          var dot = new Rect(point.x(), point.y(), 0, 0);
          r = r == null ? dot : r.union(dot);
        }
        yield r;
      }
      case Circle c ->
          new Rect(
              c.center().x() - c.radius(),
              c.center().y() - c.radius(),
              2 * c.radius(),
              2 * c.radius());
      case Box b -> b.bounds();
      case Text t -> {
        double width = Notation.textWidth(t.text());
        double x =
            switch (t.anchor()) {
              case START -> t.baseline().x();
              case MIDDLE -> t.baseline().x() - width / 2;
              case END -> t.baseline().x() - width;
            };
        yield new Rect(x, t.baseline().y() - 12, width, 16);
      }
    };
  }
}
