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
      case NOTE, FOLDER, BOX3D -> polygon(corners(shape, r));
      case ACTOR -> {
        var f = figure(r);
        yield VectorSymbol.ellipse(
            f.x() + f.width() / 2, f.y() + f.height() / 8, f.height() / 8, f.height() / 8);
      }
      case BULLSEYE, CIRCLE_CROSS -> {
        double radius = Math.min(w, h) / 2;
        yield VectorSymbol.ellipse(x + w / 2, y + h / 2, radius, radius);
      }
      case CROSS ->
          List.of(
              new Segment.MoveTo(x, y),
              new Segment.LineTo(x + w, y + h),
              new Segment.MoveTo(x + w, y),
              new Segment.LineTo(x, y + h));
      case FRAME ->
          polygon(List.of(new Pt(x, y), new Pt(x + w, y), new Pt(x + w, y + h), new Pt(x, y + h)));
      case LIFELINE -> {
        double head = head(r);
        yield polygon(
            List.of(new Pt(x, y), new Pt(x + w, y), new Pt(x + w, y + head), new Pt(x, y + head)));
      }
    };
  }

  /**
   * A stroke drawn over the outline: a cylinder's front rim, a note's folded corner, a folder's tab
   * edge, a node's depth edges, an actor's limbs, a bullseye's centre, a frame's name tab, a
   * lifeline's dashed tail. {@code filled} paths are filled with the line colour.
   */
  public record Detail(List<Segment> path, boolean filled, Notation.LineStyle line) {
    public Detail {
      path = List.copyOf(path);
    }

    static Detail stroke(List<Segment> path) {
      return new Detail(path, false, null);
    }
  }

  /** The strokes drawn over a shape's outline, in drawing order. */
  public static List<Detail> details(Notation.Shape shape, Rect r) {
    double x = r.x(), y = r.y(), w = r.width(), h = r.height();
    return switch (shape) {
      case CYLINDER -> {
        double ry = rim(r), k = 0.5522847498307936, cx = x + w / 2, rx = w / 2;
        yield List.of(
            Detail.stroke(
                List.of(
                    new Segment.MoveTo(x, y + ry),
                    new Segment.CubicTo(
                        x, y + ry + ry * k, cx - rx * k, y + 2 * ry, cx, y + 2 * ry),
                    new Segment.CubicTo(
                        cx + rx * k, y + 2 * ry, x + w, y + ry + ry * k, x + w, y + ry))));
      }
      case NOTE -> {
        double f = fold(r);
        yield List.of(
            Detail.stroke(
                List.of(
                    new Segment.MoveTo(x + w - f, y),
                    new Segment.LineTo(x + w - f, y + f),
                    new Segment.LineTo(x + w, y + f))));
      }
      case FOLDER -> {
        double tw = tabWidth(r), th = tabHeight(r);
        yield List.of(
            Detail.stroke(
                List.of(new Segment.MoveTo(x, y + th), new Segment.LineTo(x + tw, y + th))));
      }
      case BOX3D -> {
        double d = depth(r);
        yield List.of(
            Detail.stroke(
                List.of(
                    new Segment.MoveTo(x, y + d),
                    new Segment.LineTo(x + w - d, y + d),
                    new Segment.LineTo(x + w - d, y + h),
                    new Segment.MoveTo(x + w - d, y + d),
                    new Segment.LineTo(x + w, y))));
      }
      case ACTOR -> {
        var f = figure(r);
        double cx = f.x() + f.width() / 2, unit = f.height() / 8;
        double neck = f.y() + 2 * unit, hip = f.y() + 5 * unit, arms = f.y() + 3 * unit;
        yield List.of(
            Detail.stroke(
                List.of(
                    new Segment.MoveTo(cx, neck),
                    new Segment.LineTo(cx, hip),
                    new Segment.MoveTo(cx - 2 * unit, arms),
                    new Segment.LineTo(cx + 2 * unit, arms),
                    new Segment.MoveTo(cx - 2 * unit, f.maxY()),
                    new Segment.LineTo(cx, hip),
                    new Segment.LineTo(cx + 2 * unit, f.maxY()))));
      }
      case BULLSEYE -> {
        double radius = Math.min(w, h) / 2 * 0.6;
        yield List.of(
            new Detail(VectorSymbol.ellipse(x + w / 2, y + h / 2, radius, radius), true, null));
      }
      case CIRCLE_CROSS -> {
        double radius = Math.min(w, h) / 2, d = radius * 0.7071067811865476;
        double cx = x + w / 2, cy = y + h / 2;
        yield List.of(
            Detail.stroke(
                List.of(
                    new Segment.MoveTo(cx - d, cy - d),
                    new Segment.LineTo(cx + d, cy + d),
                    new Segment.MoveTo(cx + d, cy - d),
                    new Segment.LineTo(cx - d, cy + d))));
      }
      case FRAME -> {
        double tw = Math.min(w, frameTab(r)), th = Math.min(h, FRAME_TAB_HEIGHT);
        yield List.of(
            Detail.stroke(
                List.of(
                    new Segment.MoveTo(x, y + th),
                    new Segment.LineTo(x + tw - 6, y + th),
                    new Segment.LineTo(x + tw, y + th - 6),
                    new Segment.LineTo(x + tw, y))));
      }
      case LIFELINE -> {
        double head = head(r);
        if (h <= head) yield List.of();
        yield List.of(
            new Detail(
                List.of(
                    new Segment.MoveTo(x + w / 2, y + head), new Segment.LineTo(x + w / 2, y + h)),
                false,
                Notation.LineStyle.DASHED));
      }
      default -> List.of();
    };
  }

  /** Height of a frame's name tab. */
  static final double FRAME_TAB_HEIGHT = 20;

  /** Height of a lifeline's head; the rest of its bounds is the dashed tail. */
  public static final double LIFELINE_HEAD = 40;

  /** Width of a frame's name tab: wide enough for a short name, at most the frame's width. */
  static double frameTab(Rect r) {
    return Math.min(r.width(), Math.max(60, r.width() / 3));
  }

  private static double head(Rect r) {
    return Math.min(r.height(), LIFELINE_HEAD);
  }

  private static double tabWidth(Rect r) {
    return Math.min(r.width() * 0.4, 48);
  }

  private static double tabHeight(Rect r) {
    return Math.min(r.height() / 4, 12);
  }

  private static double depth(Rect r) {
    return Math.min(12, Math.min(r.width(), r.height()) / 6);
  }

  /** The stick figure's area: the top of the bounds, above the text line below it. */
  private static Rect figure(Rect r) {
    double h = Math.max(r.height() * 0.6, r.height() - ACTOR_TEXT);
    double w = Math.min(r.width(), h / 2);
    return new Rect(r.x() + (r.width() - w) / 2, r.y(), w, h);
  }

  private static final double ACTOR_TEXT = 20;

  /**
   * Where a shape's text starts below its top edge: below a cylinder's rim, a folder's tab, a
   * node's depth edge, an actor's figure, a lifeline's head stays at its top.
   */
  static double top(Notation.Shape shape, Rect r) {
    return switch (shape) {
      case CYLINDER -> 2 * rim(r);
      case FOLDER -> tabHeight(r);
      case BOX3D -> depth(r);
      case ACTOR -> figure(r).height() - 4;
      default -> 0;
    };
  }

  /** True if text is drawn left-aligned in the shape's name tab (frames). */
  static boolean tabbed(Notation.Shape shape) {
    return shape == Notation.Shape.FRAME;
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
      case FOLDER -> {
        double tw = tabWidth(r), th = tabHeight(r);
        yield List.of(
            new Pt(x, y),
            new Pt(x + tw, y),
            new Pt(x + tw, y + th),
            new Pt(x + w, y + th),
            new Pt(x + w, y + h),
            new Pt(x, y + h));
      }
      case BOX3D -> {
        double d = depth(r);
        yield List.of(
            new Pt(x, y + d),
            new Pt(x + d, y),
            new Pt(x + w, y),
            new Pt(x + w, y + h - d),
            new Pt(x + w - d, y + h),
            new Pt(x, y + h));
      }
      default -> null;
    };
  }

  /** The square centred in {@code r} that round shapes are drawn in. */
  private static Rect square(Rect r) {
    double d = Math.min(r.width(), r.height());
    return new Rect(r.x() + (r.width() - d) / 2, r.y() + (r.height() - d) / 2, d, d);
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
      case BULLSEYE, CIRCLE_CROSS -> Routing.ontoEllipse(square(r), from, end);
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
          case ARROW, OPEN_ARROW, TRIANGLE, FILLED_TRIANGLE -> {
            boolean triangle =
                kind == Notation.Decoration.TRIANGLE || kind == Notation.Decoration.FILLED_TRIANGLE;
            double back = triangle ? 12 : 10;
            double half = triangle ? 7 : 5;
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
            yield new Decoration(
                path,
                kind == Notation.Decoration.ARROW || kind == Notation.Decoration.FILLED_TRIANGLE,
                !open);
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
      case TRIANGLE, FILLED_TRIANGLE -> 12;
      case DIAMOND, FILLED_DIAMOND -> 16;
      case CIRCLE -> 10;
      case OPEN_ARROW, NONE -> 0;
    };
  }
}
