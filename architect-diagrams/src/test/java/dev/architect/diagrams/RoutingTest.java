package dev.architect.diagrams;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Edge geometry independent of any notation (ported from the format-1 {@code DiagramSceneTest}; the
 * profile scene's use of it is covered by {@code ProfileSceneTest}): straight edges end on the node
 * boundaries, manual bends are kept, parallel edges fan out, and self-loops stack.
 */
class RoutingTest {
  final Rect a = new Rect(0, 0, 100, 60);
  final Rect b = new Rect(300, 0, 100, 60);

  @Test
  void straightEdgesEndOnTheNodeBoundariesAndManualRoutesAreKept() {
    assertEquals(
        List.of(new Pt(100, 30), new Pt(300, 30)), Routing.route(a, b, List.of(), false, 0, 0));
    var bends = List.of(new Pt(200, 200));
    var routed = Routing.route(a, b, bends, false, 0, 0);
    assertEquals(3, routed.size());
    assertEquals(bends.getFirst(), routed.get(1), "the bend point is the user's route");
    assertEquals(60, routed.getFirst().y(), 1e-9, "leaves the bottom of a towards the bend");
    assertEquals(60, routed.getLast().y(), 1e-9, "enters the bottom of b from the bend");
    var moved = Routing.route(new Rect(0, 300, 100, 60), b, bends, false, 0, 0);
    assertEquals(bends.getFirst(), moved.get(1), "moving an end keeps the bends");
    assertEquals(300, moved.getFirst().y(), 1e-9, "the end point follows the node");
  }

  @Test
  void parallelEdgesFanOutAndLoopsStackDeterministically() {
    var shifted = Routing.route(a, b, List.of(), false, 8, 0);
    assertEquals(38, shifted.getFirst().y(), 1e-9);
    assertEquals(38, shifted.getLast().y(), 1e-9);
    assertEquals(shifted, Routing.route(a, b, List.of(), false, 8, 0), "deterministic");
    var first = Routing.route(a, a, List.of(), true, 0, 0);
    var second = Routing.route(a, a, List.of(), true, 0, 1);
    assertEquals(5, first.size());
    assertTrue(first.get(1).y() < 0 && first.get(2).x() > 100, "over the top-right corner");
    assertTrue(second.get(1).y() < first.get(1).y(), "the next loop is further out");
  }

  @Test
  void nestedNodesConnectFromTheEnclosingBoundary() {
    var outer = new Rect(0, 0, 400, 300);
    var inner = new Rect(100, 100, 100, 60);
    var path = Routing.route(outer, inner, List.of(), false, 0, 0);
    assertEquals(2, path.size());
    var start = path.getFirst();
    var end = path.getLast();
    assertTrue(
        start.x() == 0 || start.x() == 400 || start.y() == 0 || start.y() == 300,
        "starts on the enclosing boundary: " + path);
    assertTrue(
        end.x() == 100 || end.x() == 200 || end.y() == 100 || end.y() == 160,
        "ends on the inner boundary: " + path);
    assertEquals(path.reversed(), Routing.route(inner, outer, List.of(), false, 0, 0));
  }

  // ------------------------------------------------------------------ right-angle connectors

  static void assertRightAngled(List<Pt> path) {
    assertTrue(path.size() >= 2, "a route has two ends: " + path);
    for (int i = 1; i < path.size(); i++) {
      var p = path.get(i - 1);
      var q = path.get(i);
      assertTrue(p.x() == q.x() || p.y() == q.y(), "segment " + p + " to " + q + " in " + path);
    }
  }

  static boolean onBoundary(Rect r, Pt p) {
    boolean inX = p.x() >= r.x() && p.x() <= r.maxX(), inY = p.y() >= r.y() && p.y() <= r.maxY();
    return (inY && (p.x() == r.x() || p.x() == r.maxX()))
        || (inX && (p.y() == r.y() || p.y() == r.maxY()));
  }

  @Test
  void levelNodesAreJoinedByOneStraightSegment() {
    assertEquals(
        List.of(new Pt(100, 30), new Pt(300, 30)), Routing.orthogonal(a, b, List.of(), false, 0));
    var below = new Rect(40, 200, 100, 60);
    assertEquals(
        List.of(new Pt(70, 60), new Pt(70, 200)),
        Routing.orthogonal(a, below, List.of(), false, 0),
        "a vertical segment in the middle of the overlapping x-range");
  }

  @Test
  void diagonalNodesAreJoinedByAZShape() {
    var far = new Rect(300, 200, 100, 60);
    assertEquals(
        List.of(new Pt(100, 30), new Pt(200, 30), new Pt(200, 230), new Pt(300, 230)),
        Routing.orthogonal(a, far, List.of(), false, 0));
    var tall = new Rect(120, 400, 100, 60);
    var vertical = Routing.orthogonal(a, tall, List.of(), false, 0);
    assertRightAngled(vertical);
    assertEquals(4, vertical.size());
    assertEquals(60, vertical.getFirst().y(), "leaves the bottom when further down than across");
    assertEquals(400, vertical.getLast().y());
  }

  @Test
  void bendsAreKeptAndJoinedByRightAngles() {
    var bends = List.of(new Pt(200, 200), new Pt(250, 120));
    var path = Routing.orthogonal(a, b, bends, false, 0);
    assertRightAngled(path);
    assertTrue(path.containsAll(bends), "passes through every bend: " + path);
    assertTrue(path.indexOf(bends.get(0)) < path.indexOf(bends.get(1)));
    assertTrue(onBoundary(a, path.getFirst()), path.toString());
    assertTrue(onBoundary(b, path.getLast()), path.toString());
  }

  @Test
  void aRouteThroughABendBelowTwoNodesNeverDoublesBack() {
    var bend = new Pt(200, 200);
    var path = Routing.orthogonal(a, b, List.of(bend), false, 0);
    assertRightAngled(path);
    for (int i = 2; i < path.size(); i++) {
      var p = path.get(i - 2);
      var q = path.get(i - 1);
      var r = path.get(i);
      double dot = (q.x() - p.x()) * (r.x() - q.x()) + (q.y() - p.y()) * (r.y() - q.y());
      assertTrue(dot >= 0, "turns back at " + q + " in " + path);
    }
    // Leaving a's facing side towards the bend would run back up the same segment.
    assertEquals(
        List.of(new Pt(50, 60), new Pt(50, 200), bend, new Pt(200, 30), new Pt(300, 30)), path);
  }

  @Test
  void aCollinearBendIsNeverDropped() {
    var bend = new Pt(200, 30);
    assertEquals(
        List.of(new Pt(100, 30), bend, new Pt(300, 30)),
        Routing.orthogonal(a, b, List.of(bend), false, 0));
  }

  @Test
  void selfLoopsAndAnchorsOnLinesAreRightAngled() {
    var loop = Routing.orthogonal(a, a, List.of(), true, 0);
    assertRightAngled(loop);
    assertTrue(onBoundary(a, loop.getFirst()) && onBoundary(a, loop.getLast()), loop.toString());
    var anchor = new Rect(200, 300, 0, 0);
    assertRightAngled(Routing.orthogonal(a, anchor, List.of(), false, 0));
    assertRightAngled(Routing.orthogonal(anchor, b, List.of(new Pt(250, 250)), false, 0));
  }

  @Test
  void aBendAddedOnARouteGoesAfterTheBendsBeforeIt() {
    var bends = List.of(new Pt(200, 200), new Pt(250, 120));
    var path = Routing.orthogonal(a, b, bends, false, 0);
    assertEquals(0, Routing.bendIndex(path, bends, 0));
    assertEquals(1, Routing.bendIndex(path, bends, path.indexOf(bends.get(0))));
    assertEquals(2, Routing.bendIndex(path, bends, path.size() - 2));
    var straight = Routing.route(a, b, bends, false, 0, 0);
    for (int segment = 0; segment < straight.size() - 1; segment++)
      assertEquals(segment, Routing.bendIndex(straight, bends, segment));
  }

  /** No zero-length segment, and no two segments running along each other. */
  static void assertClean(List<Pt> path) {
    for (int i = 1; i < path.size(); i++)
      assertNotEquals(path.get(i - 1), path.get(i), "a zero-length segment in " + path);
    for (int i = 1; i < path.size(); i++)
      for (int j = i + 1; j < path.size(); j++) {
        var a = path.get(i - 1);
        var b = path.get(i);
        var c = path.get(j - 1);
        var d = path.get(j);
        boolean sameRow = a.y() == b.y() && c.y() == d.y() && a.y() == c.y();
        boolean sameColumn = a.x() == b.x() && c.x() == d.x() && a.x() == c.x();
        double shared =
            sameRow
                ? Math.min(Math.max(a.x(), b.x()), Math.max(c.x(), d.x()))
                    - Math.max(Math.min(a.x(), b.x()), Math.min(c.x(), d.x()))
                : sameColumn
                    ? Math.min(Math.max(a.y(), b.y()), Math.max(c.y(), d.y()))
                        - Math.max(Math.min(a.y(), b.y()), Math.min(c.y(), d.y()))
                    : 0;
        assertFalse(shared > 0, "segments " + i + " and " + j + " overlap in " + path);
      }
  }

  @Test
  void aSelfLoopWithABendLevelWithItsSideStaysALoop() {
    var bend = new Pt(160, 20);
    var path = Routing.orthogonal(a, a, List.of(bend), true, 0);
    assertRightAngled(path);
    assertClean(path);
    assertTrue(path.contains(bend), path.toString());
    assertNotEquals(path.getFirst(), path.getLast(), "the ends leave the node apart");
    assertTrue(onBoundary(a, path.getFirst()) && onBoundary(a, path.getLast()), path.toString());
  }

  @Test
  void aBendOnABoundaryIsDrawnAsTheEndPointWithoutAZeroLengthSegment() {
    var onTarget = new Pt(300, 30);
    var path = Routing.orthogonal(a, b, List.of(new Pt(200, 100), onTarget), false, 0);
    assertRightAngled(path);
    assertClean(path);
    assertEquals(onTarget, path.getLast());
    assertEquals(path.get(path.size() - 2), Routing.approach(path, false));
    // A straight route keeps the bend beside the equal end point; its direction skips it.
    var straight = Routing.route(a, b, List.of(onTarget), false, 0, 0);
    assertEquals(List.of(new Pt(100, 30), onTarget, onTarget), straight);
    assertEquals(new Pt(100, 30), Routing.approach(straight, false), "the nearest distinct point");
  }

  @Test
  void nestedAndOverlappingNodesAreJoinedByRightAngles() {
    var outer = new Rect(0, 0, 400, 300);
    var inner = new Rect(50, 50, 100, 60);
    var path = Routing.orthogonal(outer, inner, List.of(), false, 0);
    assertEquals(List.of(new Pt(0, 80), new Pt(50, 80)), path, "across the narrowest gap");
    assertEquals(path.reversed(), Routing.orthogonal(inner, outer, List.of(), false, 0));
    var concentric = Routing.orthogonal(outer, new Rect(50, 50, 300, 200), List.of(), false, 0);
    assertEquals(List.of(new Pt(400, 150), new Pt(350, 150)), concentric, "ties use the right");
    var overlapping = Routing.orthogonal(a, new Rect(50, 30, 100, 60), List.of(), false, 0);
    assertRightAngled(overlapping);
  }
}
