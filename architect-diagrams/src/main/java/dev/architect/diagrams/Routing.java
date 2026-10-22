package dev.architect.diagrams;

import java.util.*;

/**
 * Edge geometry. An edge's stored bend points are the user's route and are never recomputed; its
 * two end points are derived each time from the end nodes' bounds: the end point is where the line
 * from the node's center towards the adjacent route point (the first or last bend point, or the
 * other node's center) leaves the node. So when a shape moves, its edges follow it while manual
 * routes stay as edited.
 *
 * <p>Deterministic tie-breaks:
 *
 * <ul>
 *   <li>Straight edges (no bend points) between the same two nodes are fanned out: ordered by edge
 *       ID, the k-th of n is shifted by {@code (k - (n - 1) / 2) × }{@value #PARALLEL_SPACING}
 *       perpendicular to the line between the centers, measured in the direction from the node with
 *       the smaller view ID to the other, so the order does not depend on edge direction.
 *   <li>A straight edge from a node to itself is drawn as a loop over the node's top-right corner,
 *       the k-th loop {@value #LOOP_SPACING} units further out than the previous one.
 *   <li>Overlapping nodes or a bend point inside a node clip to the node center rather than
 *       failing.
 * </ul>
 */
public final class Routing {
  public static final double PARALLEL_SPACING = 16;
  public static final double LOOP_SIZE = 30;
  public static final double LOOP_SPACING = 12;

  private Routing() {}

  /**
   * The full polyline of an edge, from its source end point through its bend points to its target
   * end point.
   *
   * @param offset perpendicular shift of a straight edge (see the class comment); 0 for one edge
   * @param loopIndex for a straight self-loop, its position among the node's loops
   */
  public static List<Pt> route(
      Rect source, Rect target, List<Pt> bends, boolean selfLoop, double offset, int loopIndex) {
    if (bends.isEmpty() && selfLoop) bends = loop(source, loopIndex);
    if (!bends.isEmpty()) {
      var path = new ArrayList<Pt>(bends.size() + 2);
      path.add(source.boundaryToward(bends.getFirst()));
      path.addAll(bends);
      path.add(target.boundaryToward(bends.getLast()));
      return path;
    }
    var from = source.center();
    var to = target.center();
    if (offset != 0) {
      double dx = to.x() - from.x(), dy = to.y() - from.y();
      double length = Math.hypot(dx, dy);
      if (length > 0) {
        double nx = -dy / length * offset, ny = dx / length * offset;
        from = clampInside(source, from.plus(nx, ny));
        to = clampInside(target, to.plus(nx, ny));
      }
    }
    if (source.intersects(target)) return List.of(from, to);
    return List.of(source.boundaryFrom(from, to), target.boundaryFrom(to, from));
  }

  private static Pt clampInside(Rect r, Pt p) {
    return new Pt(
        Math.max(r.x(), Math.min(r.maxX(), p.x())), Math.max(r.y(), Math.min(r.maxY(), p.y())));
  }

  /** The bend points of a straight self-loop over the node's top-right corner. */
  static List<Pt> loop(Rect node, int index) {
    double size = LOOP_SIZE + index * LOOP_SPACING;
    double inset = Math.min(node.width(), node.height()) / 4;
    return List.of(
        new Pt(node.maxX() - inset, node.y() - size),
        new Pt(node.maxX() + size, node.y() - size),
        new Pt(node.maxX() + size, node.y() + inset));
  }

  /**
   * Where an edge's middle label goes: above the middle of its route, higher when a symbol (an
   * assembly's ball-and-socket) is drawn there.
   */
  public static Pt labelPoint(List<Pt> path, EdgeNotation notation) {
    return midpoint(path).plus(0, notation.middle() == EdgeNotation.Middle.NONE ? -6 : -16);
  }

  /** The point at the middle of a polyline's length, for the relationship label. */
  public static Pt midpoint(List<Pt> path) {
    double total = 0;
    for (int i = 1; i < path.size(); i++) total += path.get(i - 1).distance(path.get(i));
    double remaining = total / 2;
    for (int i = 1; i < path.size(); i++) {
      var a = path.get(i - 1);
      var b = path.get(i);
      double length = a.distance(b);
      if (length >= remaining && length > 0) {
        double t = remaining / length;
        return new Pt(a.x() + (b.x() - a.x()) * t, a.y() + (b.y() - a.y()) * t);
      }
      remaining -= length;
    }
    return path.getFirst();
  }

  /** Distance from {@code p} to the nearest segment of a polyline. */
  public static double distance(List<Pt> path, Pt p) {
    double best = Double.POSITIVE_INFINITY;
    for (int i = 1; i < path.size(); i++)
      best = Math.min(best, segmentDistance(path.get(i - 1), path.get(i), p));
    return path.size() == 1 ? path.getFirst().distance(p) : best;
  }

  /** The index of the segment of {@code path} nearest to {@code p} (segment i joins i and i+1). */
  public static int nearestSegment(List<Pt> path, Pt p) {
    int best = 0;
    double distance = Double.POSITIVE_INFINITY;
    for (int i = 1; i < path.size(); i++) {
      double d = segmentDistance(path.get(i - 1), path.get(i), p);
      if (d < distance) {
        distance = d;
        best = i - 1;
      }
    }
    return best;
  }

  static double segmentDistance(Pt a, Pt b, Pt p) {
    double dx = b.x() - a.x(), dy = b.y() - a.y();
    double length2 = dx * dx + dy * dy;
    if (length2 == 0) return a.distance(p);
    double t = ((p.x() - a.x()) * dx + (p.y() - a.y()) * dy) / length2;
    t = Math.max(0, Math.min(1, t));
    return p.distance(new Pt(a.x() + dx * t, a.y() + dy * t));
  }

  /**
   * The outline of an end decoration whose tip is {@code tip}, pointing away from {@code from}: an
   * open arrow (3 points, a polyline), a triangle (3 points, closed) or a diamond (4 points,
   * closed). Empty for {@link EdgeNotation.Decoration#NONE}.
   */
  public static List<Pt> decoration(EdgeNotation.Decoration decoration, Pt tip, Pt from) {
    double dx = tip.x() - from.x(), dy = tip.y() - from.y();
    double length = Math.hypot(dx, dy);
    if (length == 0 || decoration == EdgeNotation.Decoration.NONE) return List.of();
    double ux = dx / length, uy = dy / length;
    double px = -uy, py = ux;
    return switch (decoration) {
      case OPEN_ARROW, HOLLOW_TRIANGLE -> {
        double back = 12, half = decoration == EdgeNotation.Decoration.OPEN_ARROW ? 5 : 7;
        yield List.of(
            new Pt(tip.x() - ux * back + px * half, tip.y() - uy * back + py * half),
            tip,
            new Pt(tip.x() - ux * back - px * half, tip.y() - uy * back - py * half));
      }
      case HOLLOW_DIAMOND, FILLED_DIAMOND -> {
        double back = 8, half = 5;
        yield List.of(
            tip,
            new Pt(tip.x() - ux * back + px * half, tip.y() - uy * back + py * half),
            new Pt(tip.x() - ux * 2 * back, tip.y() - uy * 2 * back),
            new Pt(tip.x() - ux * back - px * half, tip.y() - uy * back - py * half));
      }
      case NONE -> List.of();
    };
  }

  /** A label line and the point it is centered on horizontally, at its baseline. */
  public record Label(String text, Pt baseline) {}

  /** Approximate half height of a label line, for keeping labels clear of lines and nodes. */
  private static final double HALF_TEXT_HEIGHT = 6;

  private static final double LABEL_GAP = 5;

  /**
   * Where the labels of one edge end go, given the end point and the next point of the route: the
   * first label (an end name) on one side of the line and the second (a multiplicity) on the other,
   * each moved along the line until its estimated text box clears the node and across the line
   * until it clears the line. A single label goes on the first side.
   */
  public static List<Label> endLabels(List<String> labels, Pt end, Pt next) {
    double dx = next.x() - end.x(), dy = next.y() - end.y();
    double length = Math.hypot(dx, dy);
    double ux = length == 0 ? 1 : dx / length, uy = length == 0 ? 0 : dy / length;
    var out = new ArrayList<Label>();
    for (int i = 0; i < Math.min(2, labels.size()); i++) {
      var text = labels.get(i);
      double halfWidth = Notation.textWidth(text) / 2;
      // Half extents of the text box projected on the line and on its normal (-uy, ux).
      double along = LABEL_GAP + Math.abs(ux) * halfWidth + Math.abs(uy) * HALF_TEXT_HEIGHT;
      double aside = LABEL_GAP + Math.abs(uy) * halfWidth + Math.abs(ux) * HALF_TEXT_HEIGHT;
      double side = i == 0 ? -1 : 1;
      double cx = end.x() + ux * along - uy * aside * side;
      double cy = end.y() + uy * along + ux * aside * side;
      out.add(new Label(text, new Pt(cx, cy + HALF_TEXT_HEIGHT - 2)));
    }
    return out;
  }
}
