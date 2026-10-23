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

  /** An open dashed polyline (a lifeline, an operand separator; ADR 0008 §11). */
  record Dashed(List<Pt> points) implements Glyph {
    public Dashed {
      points = List.copyOf(points);
      if (points.size() < 2) throw new IllegalArgumentException("A polyline needs two points");
    }
  }

  /** A circle filled with the canvas color and outlined (an interface ball). */
  record Circle(Pt center, double radius) implements Glyph {}

  /** A circle filled with the line color (an initial node, the centre of an activity final). */
  record Disc(Pt center, double radius) implements Glyph {}

  /** A rectangle filled with the line color (a fork or join bar). */
  record Bar(Rect bounds) implements Glyph {}

  /** A rectangle filled with the node's fill color and outlined (the component icon). */
  record Box(Rect bounds) implements Glyph {}

  /**
   * A closed polygon filled with the node's fill color and outlined (a node's top and side faces,
   * the artifact icon).
   */
  record Polygon(List<Pt> points) implements Glyph {
    public Polygon {
      points = List.copyOf(points);
      if (points.size() < 3) throw new IllegalArgumentException("A polygon needs three points");
    }
  }

  /** A text line at a baseline (an interface name). */
  record Text(String text, Pt baseline, NodeLayout.Anchor anchor) implements Glyph {}

  /** The area a glyph covers, with text estimated as in {@link Notation}. */
  static Rect extent(Glyph glyph) {
    return switch (glyph) {
      case Polyline p -> bounds(p.points());
      case Dashed d -> bounds(d.points());
      case Polygon p -> bounds(p.points());
      case Circle c ->
          new Rect(
              c.center().x() - c.radius(),
              c.center().y() - c.radius(),
              2 * c.radius(),
              2 * c.radius());
      case Disc d ->
          new Rect(
              d.center().x() - d.radius(),
              d.center().y() - d.radius(),
              2 * d.radius(),
              2 * d.radius());
      case Bar b -> b.bounds();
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

  private static Rect bounds(List<Pt> points) {
    Rect r = null;
    for (var point : points) {
      var dot = new Rect(point.x(), point.y(), 0, 0);
      r = r == null ? dot : r.union(dot);
    }
    return r;
  }
}
