package dev.architect.diagrams.profile;

import dev.architect.diagrams.Pt;
import dev.architect.diagrams.Rect;
import dev.architect.diagrams.Routing;
import dev.architect.profiles.Notation;
import dev.architect.profiles.VectorSymbol;
import dev.architect.profiles.VectorSymbol.Segment;
import java.util.*;

/**
 * Outlines of the notation vocabulary: node shapes, the extra strokes some shapes draw (a
 * cylinder's front rim, a note's fold), end decorations, and where a line meets a shape. Pure
 * geometry; every caller gets the same outline for the same rectangle.
 */
public final class Outlines {
  /** Corner radius of a rounded rectangle, at most. */
  static final double CORNER = 10;

  /** Size of a hub drawn for a connection with other than two ends. */
  static final double HUB = 18;

  private Outlines() {}

  public static List<Segment> shape(Notation.Shape shape, Rect r) {
    double x = r.x(), y = r.y(), w = r.width(), h = r.height();
    return switch (shape) {
      case RECTANGLE ->
          polygon(List.of(new Pt(x, y), new Pt(x + w, y), new Pt(x + w, y + h), new Pt(x, y + h)));
      case ROUNDED_RECTANGLE -> {
        double c = Math.min(CORNER, Math.min(w, h) / 4);
        double k = c * 0.5522847498307936;
        yield List.of(
            new Segment.MoveTo(x + c, y),
            new Segment.LineTo(x + w - c, y),
            new Segment.CubicTo(x + w - c + k, y, x + w, y + c - k, x + w, y + c),
            new Segment.LineTo(x + w, y + h - c),
            new Segment.CubicTo(x + w, y + h - c + k, x + w - c + k, y + h, x + w - c, y + h),
            new Segment.LineTo(x + c, y + h),
            new Segment.CubicTo(x + c - k, y + h, x, y + h - c + k, x, y + h - c),
            new Segment.LineTo(x, y + c),
            new Segment.CubicTo(x, y + c - k, x + c - k, y, x + c, y),
            new Segment.Close());
      }
      case ELLIPSE -> VectorSymbol.ellipse(x + w / 2, y + h / 2, w / 2, h / 2);
      case DIAMOND -> polygon(corners(shape, r));
      case HEXAGON -> polygon(corners(shape, r));
      case CYLINDER -> {
        double ry = rim(r);
        double k = 0.5522847498307936;
        double cx = x + w / 2, rx = w / 2;
        yield List.of(
            new Segment.MoveTo(x, y + ry),
            new Segment.CubicTo(x, y + ry - ry * k, cx - rx * k, y, cx, y),
            new Segment.CubicTo(cx + rx * k, y, x + w, y + ry - ry * k, x + w, y + ry),
            new Segment.LineTo(x + w, y + h - ry),
            new Segment.CubicTo(x + w, y + h - ry + ry * k, cx + rx * k, y + h, cx, y + h),
            new Segment.CubicTo(cx - rx * k, y + h, x, y + h - ry + ry * k, x, y + h - ry),
            new Segment.Close());
      }
      case NOTE -> polygon(corners(shape, r));
    };
  }

  /** Strokes drawn over the outline: a cylinder's front rim, a note's folded corner. */
  public static List<List<Segment>> details(Notation.Shape shape, Rect r) {
    double x = r.x(), y = r.y(), w = r.width();
    return switch (shape) {
      case CYLINDER -> {
        double ry = rim(r), k = 0.5522847498307936, cx = x + w / 2, rx = w / 2;
        yield List.of(
            List.of(
                new Segment.MoveTo(x, y + ry),
                new Segment.CubicTo(x, y + ry + ry * k, cx - rx * k, y + 2 * ry, cx, y + 2 * ry),
                new Segment.CubicTo(
                    cx + rx * k, y + 2 * ry, x + w, y + ry + ry * k, x + w, y + ry)));
      }
      case NOTE -> {
        double f = fold(r);
        yield List.of(
            List.of(
                new Segment.MoveTo(x + w - f, y),
                new Segment.LineTo(x + w - f, y + f),
                new Segment.LineTo(x + w, y + f)));
      }
      default -> List.of();
    };
  }

  /** The height of the area a shape's own strokes take at its top (a cylinder's rim). */
  static double top(Notation.Shape shape, Rect r) {
    return shape == Notation.Shape.CYLINDER ? 2 * rim(r) : 0;
  }

  private static double rim(Rect r) {
    return Math.min(10, r.height() / 6);
  }

  private static double fold(Rect r) {
    return Math.min(12, Math.min(r.width(), r.height()) / 4);
  }

  /** The corners of a polygonal shape, or null for a curved one. */
  static List<Pt> corners(Notation.Shape shape, Rect r) {
    double x = r.x(), y = r.y(), w = r.width(), h = r.height();
    return switch (shape) {
      case RECTANGLE ->
          List.of(new Pt(x, y), new Pt(x + w, y), new Pt(x + w, y + h), new Pt(x, y + h));
      case DIAMOND ->
          List.of(
              new Pt(x + w / 2, y),
              new Pt(x + w, y + h / 2),
              new Pt(x + w / 2, y + h),
              new Pt(x, y + h / 2));
      case HEXAGON -> {
        double i = Math.min(w / 4, h / 2);
        yield List.of(
            new Pt(x + i, y),
            new Pt(x + w - i, y),
            new Pt(x + w, y + h / 2),
            new Pt(x + w - i, y + h),
            new Pt(x + i, y + h),
            new Pt(x, y + h / 2));
      }
      case NOTE -> {
        double f = fold(r);
        yield List.of(
            new Pt(x, y),
            new Pt(x + w - f, y),
            new Pt(x + w, y + f),
            new Pt(x + w, y + h),
            new Pt(x, y + h));
      }
      default -> null;
    };
  }

  private static List<Segment> polygon(List<Pt> points) {
    var out = new ArrayList<Segment>();
    out.add(new Segment.MoveTo(points.getFirst().x(), points.getFirst().y()));
    for (var p : points.subList(1, points.size())) out.add(new Segment.LineTo(p.x(), p.y()));
    out.add(new Segment.Close());
    return out;
  }

  /**
   * Moves a line end computed on a node's bounding rectangle onto its actual outline, along the
   * line from {@code from} (the adjacent route point).
   */
  static Pt onto(Notation.Shape shape, Rect r, Pt from, Pt end) {
    if (shape == null) return end;
    return switch (shape) {
      case ELLIPSE -> Routing.ontoEllipse(r, from, end);
      case DIAMOND, HEXAGON -> Routing.ontoPolygon(corners(shape, r), from, end);
      default -> end;
    };
  }

  /**
   * The outline of an end decoration whose tip is {@code tip}, pointing away from {@code from}, and
   * whether it is filled with the line colour; empty for {@code none}.
   */
  record Decoration(List<Segment> path, boolean filled, boolean closed) {}

  static Optional<Decoration> decoration(Notation.Decoration kind, Pt tip, Pt from) {
    double dx = tip.x() - from.x(), dy = tip.y() - from.y();
    double length = Math.hypot(dx, dy);
    if (length == 0 || kind == Notation.Decoration.NONE) return Optional.empty();
    double ux = dx / length, uy = dy / length, px = -uy, py = ux;
    return Optional.of(
        switch (kind) {
          case ARROW, OPEN_ARROW, TRIANGLE -> {
            double back = kind == Notation.Decoration.TRIANGLE ? 12 : 10;
            double half = kind == Notation.Decoration.TRIANGLE ? 7 : 5;
            var a = new Pt(tip.x() - ux * back + px * half, tip.y() - uy * back + py * half);
            var b = new Pt(tip.x() - ux * back - px * half, tip.y() - uy * back - py * half);
            var path =
                new ArrayList<Segment>(
                    List.of(
                        new Segment.MoveTo(a.x(), a.y()),
                        new Segment.LineTo(tip.x(), tip.y()),
                        new Segment.LineTo(b.x(), b.y())));
            boolean open = kind == Notation.Decoration.OPEN_ARROW;
            if (!open) path.add(new Segment.Close());
            yield new Decoration(path, kind == Notation.Decoration.ARROW, !open);
          }
          case DIAMOND, FILLED_DIAMOND -> {
            double back = 8, half = 5;
            yield new Decoration(
                polygon(
                    List.of(
                        tip,
                        new Pt(tip.x() - ux * back + px * half, tip.y() - uy * back + py * half),
                        new Pt(tip.x() - ux * 2 * back, tip.y() - uy * 2 * back),
                        new Pt(tip.x() - ux * back - px * half, tip.y() - uy * back - py * half))),
                kind == Notation.Decoration.FILLED_DIAMOND,
                true);
          }
          case CIRCLE ->
              new Decoration(
                  VectorSymbol.ellipse(tip.x() - ux * 5, tip.y() - uy * 5, 5, 5), false, true);
          case NONE -> throw new AssertionError();
        });
  }

  /** How far a decoration reaches back from its tip, where the line itself should stop. */
  static double inset(Notation.Decoration kind) {
    return switch (kind) {
      case ARROW -> 10;
      case TRIANGLE -> 12;
      case DIAMOND, FILLED_DIAMOND -> 16;
      case CIRCLE -> 10;
      case OPEN_ARROW, NONE -> 0;
    };
  }
}
