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
}
