package dev.architect.diagrams;

import java.util.*;

/**
 * Routes right-angle connectors around the shapes of a diagram, one edge after another, so that
 * lines do not run through shapes and cross or run along each other as little as possible. One
 * router serves one scene: each routed edge is remembered so that later edges avoid it.
 *
 * <p>The method is that of orthogonal connector routing (Wybrow, Marriott and Stuckey, GD 2009):
 *
 * <ol>
 *   <li><b>Routing graph.</b> Inside a window around the edge's ends and bend points, the lines
 *       through every obstacle side, every side {@value #MARGIN} units further out, the ends'
 *       centres, the bend points and each earlier route's segments (and {@value #SPACING} units to
 *       either side of them) form a grid. A step between neighbouring grid points is impossible
 *       inside a shape and costs extra within {@value #MARGIN} units of one.
 *   <li><b>Shortest path.</b> A* over (grid point, heading, bend points passed) finds the cheapest
 *       route: length, plus {@value #BEND} per bend, {@value #CROSSING} per crossing of an earlier
 *       route, {@value #OVERLAP} per unit run along an earlier route and up to {@value #OFF_CENTRE}
 *       for an end away from the middle of its side, in proportion to the distance from the middle
 *       over half the side (so a line between shapes of different sizes prefers the middle of the
 *       smaller one). An end leaves its shape straight out of a side and arrives straight into one,
 *       and the route passes through the stored bend points in order, so each one stays on the
 *       drawn line. A search that has not finished after {@value #EXACT_BUDGET} states (typically a
 *       long line that cannot avoid crossing others) starts again with the estimate weighted
 *       {@value #GREED} times: weighted A*, which explores far less for a route at most that much
 *       costlier.
 *   <li><b>Centring.</b> A segment between two corners that are not bend points, where the route
 *       continues the same way on both sides (a Z), is moved to the middle of the free space it may
 *       slide in, or as near to it as it can go without crossing or meeting more earlier routes.
 * </ol>
 *
 * <p>The window first spans the ends and bends with {@value #WINDOW} units around them; if no route
 * exists there, it spans the whole diagram. When there is still none (an end enclosed by shapes, a
 * bend inside a shape), when the ends overlap or nest, or when the grid would be too large, the
 * edge falls back to {@link Routing#orthogonal}. The result depends only on the shapes, the edge
 * and the routes before it, so routing edges in a fixed order is deterministic.
 */
public final class OrthogonalRouter {
  /** Clearance kept from shapes where there is room. */
  public static final double MARGIN = 12;

  /** Distance between neighbouring parallel lines. */
  public static final double SPACING = 10;

  static final double WINDOW = 80;
  static final double BEND = 24;
  static final double CROSSING = 48;
  static final double OVERLAP = 4;
  static final double CLOSE = 2;
  static final double OFF_CENTRE = 20;

  /** Exact search gives up after this many states and searches greedily instead. */
  static final int EXACT_BUDGET = 1_500;

  /** How much the greedy search overweights the remaining-cost estimate. */
  static final double GREED = 2;

  static final int MAX_EXPANSIONS = 400_000;

  private static final int RIGHT = 0, DOWN = 1, LEFT = 2, UP = 3;
  private static final int[] DI = {1, 0, -1, 0}, DJ = {0, 1, 0, -1};

  /** Earlier routes' horizontal segments as {y, x0, x1} and vertical ones as {x, y0, y1}. */
  private final List<double[]> horizontal = new ArrayList<>(), vertical = new ArrayList<>();

  /** The same segments by the line they lie on. */
  private final Map<Double, List<double[]>> horizontalAt = new HashMap<>(),
      verticalAt = new HashMap<>();

  /**
   * The right-angle route of an edge from {@code source} to {@code target} through {@code bends},
   * avoiding {@code obstacles} (the shapes other than the ends and what encloses or is nested in
   * them). A zero-size end is a point (an end on another line) that may be left and reached from
   * any direction. The route is remembered for later edges.
   *
   * @param selfLoop for an edge from a shape to itself without bends, routes it over the shape's
   *     top-right corner as {@link Routing#orthogonal} does
   */
  public List<Pt> route(
      Rect source, Rect target, List<Pt> bends, boolean selfLoop, List<Rect> obstacles) {
    var waypoints = bends.isEmpty() && selfLoop ? Routing.loop(source, 0) : bends;
    List<Pt> path = null;
    boolean apart = source.equals(target) ? selfLoop || !bends.isEmpty() : !overlap(source, target);
    if (apart) path = find(source, target, waypoints, obstacles);
    if (path == null) path = Routing.orthogonal(source, target, bends, selfLoop, 0);
    remember(path);
    return path;
  }

  /** Records a route drawn without this router, so that later edges avoid it too. */
  public void remember(List<Pt> path) {
    for (int i = 1; i < path.size(); i++) {
      var a = path.get(i - 1);
      var b = path.get(i);
      if (a.y() == b.y() && a.x() != b.x()) {
        var s = new double[] {a.y(), Math.min(a.x(), b.x()), Math.max(a.x(), b.x())};
        horizontal.add(s);
        horizontalAt.computeIfAbsent(s[0], k -> new ArrayList<>()).add(s);
      } else if (a.x() == b.x() && a.y() != b.y()) {
        var s = new double[] {a.x(), Math.min(a.y(), b.y()), Math.max(a.y(), b.y())};
        vertical.add(s);
        verticalAt.computeIfAbsent(s[0], k -> new ArrayList<>()).add(s);
      }
    }
  }

  private static boolean overlap(Rect a, Rect b) {
    return a.x() <= b.maxX() && b.x() <= a.maxX() && a.y() <= b.maxY() && b.y() <= a.maxY();
  }

  private List<Pt> find(Rect source, Rect target, List<Pt> bends, List<Rect> obstacles) {
    var area = source.union(target);
    for (var b : bends) area = area.union(new Rect(b.x(), b.y(), 0, 0));
    var near = area.grow(WINDOW);
    var path = search(near, source, target, bends, obstacles);
    if (path != null) return path;
    var all = area;
    for (var o : obstacles) all = all.union(o);
    for (var s : horizontal) all = all.union(new Rect(s[1], s[0], s[2] - s[1], 0));
    for (var s : vertical) all = all.union(new Rect(s[0], s[1], 0, s[2] - s[1]));
    all = all.grow(2 * MARGIN + 2 * SPACING);
    if (near.contains(all)) return null;
    return search(all, source, target, bends, obstacles);
  }

  // ------------------------------------------------------------------ search

  private List<Pt> search(
      Rect window, Rect source, Rect target, List<Pt> bends, List<Rect> obstacles) {
    var hard = new ArrayList<Rect>();
    var soft = new ArrayList<Rect>();
    for (var o : obstacles) {
      if (!o.grow(MARGIN).intersects(window)) continue;
      hard.add(o);
      soft.add(o.grow(MARGIN));
    }
    for (var end : source.equals(target) ? List.of(source) : List.of(source, target)) {
      if (end.width() <= 0 || end.height() <= 0) continue;
      hard.add(end);
      soft.add(end.grow(MARGIN));
    }

    // Grid lines.
    var xs = new Coords(window.x(), window.maxX());
    var ys = new Coords(window.y(), window.maxY());
    xs.add(window.x());
    xs.add(window.maxX());
    ys.add(window.y());
    ys.add(window.maxY());
    for (var list : List.of(hard, soft))
      for (var r : list) {
        xs.add(r.x());
        xs.add(r.maxX());
        ys.add(r.y());
        ys.add(r.maxY());
      }
    for (var end : List.of(source, target)) {
      xs.add(end.x());
      xs.add(end.center().x());
      xs.add(end.maxX());
      ys.add(end.y());
      ys.add(end.center().y());
      ys.add(end.maxY());
    }
    double ox0 = Math.max(source.x(), target.x()), ox1 = Math.min(source.maxX(), target.maxX());
    if (ox1 > ox0) xs.add((ox0 + ox1) / 2);
    double oy0 = Math.max(source.y(), target.y()), oy1 = Math.min(source.maxY(), target.maxY());
    if (oy1 > oy0) ys.add((oy0 + oy1) / 2);
    for (var b : bends) {
      if (!window.contains(b)) return null;
      xs.add(b.x());
      ys.add(b.y());
    }
    for (var s : vertical)
      if (s[2] >= window.y() && s[1] <= window.maxY()) {
        xs.add(s[0]);
        xs.add(s[0] - SPACING);
        xs.add(s[0] + SPACING);
      }
    for (var s : horizontal)
      if (s[2] >= window.x() && s[1] <= window.maxX()) {
        ys.add(s[0]);
        ys.add(s[0] - SPACING);
        ys.add(s[0] + SPACING);
      }
    var g = new Grid(xs.sorted(), ys.sorted(), window, hard, soft, verticalAt, horizontalAt);
    var exact = g.astar(source, target, bends, horizontal, vertical, 1, EXACT_BUDGET);
    if (exact != g.overBudget) return exact;
    var greedy = g.astar(source, target, bends, horizontal, vertical, GREED, MAX_EXPANSIONS);
    return greedy == g.overBudget ? null : greedy;
  }

  /** Grid line positions within a range, collected unsorted. */
  private static final class Coords {
    final double lo, hi;
    double[] values = new double[64];
    int size;

    Coords(double lo, double hi) {
      this.lo = lo;
      this.hi = hi;
    }

    void add(double v) {
      if (v < lo || v > hi) return;
      if (size == values.length) values = Arrays.copyOf(values, size * 2);
      values[size++] = v;
    }

    double[] sorted() {
      var a = Arrays.copyOf(values, size);
      Arrays.sort(a);
      int n = 0;
      for (int i = 0; i < a.length; i++) if (n == 0 || a[i] != a[n - 1]) a[n++] = a[i];
      return Arrays.copyOf(a, n);
    }
  }

  /**
   * The routing grid of one search. Point (i, j) has index {@code i * ny + j}; a search state is
   * {@code ((point * 4) + heading) * legs + waypoints passed}. Everything about a step is looked up
   * when the search first takes it, so the cost follows the part of the grid explored.
   */
  private static final class Grid {
    final double[] xs, ys;
    final int nx, ny;
    final List<Rect> hard, soft;

    /** Indices into {@link #hard}/{@link #soft} by bucket of a coarse grid over the window. */
    final int[][] buckets;

    final double bx, by, cell;
    final int cols, rows;

    /** Earlier routes on each vertical (by x index) and horizontal (by y index) grid line. */
    final List<double[]>[] onX, onY;

    @SuppressWarnings("unchecked")
    Grid(
        double[] xs,
        double[] ys,
        Rect window,
        List<Rect> hard,
        List<Rect> soft,
        Map<Double, List<double[]>> verticalAt,
        Map<Double, List<double[]>> horizontalAt) {
      this.xs = xs;
      this.ys = ys;
      nx = xs.length;
      ny = ys.length;
      this.hard = hard;
      this.soft = soft;
      bx = window.x();
      by = window.y();
      cell = Math.max(64, Math.max(window.width(), window.height()) / 64);
      cols = (int) Math.ceil(window.width() / cell) + 1;
      rows = (int) Math.ceil(window.height() / cell) + 1;
      var lists = new ArrayList<List<Integer>>(cols * rows);
      for (int k = 0; k < cols * rows; k++) lists.add(null);
      for (int k = 0; k < soft.size(); k++) {
        var r = soft.get(k);
        int c0 = col(r.x()), c1 = col(r.maxX()), r0 = row(r.y()), r1 = row(r.maxY());
        for (int c = c0; c <= c1; c++)
          for (int w = r0; w <= r1; w++) {
            int b = c * rows + w;
            if (lists.get(b) == null) lists.set(b, new ArrayList<>());
            lists.get(b).add(k);
          }
      }
      buckets = new int[cols * rows][];
      for (int b = 0; b < buckets.length; b++) {
        var l = lists.get(b);
        buckets[b] = l == null ? new int[0] : l.stream().mapToInt(Integer::intValue).toArray();
      }
      onX = new List[nx];
      onY = new List[ny];
      for (int i = 0; i < nx; i++) onX[i] = verticalAt.getOrDefault(xs[i], List.of());
      for (int j = 0; j < ny; j++) onY[j] = horizontalAt.getOrDefault(ys[j], List.of());
    }

    int col(double x) {
      return Math.max(0, Math.min(cols - 1, (int) ((x - bx) / cell)));
    }

    int row(double y) {
      return Math.max(0, Math.min(rows - 1, (int) ((y - by) / cell)));
    }

    /**
     * 2 if the point is strictly inside a shape, 1 if only inside a shape's margin, else 0. Every
     * shape and margin side is a grid line, so a step's midpoint tells where the whole step runs.
     */
    int inside(double x, double y) {
      int found = 0;
      for (int k : buckets[col(x) * rows + row(y)]) {
        var s = soft.get(k);
        if (x <= s.x() || x >= s.maxX() || y <= s.y() || y >= s.maxY()) continue;
        var h = hard.get(k);
        if (x > h.x() && x < h.maxX() && y > h.y() && y < h.maxY()) return 2;
        found = 1;
      }
      return found;
    }

    /** How many earlier routes run along the line through {@code at} covering {@code mid}. */
    static int along(List<double[]> line, double mid) {
      int n = 0;
      for (var s : line) if (s[1] <= mid && mid <= s[2]) n++;
      return n;
    }

    /** True if an earlier route on this perpendicular line passes through {@code at}. */
    static boolean through(List<double[]> line, double at) {
      for (var s : line) if (s[1] <= at && at <= s[2]) return true;
      return false;
    }

    /** What {@link #astar} returns when it gives up. */
    final List<Pt> overBudget = new ArrayList<>();

    int index(Pt p) {
      int i = Arrays.binarySearch(xs, p.x()), j = Arrays.binarySearch(ys, p.y());
      return i < 0 || j < 0 ? -1 : i * ny + j;
    }

    /**
     * The cheapest route found by A* with the remaining-cost estimate scaled by {@code weight} (1
     * finds the cheapest; more searches narrower for a route at most that many times as costly), or
     * null if there is none, or {@link #overBudget} after expanding {@code budget} states.
     */
    List<Pt> astar(
        Rect source,
        Rect target,
        List<Pt> bends,
        List<double[]> horizontal,
        List<double[]> vertical,
        double weight,
        int budget) {
      int legs = bends.size() + 1;
      var waypoints = new int[bends.size()];
      for (int k = 0; k < waypoints.length; k++) {
        waypoints[k] = index(bends.get(k));
        if (waypoints[k] < 0) return null;
      }
      // Remaining length after passing k waypoints, from the k-th waypoint on.
      var rest = new double[legs];
      for (int k = legs - 2; k >= 0; k--) {
        var from = bends.get(k);
        rest[k] =
            (k + 1 < bends.size() ? manhattan(from, bends.get(k + 1)) : distance(target, from))
                + rest[k + 1];
      }
      var goals = new States();
      ports(target, true, goals);
      var starts = new States();
      ports(source, false, starts);

      var known = new States();
      var open = new Heap();
      for (int p : starts.sortedKeys()) {
        int k = advance(p, 0, waypoints);
        int heading = starts.parent(p);
        for (int d = 0; d < 4; d++) {
          if (heading != -1 && heading != d) continue;
          int s = (p * 4 + d) * legs + k;
          double c = starts.cost(p);
          if (c < known.cost(s)) {
            known.put(s, c, -1);
            open.push(c + weight * h(p, d, k, bends, target, rest), c, s);
          }
        }
      }
      double best = Double.POSITIVE_INFINITY;
      int bestState = -1, expanded = 0;
      while (open.size > 0) {
        double f = open.topF();
        if (f >= best) break;
        int s = open.pop();
        double c = known.cost(s);
        int k = s % legs, d = (s / legs) % 4, p = s / legs / 4;
        if (f > c + weight * h(p, d, k, bends, target, rest) + 1e-9) continue;
        if (++expanded > budget) return overBudget;
        int i = p / ny, j = p % ny;
        if (k == legs - 1
            && xs[i] >= target.x()
            && xs[i] <= target.maxX()
            && ys[j] >= target.y()
            && ys[j] <= target.maxY()) {
          double end = goals.cost(p);
          int heading = end < Double.POSITIVE_INFINITY ? goals.parent(p) : -2;
          if ((heading == -1 || heading == d) && c + end < best) {
            best = c + end;
            bestState = s;
          }
        }
        for (int nd = 0; nd < 4; nd++) {
          if (nd == (d + 2) % 4) continue;
          int ni = i + DI[nd], nj = j + DJ[nd];
          if (ni < 0 || nj < 0 || ni >= nx || nj >= ny) continue;
          double mx = (xs[i] + xs[ni]) / 2, my = (ys[j] + ys[nj]) / 2;
          int in = inside(mx, my);
          if (in == 2) continue;
          boolean flat = nd == RIGHT || nd == LEFT;
          double length = flat ? Math.abs(xs[ni] - xs[i]) : Math.abs(ys[nj] - ys[j]);
          double step = length * (1 + (in == 1 ? CLOSE : 0));
          step += (flat ? along(onY[j], mx) : along(onX[i], my)) * length * OVERLAP;
          if (nd != d) step += BEND;
          if (flat ? through(onX[ni], ys[nj]) : through(onY[nj], xs[ni])) step += CROSSING;
          int q = ni * ny + nj;
          int nk = advance(q, k, waypoints);
          int ns = (q * 4 + nd) * legs + nk;
          if (c + step < known.cost(ns) - 1e-9) {
            known.put(ns, c + step, s);
            open.push(c + step + weight * h(q, nd, nk, bends, target, rest), c + step, ns);
          }
        }
      }
      if (bestState < 0) return null;

      var chain = new ArrayList<Integer>();
      for (int s = bestState; s != -1; s = known.parent(s)) chain.add(s);
      Collections.reverse(chain);
      var path = new ArrayList<Pt>();
      var kept = new ArrayList<Boolean>();
      int lastK = -1;
      for (int s : chain) {
        int k = s % legs, p = s / legs / 4;
        path.add(new Pt(xs[p / ny], ys[p % ny]));
        kept.add(k != lastK);
        lastK = k;
      }
      kept.set(0, true);
      kept.set(kept.size() - 1, true);
      simplify(path, kept);
      centre(path, kept, hard, soft, horizontal, vertical);
      return List.copyOf(path);
    }

    private static int advance(int p, int k, int[] waypoints) {
      while (k < waypoints.length && waypoints[k] == p) k++;
      return k;
    }

    /**
     * A lower bound of the cost from point {@code p} heading {@code d} with {@code k} waypoints
     * passed: the Manhattan length to the next waypoint (or the target) and on through the rest,
     * plus one bend unless the next one lies straight ahead, plus the surcharge for crossing the
     * target's margin on the way in.
     */
    private double h(int p, int d, int k, List<Pt> bends, Rect target, double[] rest) {
      double x = xs[p / ny], y = ys[p % ny];
      double x0, x1, y0, y1;
      if (k < bends.size()) {
        var b = bends.get(k);
        x0 = x1 = b.x();
        y0 = y1 = b.y();
      } else {
        x0 = target.x();
        x1 = target.maxX();
        y0 = target.y();
        y1 = target.maxY();
      }
      double dx = Math.max(Math.max(x0 - x, 0), x - x1), dy = Math.max(Math.max(y0 - y, 0), y - y1);
      boolean ahead =
          switch (d) {
            case RIGHT -> dy == 0 && x1 >= x;
            case LEFT -> dy == 0 && x0 <= x;
            case DOWN -> dx == 0 && y1 >= y;
            default -> dx == 0 && y0 <= y;
          };
      // The last approach crosses the target's margin, at least its last MARGIN units.
      double close =
          k == bends.size() && target.width() > 0 && target.height() > 0
              ? CLOSE * Math.min(MARGIN, dx + dy)
              : 0;
      return dx + dy + rest[k] + close + (ahead ? 0 : BEND);
    }

    /**
     * The grid points where a route may leave ({@code arriving} false) or reach an end, each with
     * its cost and (as the parent) its heading: the middles of its sides and the other grid points
     * on them at least a {@link #MARGIN} (or a quarter of the side) from the corners, with the
     * heading of a route leaving or entering through it, or any heading (-1) at a zero-size end.
     */
    private void ports(Rect end, boolean arriving, States out) {
      if (end.width() <= 0 || end.height() <= 0) {
        int p = index(end.center());
        if (p >= 0) out.put(p, 0, -1);
        return;
      }
      var c = end.center();
      int top = Arrays.binarySearch(ys, end.y()), bottom = Arrays.binarySearch(ys, end.maxY());
      int left = Arrays.binarySearch(xs, end.x()), right = Arrays.binarySearch(xs, end.maxX());
      double insetX = Math.min(MARGIN, end.width() / 4),
          insetY = Math.min(MARGIN, end.height() / 4);
      for (int i = lowerBound(xs, end.x()); i < nx && xs[i] <= end.maxX(); i++) {
        if (Math.abs(xs[i] - c.x()) > end.width() / 2 - insetX) continue;
        double off = Math.abs(xs[i] - c.x()) / (end.width() / 2) * OFF_CENTRE;
        if (top >= 0) out.put(i * ny + top, off, arriving ? DOWN : UP);
        if (bottom >= 0) out.put(i * ny + bottom, off, arriving ? UP : DOWN);
      }
      for (int j = lowerBound(ys, end.y()); j < ny && ys[j] <= end.maxY(); j++) {
        if (Math.abs(ys[j] - c.y()) > end.height() / 2 - insetY) continue;
        double off = Math.abs(ys[j] - c.y()) / (end.height() / 2) * OFF_CENTRE;
        if (left >= 0) out.put(left * ny + j, off, arriving ? RIGHT : LEFT);
        if (right >= 0) out.put(right * ny + j, off, arriving ? LEFT : RIGHT);
      }
    }
  }

  /**
   * Search states reached so far: cost and predecessor by state, in an open-addressing table (also
   * used for an end's ports: cost and heading by grid point).
   */
  private static final class States {
    int[] keys = new int[1024];
    double[] costs = new double[1024];
    int[] parents = new int[1024];
    int size;

    States() {
      Arrays.fill(keys, -1);
    }

    private int slot(int key) {
      int mask = keys.length - 1;
      int h = (key * 0x9E3779B1) >>> 7 & mask;
      while (keys[h] != -1 && keys[h] != key) h = (h + 1) & mask;
      return h;
    }

    double cost(int key) {
      int h = slot(key);
      return keys[h] == key ? costs[h] : Double.POSITIVE_INFINITY;
    }

    int parent(int key) {
      return parents[slot(key)];
    }

    void put(int key, double cost, int parent) {
      int h = slot(key);
      if (keys[h] != key) {
        if (2 * (size + 1) > keys.length) {
          grow();
          h = slot(key);
        }
        keys[h] = key;
        size++;
      }
      costs[h] = cost;
      parents[h] = parent;
    }

    /** The keys in ascending order. */
    int[] sortedKeys() {
      var out = new int[size];
      int n = 0;
      for (int key : keys) if (key != -1) out[n++] = key;
      Arrays.sort(out);
      return out;
    }

    private void grow() {
      var oldKeys = keys;
      var oldCosts = costs;
      var oldParents = parents;
      keys = new int[oldKeys.length * 2];
      costs = new double[keys.length];
      parents = new int[keys.length];
      Arrays.fill(keys, -1);
      size = 0;
      for (int k = 0; k < oldKeys.length; k++)
        if (oldKeys[k] != -1) {
          int h = slot(oldKeys[k]);
          keys[h] = oldKeys[k];
          costs[h] = oldCosts[k];
          parents[h] = oldParents[k];
          size++;
        }
    }
  }

  /**
   * The open states by estimated total cost; among equal estimates the one with the greater cost so
   * far (the deeper) first, then the one pushed first, which keeps the search narrow and
   * deterministic.
   */
  private static final class Heap {
    double[] f = new double[256], g = new double[256];
    int[] state = new int[256];
    long[] order = new long[256];
    int size;
    long pushed;

    double topF() {
      return f[0];
    }

    void push(double fv, double gv, int s) {
      if (size == f.length) {
        f = Arrays.copyOf(f, size * 2);
        g = Arrays.copyOf(g, size * 2);
        state = Arrays.copyOf(state, size * 2);
        order = Arrays.copyOf(order, size * 2);
      }
      int i = size++;
      set(i, fv, gv, s, pushed++);
      while (i > 0) {
        int up = (i - 1) / 2;
        if (!before(i, up)) break;
        swap(i, up);
        i = up;
      }
    }

    int pop() {
      int top = state[0];
      size--;
      if (size > 0) {
        set(0, f[size], g[size], state[size], order[size]);
        int i = 0;
        while (true) {
          int l = 2 * i + 1, r = l + 1, m = i;
          if (l < size && before(l, m)) m = l;
          if (r < size && before(r, m)) m = r;
          if (m == i) break;
          swap(i, m);
          i = m;
        }
      }
      return top;
    }

    private boolean before(int a, int b) {
      if (f[a] != f[b]) return f[a] < f[b];
      if (g[a] != g[b]) return g[a] > g[b];
      return order[a] < order[b];
    }

    private void set(int i, double fv, double gv, int s, long o) {
      f[i] = fv;
      g[i] = gv;
      state[i] = s;
      order[i] = o;
    }

    private void swap(int a, int b) {
      double tf = f[a], tg = g[a];
      int ts = state[a];
      long to = order[a];
      set(a, f[b], g[b], state[b], order[b]);
      set(b, tf, tg, ts, to);
    }
  }

  static double manhattan(Pt a, Pt b) {
    return Math.abs(a.x() - b.x()) + Math.abs(a.y() - b.y());
  }

  /** Manhattan distance from a point to the nearest point of a rectangle. */
  static double distance(Rect r, Pt p) {
    double dx = Math.max(Math.max(r.x() - p.x(), 0), p.x() - r.maxX());
    double dy = Math.max(Math.max(r.y() - p.y(), 0), p.y() - r.maxY());
    return dx + dy;
  }

  /** The first index whose value is at least {@code v}. */
  static int lowerBound(double[] a, double v) {
    int lo = 0, hi = a.length;
    while (lo < hi) {
      int mid = (lo + hi) >>> 1;
      if (a[mid] < v) lo = mid + 1;
      else hi = mid;
    }
    return lo;
  }

  /** Drops corners in line with both neighbours, unless kept (an end or a bend point). */
  static void simplify(List<Pt> path, List<Boolean> kept) {
    for (int i = path.size() - 2; i >= 1; i--) {
      if (kept.get(i)) continue;
      var a = path.get(i - 1);
      var b = path.get(i);
      var c = path.get(i + 1);
      if ((a.x() == b.x() && b.x() == c.x()) || (a.y() == b.y() && b.y() == c.y())) {
        path.remove(i);
        kept.remove(i);
      }
    }
  }

  // ------------------------------------------------------------------ centring

  /**
   * Moves each segment between two free corners where the route turns the same way at both ends (a
   * Z) towards the middle of the space it may slide in: between its neighbours' far ends and the
   * nearest shapes (with their margins) beside it. The middle is tried first, then positions {@link
   * #SPACING} apart around it; the first that crosses or meets no more earlier routes than the
   * current position wins.
   */
  static void centre(
      List<Pt> path,
      List<Boolean> kept,
      List<Rect> hard,
      List<Rect> soft,
      List<double[]> horizontal,
      List<double[]> vertical) {
    for (int s = 1; s + 2 < path.size(); s++) {
      if (kept.get(s) || kept.get(s + 1)) continue;
      var a = path.get(s - 1);
      var b = path.get(s);
      var c = path.get(s + 1);
      var d = path.get(s + 2);
      boolean upright = b.x() == c.x();
      double at = upright ? b.x() : b.y();
      double before = upright ? a.x() : a.y(), after = upright ? d.x() : d.y();
      if (Math.signum(at - before) == 0 || Math.signum(at - before) != Math.signum(after - at))
        continue;
      double lo = Math.min(before, after), hi = Math.max(before, after);
      double from = upright ? Math.min(b.y(), c.y()) : Math.min(b.x(), c.x());
      double to = upright ? Math.max(b.y(), c.y()) : Math.max(b.x(), c.x());
      boolean stuck = false;
      for (var list : List.of(hard, soft))
        for (var r : list) {
          double r0 = upright ? r.y() : r.x(), r1 = upright ? r.maxY() : r.maxX();
          if (r1 <= from || r0 >= to) continue;
          double q0 = upright ? r.x() : r.y(), q1 = upright ? r.maxX() : r.maxY();
          if (q1 <= at) lo = Math.max(lo, q1);
          else if (q0 >= at) hi = Math.min(hi, q0);
          else stuck = true;
        }
      if (stuck || hi - lo <= 0) continue;
      // Only earlier routes near the area the three segments may sweep can matter.
      double ax0 = Math.min(Math.min(a.x(), d.x()), upright ? lo : Math.min(b.x(), c.x()));
      double ax1 = Math.max(Math.max(a.x(), d.x()), upright ? hi : Math.max(b.x(), c.x()));
      double ay0 = Math.min(Math.min(a.y(), d.y()), upright ? Math.min(b.y(), c.y()) : lo);
      double ay1 = Math.max(Math.max(a.y(), d.y()), upright ? Math.max(b.y(), c.y()) : hi);
      var flats = new ArrayList<double[]>();
      for (var o : horizontal)
        if (o[0] >= ay0 - SPACING && o[0] <= ay1 + SPACING && o[2] >= ax0 && o[1] <= ax1)
          flats.add(o);
      var uprights = new ArrayList<double[]>();
      for (var o : vertical)
        if (o[0] >= ax0 - SPACING && o[0] <= ax1 + SPACING && o[2] >= ay0 && o[1] <= ay1)
          uprights.add(o);
      double current = penalty(path, s, at, upright, flats, uprights);
      double middle = (lo + hi) / 2;
      for (int n = 0; ; n++) {
        double offset = (n + 1) / 2 * SPACING * (n % 2 == 0 ? 1 : -1);
        double v = middle + offset;
        if (Math.abs(offset) > (hi - lo) / 2) break;
        if (v <= lo || v >= hi) continue;
        if (v == at) break;
        if (penalty(path, s, v, upright, flats, uprights) <= current) {
          path.set(s, upright ? new Pt(v, b.y()) : new Pt(b.x(), v));
          path.set(s + 1, upright ? new Pt(v, c.y()) : new Pt(c.x(), v));
          break;
        }
      }
    }
  }

  /**
   * What segment {@code s} of {@code path} and its two neighbours would cost with segment {@code s}
   * at {@code v}: crossings of earlier routes, and length along or within half a {@link #SPACING}
   * of one.
   */
  private static double penalty(
      List<Pt> path,
      int s,
      double v,
      boolean upright,
      List<double[]> horizontal,
      List<double[]> vertical) {
    var b = path.get(s);
    var c = path.get(s + 1);
    var nb = upright ? new Pt(v, b.y()) : new Pt(b.x(), v);
    var nc = upright ? new Pt(v, c.y()) : new Pt(c.x(), v);
    double total = 0;
    var segments =
        List.of(new Pt[] {path.get(s - 1), nb}, new Pt[] {nb, nc}, new Pt[] {nc, path.get(s + 2)});
    for (var seg : segments) {
      var p = seg[0];
      var q = seg[1];
      boolean flat = p.y() == q.y();
      double line = flat ? p.y() : p.x();
      double s0 = flat ? Math.min(p.x(), q.x()) : Math.min(p.y(), q.y());
      double s1 = flat ? Math.max(p.x(), q.x()) : Math.max(p.y(), q.y());
      for (var o : flat ? vertical : horizontal)
        if (o[0] >= s0 && o[0] <= s1 && line >= o[1] && line <= o[2]) total += CROSSING;
      for (var o : flat ? horizontal : vertical)
        if (Math.abs(o[0] - line) < SPACING / 2) {
          double shared = Math.min(s1, o[2]) - Math.max(s0, o[1]);
          if (shared > 0) total += shared * OVERLAP;
        }
    }
    return total;
  }
}
