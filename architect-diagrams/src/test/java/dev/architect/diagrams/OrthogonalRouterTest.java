package dev.architect.diagrams;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Right-angle routing around shapes: routes avoid obstacles, keep apart from and cross earlier
 * routes as little as possible, pass through bend points, and are deterministic.
 */
class OrthogonalRouterTest {
  final Rect a = new Rect(0, 0, 100, 60);
  final Rect b = new Rect(300, 0, 100, 60);

  @Test
  void aClearLineBetweenLevelShapesIsStraight() {
    var path = new OrthogonalRouter().route(a, b, List.of(), false, List.of());
    assertEquals(List.of(new Pt(100, 30), new Pt(300, 30)), path);
  }

  @Test
  void routesGoAroundShapesInTheWayWithClearance() {
    var wall = new Rect(180, -40, 40, 140);
    var path = new OrthogonalRouter().route(a, b, List.of(), false, List.of(wall));
    assertOrthogonal(path);
    assertFalse(crosses(path, wall), "does not run through the wall: " + path);
    assertFalse(crosses(path, wall.grow(OrthogonalRouter.MARGIN - 1)), "keeps clearance: " + path);
    assertTrue(onBoundary(a, path.getFirst()) && onBoundary(b, path.getLast()), path.toString());
    assertEquals(4, path.size(), "over the wall with two bends: " + path);
  }

  @Test
  void shapesThatAreNotLevelAreJoinedByAnL() {
    var low = new Rect(300, 200, 100, 60);
    var path = new OrthogonalRouter().route(a, low, List.of(), false, List.of());
    assertEquals(List.of(new Pt(100, 30), new Pt(350, 30), new Pt(350, 200)), path);
  }

  @Test
  void aZTurnsHalfWayBetweenTheShapes() {
    var low = new Rect(300, 200, 100, 60);
    // Shapes above low and at the other corner of an L leave a Z, whose middle segment is centred
    // in the free space: between a's margin (112) and the blocker's (248).
    var corners = List.of(new Rect(260, -20, 180, 150), new Rect(20, 200, 60, 60));
    var path = new OrthogonalRouter().route(a, low, List.of(), false, corners);
    assertEquals(
        List.of(new Pt(100, 30), new Pt(180, 30), new Pt(180, 230), new Pt(300, 230)), path);
  }

  @Test
  void parallelRoutesKeepApart() {
    var router = new OrthogonalRouter();
    var first = router.route(a, b, List.of(), false, List.of());
    var second = router.route(a, b, List.of(), false, List.of());
    assertOrthogonal(second);
    assertNotEquals(first, second);
    assertEquals(OrthogonalRouter.SPACING, Math.abs(second.getFirst().y() - 30), 1e-9);
    assertEquals(2, second.size(), "still straight");
  }

  @Test
  void laterRoutesAvoidCrossingEarlierOnesWhenThereIsAWayAround() {
    var router = new OrthogonalRouter();
    // A vertical route right of a, from above to below.
    router.remember(List.of(new Pt(200, -200), new Pt(200, 160)));
    var c = new Rect(0, 200, 100, 60);
    // From a down to c: going straight down never meets the earlier route.
    var path = router.route(a, c, List.of(), false, List.of());
    assertEquals(0, crossings(path, List.of(new Pt(200, -200), new Pt(200, 160))));
  }

  @Test
  void bendPointsStayOnTheRoute() {
    var bend = new Pt(200, 150);
    var path = new OrthogonalRouter().route(a, b, List.of(bend), false, List.of());
    assertOrthogonal(path);
    assertTrue(path.contains(bend), "passes through the bend: " + path);
  }

  @Test
  void bendPointsAreVisitedInOrderAroundObstacles() {
    var wall = new Rect(180, -100, 40, 220);
    var bends = List.of(new Pt(150, 200), new Pt(250, 200));
    var path = new OrthogonalRouter().route(a, b, bends, false, List.of(wall));
    assertOrthogonal(path);
    assertTrue(path.indexOf(bends.get(0)) < path.indexOf(bends.get(1)), path.toString());
    assertFalse(crosses(path, wall), path.toString());
  }

  @Test
  void selfLoopsGoOverTheTopRightCorner() {
    var path = new OrthogonalRouter().route(a, a, List.of(), true, List.of());
    assertOrthogonal(path);
    for (var p : Routing.loop(a, 0)) assertTrue(path.contains(p), path.toString());
  }

  @Test
  void enclosedEndsFallBackToTheDirectRoute() {
    var box = new Rect(-20, -20, 140, 100);
    var walls =
        List.of(
            new Rect(-20, -20, 140, 10),
            new Rect(-20, 70, 140, 10),
            new Rect(-20, -20, 10, 100),
            new Rect(110, -20, 10, 100));
    assertTrue(box.contains(a));
    var path = new OrthogonalRouter().route(a, b, List.of(), false, walls);
    assertEquals(Routing.orthogonal(a, b, List.of(), false, 0), path);
  }

  @Test
  void nestedEndsUseTheDirectRoute() {
    var outer = new Rect(-50, -50, 300, 300);
    assertEquals(
        Routing.orthogonal(outer, a, List.of(), false, 0),
        new OrthogonalRouter().route(outer, a, List.of(), false, List.of()));
  }

  @Test
  void zeroSizeEndsArePoints() {
    var point = new Rect(200, 200, 0, 0);
    var path = new OrthogonalRouter().route(a, point, List.of(), false, List.of());
    assertOrthogonal(path);
    assertEquals(new Pt(200, 200), path.getLast());
  }

  @Test
  void routingIsDeterministic() {
    var obstacles = List.of(new Rect(150, -30, 50, 50), new Rect(220, 40, 40, 60));
    var c = new Rect(150, 200, 80, 40);
    var once = new ArrayList<List<Pt>>();
    var twice = new ArrayList<List<Pt>>();
    for (var out : List.of(once, twice)) {
      var router = new OrthogonalRouter();
      out.add(router.route(a, b, List.of(), false, obstacles));
      out.add(router.route(a, c, List.of(), false, obstacles));
      out.add(router.route(c, b, List.of(), false, obstacles));
    }
    assertEquals(once, twice);
  }

  @Test
  void aGridOfShapesRoutesQuickly() {
    var shapes = new ArrayList<Rect>();
    for (int i = 0; i < 20; i++)
      for (int j = 0; j < 10; j++) shapes.add(new Rect(i * 200, j * 150, 120, 80));
    var router = new OrthogonalRouter();
    long start = System.nanoTime();
    int routed = 0;
    for (int i = 0; i < shapes.size(); i++) {
      for (int step : new int[] {1, 10}) {
        if (i + step >= shapes.size() || routed >= 300) continue;
        var s = shapes.get(i);
        var t = shapes.get(i + step);
        var obstacles = new ArrayList<>(shapes);
        obstacles.remove(s);
        obstacles.remove(t);
        var path = router.route(s, t, List.of(), false, obstacles);
        assertOrthogonal(path);
        for (var o : obstacles) assertFalse(crosses(path, o), path + " through " + o);
        routed++;
      }
    }
    long ms = (System.nanoTime() - start) / 1_000_000;
    assertTrue(ms < 2000, "300 routes among 200 shapes took " + ms + " ms");
  }

  static boolean onBoundary(Rect r, Pt p) {
    return r.contains(p)
        && (p.x() == r.x() || p.x() == r.maxX() || p.y() == r.y() || p.y() == r.maxY());
  }

  static void assertOrthogonal(List<Pt> path) {
    for (int i = 1; i < path.size(); i++) {
      var p = path.get(i - 1);
      var q = path.get(i);
      assertTrue(p.x() == q.x() || p.y() == q.y(), "segment " + p + "-" + q + " of " + path);
    }
  }

  /** True if any segment of the path runs through the interior of r. */
  static boolean crosses(List<Pt> path, Rect r) {
    for (int i = 1; i < path.size(); i++) {
      var p = path.get(i - 1);
      var q = path.get(i);
      double x0 = Math.min(p.x(), q.x()), x1 = Math.max(p.x(), q.x());
      double y0 = Math.min(p.y(), q.y()), y1 = Math.max(p.y(), q.y());
      if (x1 > r.x() && x0 < r.maxX() && y1 > r.y() && y0 < r.maxY()) return true;
    }
    return false;
  }

  static int crossings(List<Pt> path, List<Pt> other) {
    int n = 0;
    for (int i = 1; i < path.size(); i++)
      for (int j = 1; j < other.size(); j++) {
        var p = path.get(i - 1);
        var q = path.get(i);
        var u = other.get(j - 1);
        var v = other.get(j);
        if (p.y() == q.y() && u.x() == v.x()) {
          if (between(u.x(), p.x(), q.x()) && between(p.y(), u.y(), v.y())) n++;
        } else if (p.x() == q.x() && u.y() == v.y()) {
          if (between(p.x(), u.x(), v.x()) && between(u.y(), p.y(), q.y())) n++;
        }
      }
    return n;
  }

  private static boolean between(double v, double a, double b) {
    return v >= Math.min(a, b) && v <= Math.max(a, b);
  }
}
