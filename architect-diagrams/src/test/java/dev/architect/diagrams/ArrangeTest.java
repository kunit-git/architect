package dev.architect.diagrams;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.diagrams.Arrange.Alignment;
import java.util.*;
import org.junit.jupiter.api.*;

class ArrangeTest {
  static final UUID A = UUID.fromString("00000000-0000-4000-8000-00000000000a");
  static final UUID B = UUID.fromString("00000000-0000-4000-8000-00000000000b");
  static final UUID C = UUID.fromString("00000000-0000-4000-8000-00000000000c");

  @Test
  void snappingMovesTheLeadShapeOntoTheGridAndKeepsGroupsTogether() {
    assertEquals(40, Arrange.snap(36));
    assertEquals(-120, Arrange.snap(-120.5));
    var offset = Arrange.snapOffset(new Rect(40.5, 13, 100, 60), 22, 0);
    assertEquals(new Pt(19.5, -3), offset);
  }

  @Test
  void alignmentUsesTheSelectionsBoundingBoxAndReturnsOnlyMovedShapes() {
    var nodes =
        Map.of(
            A, new Rect(10, 10, 100, 50),
            B, new Rect(200, 40, 60, 80),
            C, new Rect(50, 300, 100, 50));
    assertEquals(
        Map.of(B, new Rect(10, 40, 60, 80), C, new Rect(10, 300, 100, 50)),
        Arrange.align(nodes, Alignment.LEFT));
    assertEquals(
        Map.of(A, new Rect(160, 10, 100, 50), C, new Rect(160, 300, 100, 50)),
        Arrange.align(nodes, Alignment.RIGHT));
    assertEquals(
        Map.of(B, new Rect(200, 10, 60, 80), C, new Rect(50, 10, 100, 50)),
        Arrange.align(nodes, Alignment.TOP));
    assertEquals(
        Map.of(A, new Rect(10, 300, 100, 50), B, new Rect(200, 270, 60, 80)),
        Arrange.align(nodes, Alignment.BOTTOM));
    var center = Arrange.align(nodes, Alignment.CENTER);
    for (var r : center.values()) assertEquals(135, r.center().x(), 1e-9);
    var middle = Arrange.align(nodes, Alignment.MIDDLE);
    for (var r : middle.values()) assertEquals(180, r.center().y(), 1e-9);
    assertTrue(Arrange.align(Map.of(A, new Rect(0, 0, 1, 1)), Alignment.LEFT).isEmpty());
  }

  @Test
  void distributionKeepsOuterShapesAndEqualizesGapsForDifferentSizes() {
    var nodes =
        Map.of(
            A, new Rect(0, 0, 20, 10), B, new Rect(30, 25, 40, 20), C, new Rect(120, 100, 10, 30));
    assertEquals(Map.of(B, new Rect(50, 25, 40, 20)), Arrange.distribute(nodes, true));
    assertEquals(Map.of(B, new Rect(30, 45, 40, 20)), Arrange.distribute(nodes, false));
    assertTrue(Arrange.distribute(Map.of(A, nodes.get(A), B, nodes.get(B)), true).isEmpty());
  }

  @Test
  void freePositionsAvoidExistingShapes() {
    var size = new Rect(0, 0, 100, 60);
    assertEquals(new Pt(40, 40), Arrange.freePosition(new Pt(43, 38), size, List.of()));
    var occupied = List.of(new Rect(40, 40, 100, 60));
    var free = Arrange.freePosition(new Pt(40, 40), size, occupied);
    var placed = new Rect(free.x(), free.y(), 100, 60);
    assertFalse(placed.intersects(occupied.getFirst()));
    assertEquals(new Pt(180, 40), free);
    assertEquals(free, Arrange.freePosition(new Pt(40, 40), size, occupied));
  }
}
