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
 *
 * <p>{@link #orthogonal Right-angle routes} keep the same bend points and add corners so that every
 * segment is horizontal or vertical:
 *
 * <ul>
 *   <li>An end leaves its node straight towards the adjacent bend when the bend is level with the
 *       node (within its x- or y-range); otherwise it leaves the middle of a side facing the bend
 *       and turns once. Of the two facing sides, the one whose route does not double back on itself
 *       wins, then the shorter route, then the left or right side when the bend is at least as far
 *       away horizontally as vertically. Between two bends that are not level, the route turns
 *       once, continuing along the arriving segment's axis unless that would double back.
 *   <li>Without bends, nodes whose x-ranges overlap are joined by one vertical segment in the
 *       middle of the overlap, and nodes whose y-ranges overlap by one horizontal segment; others
 *       by a Z-shape that turns half-way between the facing sides.
 *   <li>Without bends, a node nested in another is joined to the enclosing node's nearest side by
 *       one segment (ties: right, bottom, left, top); overlapping nodes by an L through their
 *       centres.
 *   <li>When both ends would run over each other (a self-loop with bends level with one side), each
 *       end may also leave any side's middle through a {@value #STUB}-unit stub.
 *   <li>Corners in line with their neighbours are dropped; stored bends never are, so each one
 *       stays on the drawn route. A bend on a node's boundary coincides with the end point there,
 *       which is drawn once so that no segment has zero length.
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

  /**
   * The polyline of an edge drawn with right-angle connectors (see the class comment): every
   * segment is horizontal or vertical, and the route passes through each of {@code bends}.
   *
   * @param loopIndex for a self-loop without bends, its position among the node's loops
   */
  public static List<Pt> orthogonal(
      Rect source, Rect target, List<Pt> bends, boolean selfLoop, int loopIndex) {
    if (bends.isEmpty() && selfLoop) bends = loop(source, loopIndex);
    if (bends.isEmpty()) return direct(source, target);
    // Each end that is not level with its bend may leave by either facing side; the route that
    // never doubles back on or runs over itself wins, then the shorter, then the earlier option.
    var best = best(attach(source, bends.getFirst()), bends, attach(target, bends.getLast()));
    if (faults(best) == 0) return best;
    // Both ends level with the same bend (a self-loop being edited) or otherwise forced over each
    // other: let each end also leave any side through a short stub.
    var starts = new ArrayList<>(attach(source, bends.getFirst()));
    starts.addAll(stubs(source));
    var ends = new ArrayList<>(attach(target, bends.getLast()));
    ends.addAll(stubs(target));
    var wider = best(starts, bends, ends);
    return faults(wider) < faults(best) ? wider : best;
  }

  /** How far a route leaves a side that does not face its bend before turning. */
  static final double STUB = 20;

  private static List<Pt> best(List<Pt[]> starts, List<Pt> bends, List<Pt[]> ends) {
    List<Pt> best = null;
    double bestScore = Double.POSITIVE_INFINITY;
    for (var start : starts)
      for (var end : ends) {
        var path = orthogonal(start, bends, end);
        double score = faults(path) * 1e9 + length(path);
        if (score < bestScore) {
          best = path;
          bestScore = score;
        }
      }
    return best;
  }

  /** Leaving each side of {@code node} from its middle, a {@link #STUB} straight out. */
  private static List<Pt[]> stubs(Rect node) {
    var c = node.center();
    return List.of(
        new Pt[] {new Pt(node.maxX(), c.y()), new Pt(node.maxX() + STUB, c.y())},
        new Pt[] {new Pt(c.x(), node.maxY()), new Pt(c.x(), node.maxY() + STUB)},
        new Pt[] {new Pt(node.x(), c.y()), new Pt(node.x() - STUB, c.y())},
        new Pt[] {new Pt(c.x(), node.y()), new Pt(c.x(), node.y() - STUB)});
  }

  /** Reversals plus pairs of segments that run along each other: what a route must avoid. */
  private static int faults(List<Pt> path) {
    int n = reversals(path);
    for (int i = 1; i < path.size(); i++)
      for (int j = i + 2; j < path.size(); j++)
        if (overlap(path.get(i - 1), path.get(i), path.get(j - 1), path.get(j))) n++;
    return n;
  }

  /** True if two axis-aligned segments lie on one line and share more than a point. */
  private static boolean overlap(Pt a, Pt b, Pt c, Pt d) {
    if (a.y() == b.y() && c.y() == d.y() && a.y() == c.y())
      return Math.min(Math.max(a.x(), b.x()), Math.max(c.x(), d.x()))
          > Math.max(Math.min(a.x(), b.x()), Math.min(c.x(), d.x()));
    if (a.x() == b.x() && c.x() == d.x() && a.x() == c.x())
      return Math.min(Math.max(a.y(), b.y()), Math.max(c.y(), d.y()))
          > Math.max(Math.min(a.y(), b.y()), Math.min(c.y(), d.y()));
    return false;
  }

  /** The route from one end through the bends to the other, with corners where needed. */
  private static List<Pt> orthogonal(Pt[] start, List<Pt> bends, Pt[] end) {
    var path = new ArrayList<Pt>();
    var kept = new ArrayList<Boolean>();
    for (int i = 0; i < start.length; i++) towards(path, kept, start[i], i == 0);
    for (var b : bends) towards(path, kept, b, true);
    for (int i = end.length - 1; i >= 0; i--) towards(path, kept, end[i], i == 0);
    return simplify(path, kept);
  }

  /** Adds {@code b} to the route, after a corner if it is not level with the last point. */
  private static void towards(List<Pt> path, List<Boolean> kept, Pt b, boolean keep) {
    if (!path.isEmpty()) {
      var a = path.getLast();
      if (a.x() != b.x() && a.y() != b.y()) {
        // Keep going along the axis of the arriving segment unless that turns back on it.
        var before = path.size() > 1 ? path.get(path.size() - 2) : a;
        boolean arrivingSideways = before.y() == a.y() && before.x() != a.x();
        boolean arrivingUpOrDown = before.x() == a.x() && before.y() != a.y();
        boolean horizontal;
        if (arrivingSideways)
          horizontal = Math.signum(b.x() - a.x()) == Math.signum(a.x() - before.x());
        else if (arrivingUpOrDown)
          horizontal = Math.signum(b.y() - a.y()) != Math.signum(a.y() - before.y());
        else horizontal = true;
        add(path, kept, horizontal ? new Pt(b.x(), a.y()) : new Pt(a.x(), b.y()), false);
      }
    }
    add(path, kept, b, keep);
  }

  /** How many times a polyline turns straight back on itself. */
  private static int reversals(List<Pt> path) {
    int n = 0;
    for (int i = 2; i < path.size(); i++) {
      var a = path.get(i - 2);
      var b = path.get(i - 1);
      var c = path.get(i);
      double ux = b.x() - a.x(), uy = b.y() - a.y(), vx = c.x() - b.x(), vy = c.y() - b.y();
      if (ux * vy - uy * vx == 0 && ux * vx + uy * vy < 0) n++;
    }
    return n;
  }

  private static double length(List<Pt> path) {
    double total = 0;
    for (int i = 1; i < path.size(); i++) total += path.get(i - 1).distance(path.get(i));
    return total;
  }

  /**
   * From the outer node's boundary straight to the inner node, across the narrowest gap between
   * them; ties prefer the right, bottom, left, then top side, so concentric nodes use the right.
   */
  private static List<Pt> enclosed(Rect outer, Rect inner) {
    var c = inner.center();
    double right = outer.maxX() - inner.maxX(), bottom = outer.maxY() - inner.maxY();
    double left = inner.x() - outer.x(), top = inner.y() - outer.y();
    double nearest = Math.min(Math.min(right, bottom), Math.min(left, top));
    if (nearest == right) return List.of(new Pt(outer.maxX(), c.y()), new Pt(inner.maxX(), c.y()));
    if (nearest == bottom) return List.of(new Pt(c.x(), outer.maxY()), new Pt(c.x(), inner.maxY()));
    if (nearest == left) return List.of(new Pt(outer.x(), c.y()), new Pt(inner.x(), c.y()));
    return List.of(new Pt(c.x(), outer.y()), new Pt(c.x(), inner.y()));
  }

  /** A right-angle route between two nodes without bends. */
  private static List<Pt> direct(Rect s, Rect t) {
    double ox0 = Math.max(s.x(), t.x()), ox1 = Math.min(s.maxX(), t.maxX());
    double oy0 = Math.max(s.y(), t.y()), oy1 = Math.min(s.maxY(), t.maxY());
    boolean xOverlap = ox1 >= ox0, yOverlap = oy1 >= oy0;
    if (!s.equals(t) && s.contains(t)) return enclosed(s, t);
    if (!s.equals(t) && t.contains(s)) return enclosed(t, s).reversed();
    if (xOverlap && yOverlap) {
      // Overlapping nodes: an L through the centres, clipped by the shapes' outlines if at all.
      var sc = s.center();
      var tc = t.center();
      if (sc.x() == tc.x() || sc.y() == tc.y()) return List.of(sc, tc);
      return List.of(sc, new Pt(tc.x(), sc.y()), tc);
    }
    if (xOverlap) {
      double x = (ox0 + ox1) / 2;
      return s.maxY() <= t.y()
          ? List.of(new Pt(x, s.maxY()), new Pt(x, t.y()))
          : List.of(new Pt(x, s.y()), new Pt(x, t.maxY()));
    }
    if (yOverlap) {
      double y = (oy0 + oy1) / 2;
      return s.maxX() <= t.x()
          ? List.of(new Pt(s.maxX(), y), new Pt(t.x(), y))
          : List.of(new Pt(s.x(), y), new Pt(t.maxX(), y));
    }
    var sc = s.center();
    var tc = t.center();
    double dx = tc.x() - sc.x(), dy = tc.y() - sc.y();
    if (Math.abs(dx) >= Math.abs(dy)) {
      var from = new Pt(dx > 0 ? s.maxX() : s.x(), sc.y());
      var to = new Pt(dx > 0 ? t.x() : t.maxX(), tc.y());
      double mid = (from.x() + to.x()) / 2;
      return List.of(from, new Pt(mid, from.y()), new Pt(mid, to.y()), to);
    }
    var from = new Pt(sc.x(), dy > 0 ? s.maxY() : s.y());
    var to = new Pt(tc.x(), dy > 0 ? t.y() : t.maxY());
    double mid = (from.y() + to.y()) / 2;
    return List.of(from, new Pt(from.x(), mid), new Pt(to.x(), mid), to);
  }

  /**
   * The ways a right-angle route between {@code node} and its adjacent bend may meet the node, best
   * first: each the end point, then the corner between it and the bend if the two are not level.
   */
  private static List<Pt[]> attach(Rect node, Pt bend) {
    if (node.contains(bend)) {
      // A bend inside the node (an enclosing node): leave by the nearest side.
      double left = bend.x() - node.x(), right = node.maxX() - bend.x();
      double top = bend.y() - node.y(), bottom = node.maxY() - bend.y();
      double nearest = Math.min(Math.min(left, right), Math.min(top, bottom));
      Pt end;
      if (nearest == left) end = new Pt(node.x(), bend.y());
      else if (nearest == right) end = new Pt(node.maxX(), bend.y());
      else if (nearest == top) end = new Pt(bend.x(), node.y());
      else end = new Pt(bend.x(), node.maxY());
      return List.<Pt[]>of(new Pt[] {end});
    }
    if (bend.x() >= node.x() && bend.x() <= node.maxX())
      return List.<Pt[]>of(
          new Pt[] {new Pt(bend.x(), bend.y() < node.y() ? node.y() : node.maxY())});
    if (bend.y() >= node.y() && bend.y() <= node.maxY())
      return List.<Pt[]>of(
          new Pt[] {new Pt(bend.x() < node.x() ? node.x() : node.maxX(), bend.y())});
    var c = node.center();
    double dx = bend.x() - c.x(), dy = bend.y() - c.y();
    var sideways =
        new Pt[] {new Pt(dx > 0 ? node.maxX() : node.x(), c.y()), new Pt(bend.x(), c.y())};
    var upOrDown =
        new Pt[] {new Pt(c.x(), dy > 0 ? node.maxY() : node.y()), new Pt(c.x(), bend.y())};
    return Math.abs(dx) >= Math.abs(dy) ? List.of(sideways, upOrDown) : List.of(upOrDown, sideways);
  }

  private static void add(List<Pt> path, List<Boolean> kept, Pt p, boolean keep) {
    path.add(p);
    kept.add(keep);
  }

  /**
   * Merges points that repeat their predecessor, so no segment has zero length (a bend on a node's
   * boundary is drawn as the end point there), and drops added corners in line with both
   * neighbours. End points and stored bends ({@code kept}) are never dropped otherwise.
   */
  private static List<Pt> simplify(List<Pt> path, List<Boolean> kept) {
    var out = new ArrayList<Pt>(path.size());
    var outKept = new ArrayList<Boolean>(path.size());
    for (int i = 0; i < path.size(); i++) {
      var p = path.get(i);
      if (!out.isEmpty() && out.getLast().equals(p)) {
        if (kept.get(i)) outKept.set(outKept.size() - 1, true);
        continue;
      }
      out.add(p);
      outKept.add(kept.get(i));
    }
    for (int i = out.size() - 2; i >= 1; i--) {
      if (outKept.get(i)) continue;
      var a = out.get(i - 1);
      var b = out.get(i);
      var c = out.get(i + 1);
      boolean inLine = (a.x() == b.x() && b.x() == c.x()) || (a.y() == b.y() && b.y() == c.y());
      if (inLine || b.equals(c)) {
        out.remove(i);
        outKept.remove(i);
      }
    }
    return List.copyOf(out);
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
   * The point a line's end is approached from, for its direction: the nearest point of {@code path}
   * after its first (or before its last) that differs from that end, or the adjacent point if none
   * does.
   */
  public static Pt approach(List<Pt> path, boolean atStart) {
    int n = path.size();
    var tip = path.get(atStart ? 0 : n - 1);
    for (int k = 1; k < n; k++) {
      var p = path.get(atStart ? k : n - 1 - k);
      if (!p.equals(tip)) return p;
    }
    return path.get(atStart ? Math.min(1, n - 1) : Math.max(n - 2, 0));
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

  /**
   * The polyline cut at its {@link #midpoint}: the first half ending at the midpoint and the second
   * starting there, each with at least two points.
   */
  public static List<List<Pt>> split(List<Pt> path) {
    if (path.size() < 2) return List.of(List.copyOf(path), List.copyOf(path));
    double total = 0;
    for (int i = 1; i < path.size(); i++) total += path.get(i - 1).distance(path.get(i));
    double remaining = total / 2;
    for (int i = 1; i < path.size(); i++) {
      var a = path.get(i - 1);
      var b = path.get(i);
      double length = a.distance(b);
      if (length >= remaining && length > 0) {
        double t = remaining / length;
        var mid = new Pt(a.x() + (b.x() - a.x()) * t, a.y() + (b.y() - a.y()) * t);
        var first = new ArrayList<>(path.subList(0, i));
        first.add(mid);
        var second = new ArrayList<Pt>();
        second.add(mid);
        second.addAll(path.subList(i, path.size()));
        return List.of(first, second);
      }
      remaining -= length;
    }
    return List.of(List.of(path.getFirst(), path.getFirst()), List.copyOf(path));
  }

  /** Distance from {@code p} to the nearest segment of a polyline. */
  public static double distance(List<Pt> path, Pt p) {
    double best = Double.POSITIVE_INFINITY;
    for (int i = 1; i < path.size(); i++)
      best = Math.min(best, segmentDistance(path.get(i - 1), path.get(i), p));
    return path.size() == 1 ? path.getFirst().distance(p) : best;
  }

  /**
   * How many of {@code bends} (in order, each on {@code path}) come before segment {@code segment}
   * of {@code path} ends: the index at which a bend added on that segment goes. A bend drawn as an
   * end point (on the node's boundary) counts there.
   */
  public static int bendIndex(List<Pt> path, List<Pt> bends, int segment) {
    int index = 0;
    for (int i = 0; i <= segment && i < path.size() && index < bends.size(); i++)
      if (path.get(i).equals(bends.get(index))) index++;
    return index;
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
}
