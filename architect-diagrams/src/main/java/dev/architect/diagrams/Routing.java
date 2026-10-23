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
 *   <li>For nested nodes, the line runs from the enclosing node's boundary to the inner node's
 *       boundary. Concentric nodes use the right side. Manual bends remain unchanged.
 *   <li>Other overlapping nodes or a bend point inside a node clip to the node center rather than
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
    boolean sourceContains = !source.equals(target) && source.contains(target);
    boolean targetContains = !source.equals(target) && target.contains(source);
    if (bends.isEmpty() && selfLoop) bends = loop(source, loopIndex);
    if (!bends.isEmpty()) {
      var path = new ArrayList<Pt>(bends.size() + 2);
      path.add(
          sourceContains
              ? boundaryAlong(source, source.center(), bends.getFirst())
              : source.boundaryToward(bends.getFirst()));
      path.addAll(bends);
      path.add(
          targetContains
              ? boundaryAlong(target, target.center(), bends.getLast())
              : target.boundaryToward(bends.getLast()));
      return path;
    }
    if (sourceContains) return nested(source, target, offset);
    if (targetContains) return nested(target, source, -offset).reversed();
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

  /** Extends the center line to the outer boundary, then clips the inner end toward it. */
  private static List<Pt> nested(Rect outer, Rect inner, double offset) {
    var from = outer.center();
    var to = inner.center();
    double dx = to.x() - from.x(), dy = to.y() - from.y();
    double length = Math.hypot(dx, dy);
    if (length == 0) {
      dx = 1;
      length = 1;
    }
    double nx = -dy / length * offset, ny = dx / length * offset;
    from = clampInside(outer, from.plus(nx, ny));
    to = clampInside(inner, to.plus(nx, ny));
    var outside = boundaryAlong(outer, from, to);
    return List.of(outside, inner.boundaryFrom(to, outside));
  }

  /** The ray from an interior point through another point, extended to the rectangle's edge. */
  private static Pt boundaryAlong(Rect bounds, Pt inside, Pt toward) {
    double dx = toward.x() - inside.x(), dy = toward.y() - inside.y();
    if (dx == 0 && dy == 0) dx = 1;
    double t = Double.POSITIVE_INFINITY;
    if (dx > 0) t = Math.min(t, (bounds.maxX() - inside.x()) / dx);
    if (dx < 0) t = Math.min(t, (bounds.x() - inside.x()) / dx);
    if (dy > 0) t = Math.min(t, (bounds.maxY() - inside.y()) / dy);
    if (dy < 0) t = Math.min(t, (bounds.y() - inside.y()) / dy);
    return clampInside(bounds, inside.plus(t * dx, t * dy));
  }

  /** Clips to the actual terminate strokes; a fanned ray missing both aims at their crossing. */
  public static Pt ontoCross(Rect bounds, Pt from, Pt end) {
    double dx = end.x() - from.x(), dy = end.y() - from.y();
    double length2 = dx * dx + dy * dy;
    if (length2 == 0) return bounds.center();
    double best = Double.POSITIVE_INFINITY;
    for (var stroke : Symbols.cross(bounds)) {
      var a = stroke.points().getFirst();
      var b = stroke.points().getLast();
      double ex = b.x() - a.x(), ey = b.y() - a.y();
      double ax = a.x() - from.x(), ay = a.y() - from.y();
      double denominator = dx * ey - dy * ex;
      if (Math.abs(denominator) < 1e-9) {
        if (Math.abs(ax * dy - ay * dx) >= 1e-9) continue;
        // Collinear: the ray first touches the nearer end, or already lies on the stroke.
        double ta = (ax * dx + ay * dy) / length2;
        double tb = ((b.x() - from.x()) * dx + (b.y() - from.y()) * dy) / length2;
        if (Math.max(ta, tb) >= 0) best = Math.min(best, Math.max(0, Math.min(ta, tb)));
      } else {
        double t = (ax * ey - ay * ex) / denominator;
        double u = (ax * dy - ay * dx) / denominator;
        if (t >= 0 && u >= 0 && u <= 1) best = Math.min(best, t);
      }
    }
    return Double.isFinite(best) ? from.plus(best * dx, best * dy) : bounds.center();
  }

  /**
   * Moves an end point derived for a node's bounding rectangle onto the ellipse inscribed in it (a
   * use case): the point where the line from {@code from} (the adjacent route point) through {@code
   * end} enters the ellipse. Returns {@code end} when {@code from} lies inside the ellipse or the
   * line misses it.
   */
  public static Pt ontoEllipse(Rect r, Pt from, Pt end) {
    double a = r.width() / 2, b = r.height() / 2;
    if (a <= 0 || b <= 0) return end;
    double cx = r.x() + a, cy = r.y() + b;
    double px = (from.x() - cx) / a, py = (from.y() - cy) / b;
    double dx = (end.x() - from.x()) / a, dy = (end.y() - from.y()) / b;
    double qa = dx * dx + dy * dy, qb = 2 * (px * dx + py * dy), qc = px * px + py * py - 1;
    if (qc <= 0 || qa == 0) return end;
    double disc = qb * qb - 4 * qa * qc;
    if (disc < 0) return end;
    double t = (-qb - Math.sqrt(disc)) / (2 * qa);
    if (t < 0) return end;
    return new Pt(from.x() + t * (end.x() - from.x()), from.y() + t * (end.y() - from.y()));
  }

  /**
   * Moves an end point onto a convex polygon inside the node's bounds (a decision diamond, a fork
   * bar): where the line from {@code from} through {@code end} first meets the polygon. Returns
   * {@code end} when {@code from} lies inside the polygon or the line misses it.
   */
  public static Pt ontoPolygon(List<Pt> polygon, Pt from, Pt end) {
    double dx = end.x() - from.x(), dy = end.y() - from.y();
    double best = Double.POSITIVE_INFINITY;
    double sign = 0;
    boolean inside = true;
    int n = polygon.size();
    for (int i = 0; i < n; i++) {
      var a = polygon.get(i);
      var b = polygon.get((i + 1) % n);
      double ex = b.x() - a.x(), ey = b.y() - a.y();
      // A point is inside a convex polygon when it is on the same side of every edge.
      double side = Math.signum(ex * (from.y() - a.y()) - ey * (from.x() - a.x()));
      if (side != 0 && sign == 0) sign = side;
      else if (side != 0 && side != sign) inside = false;
      double denominator = dx * ey - dy * ex;
      if (denominator == 0) continue;
      double t = ((a.x() - from.x()) * ey - (a.y() - from.y()) * ex) / denominator;
      double u = ((a.x() - from.x()) * dy - (a.y() - from.y()) * dx) / denominator;
      if (t >= 0 && u >= 0 && u <= 1) best = Math.min(best, t);
    }
    if (inside || !Double.isFinite(best)) return end;
    return new Pt(from.x() + best * dx, from.y() + best * dy);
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
      case OPEN_ARROW, HOLLOW_TRIANGLE, FILLED_ARROW -> {
        double back = decoration == EdgeNotation.Decoration.FILLED_ARROW ? 10 : 12;
        double half = decoration == EdgeNotation.Decoration.HOLLOW_TRIANGLE ? 7 : 5;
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
