package dev.architect.diagrams;

import static dev.architect.testkit.SampleModels.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.*;
import dev.architect.testkit.*;
import java.util.*;
import org.junit.jupiter.api.*;

class DiagramSceneTest {
  static final UUID LINE_NODE = Ids.of("node:overview/LineItem");
  static final UUID PRIORITY_NODE = Ids.of("node:overview/PriorityOrder");
  static final UUID PRICED_NODE = Ids.of("node:overview/Priced");
  static final UUID LINES_EDGE = Ids.of("edge:overview/lines");
  static final UUID GENERALIZATION_EDGE = Ids.of("edge:overview/generalization");
  static final UUID REALIZATION_EDGE = Ids.of("edge:overview/realization");

  final ModelSnapshot orders = SampleModels.orders();
  final DiagramScene overview = DiagramScene.of(orders, OVERVIEW);

  @Test
  void theSceneHoldsEveryViewInPaintOrder() {
    assertEquals("Order overview", overview.diagram().name());
    assertEquals(
        List.of(ORDER_NODE, LINE_NODE, PRIORITY_NODE, PRICED_NODE),
        overview.nodes().stream().map(DiagramScene.NodeShape::id).toList(),
        "larger nodes are painted first");
    assertEquals(3, overview.edges().size());
    assertEquals(
        overview.edges().stream().map(DiagramScene.EdgeShape::id).sorted().toList(),
        overview.edges().stream().map(DiagramScene.EdgeShape::id).toList());
    assertEquals(List.of(ORDER_NODE), overview.viewsOf(ORDER));
    assertEquals(ElementKind.CLASS, overview.node(ORDER_NODE).orElseThrow().kind());
    var empty = DiagramScene.of(orders, UUID.randomUUID());
    assertNull(empty.diagram());
    assertNull(empty.extent());
  }

  @Test
  void straightEdgesEndOnTheNodeBoundariesAndManualRoutesAreKept() {
    var lines = overview.edge(LINES_EDGE).orElseThrow();
    // Order (40,40 200×140.5) to LineItem (360,40 160×80): leaves Order's right side.
    assertEquals(240, lines.path().getFirst().x(), 1e-9);
    assertEquals(360, lines.path().getLast().x(), 1e-9);
    var generalization = overview.edge(GENERALIZATION_EDGE).orElseThrow();
    assertEquals(List.of(new Pt(140, 220), new Pt(140.5, 200)), generalization.bends());
    assertEquals(4, generalization.path().size());
    assertEquals(260.25, generalization.path().getFirst().y(), 1e-9, "top of PriorityOrder");
    assertEquals(180.5, generalization.path().getLast().y(), 1e-9, "bottom of Order");

    // Moving Order alone keeps the bend points; the end point follows the node.
    var moved = overview.translated(Set.of(ORDER_NODE), 0, -20);
    var after = moved.edge(GENERALIZATION_EDGE).orElseThrow();
    assertEquals(generalization.bends(), after.bends());
    assertEquals(160.5, after.path().getLast().y(), 1e-9);
    // Moving both ends carries the bend points.
    var both = overview.translated(Set.of(ORDER_NODE, PRIORITY_NODE), 10, 0);
    assertEquals(
        List.of(new Pt(150, 220), new Pt(150.5, 200)),
        both.edge(GENERALIZATION_EDGE).orElseThrow().bends());
    var rerouted = overview.withBends(LINES_EDGE, List.of(new Pt(300, 0)));
    assertEquals(new Pt(300, 0), rerouted.edge(LINES_EDGE).orElseThrow().path().get(1));
    var resized = overview.withNodeBounds(LINE_NODE, new Rect(400, 40, 100, 80));
    assertEquals(400, resized.edge(LINES_EDGE).orElseThrow().path().getLast().x(), 1e-9);
  }

  @Test
  void parallelEdgesFanOutAndLoopsStackDeterministically() {
    var a = new Rect(0, 0, 100, 60);
    var b = new Rect(300, 0, 100, 60);
    var single = Routing.route(a, b, List.of(), false, 0, 0);
    assertEquals(List.of(new Pt(100, 30), new Pt(300, 30)), single);
    var shifted = Routing.route(a, b, List.of(), false, 8, 0);
    assertEquals(38, shifted.getFirst().y(), 1e-9);
    assertEquals(38, shifted.getLast().y(), 1e-9);

    // Two associations between Order and LineItem in opposite directions plus the sample one.
    var extra1 = UUID.fromString("00000000-0000-4000-8000-000000000001");
    var extra2 = UUID.fromString("ffffffff-0000-4000-8000-000000000001");
    var association = Ids.of("association:Order-LineItem");
    var model =
        orders
            .edit()
            .put(edge(extra1, association, ORDER_NODE, LINE_NODE))
            .put(edge(extra2, association, LINE_NODE, ORDER_NODE))
            .build();
    var scene = DiagramScene.of(model, OVERVIEW);
    // Ordered by edge ID: −16, 0 and +16 from the line between the node centers, measured from
    // the node with the smaller view ID, whatever each edge's direction.
    var sorted = new ArrayList<>(List.of(extra1, LINES_EDGE, extra2));
    Collections.sort(sorted);
    var first = ORDER_NODE.compareTo(LINE_NODE) < 0 ? ORDER_NODE : LINE_NODE;
    var c1 = scene.node(first).orElseThrow().bounds().center();
    var c2 =
        scene.node(first == ORDER_NODE ? LINE_NODE : ORDER_NODE).orElseThrow().bounds().center();
    var distances =
        sorted.stream()
            .map(id -> signedDistance(c1, c2, scene.edge(id).orElseThrow().path().getFirst()))
            .toList();
    assertEquals(-16, distances.get(0), 1e-9);
    assertEquals(0, distances.get(1), 1e-9);
    assertEquals(16, distances.get(2), 1e-9);
    assertEquals(
        scene.edge(extra2).orElseThrow().path(),
        DiagramScene.of(model, OVERVIEW).edge(extra2).orElseThrow().path(),
        "routing is deterministic");

    // A self-association is drawn as a loop over the top-right corner.
    var self =
        orders
            .edit()
            .put(
                new Association(
                    Ids.of("association:self"),
                    ORDERING,
                    "",
                    List.of(
                        new AssociationEnd(
                            Ids.of("e1"), ORDER, "", Multiplicity.ONE, Aggregation.NONE, false),
                        new AssociationEnd(
                            Ids.of("e2"), ORDER, "", Multiplicity.ONE, Aggregation.NONE, false)),
                    "",
                    Extensions.NONE))
            .put(edge(Ids.of("edge:self"), Ids.of("association:self"), ORDER_NODE, ORDER_NODE))
            .build();
    var loop = DiagramScene.of(self, OVERVIEW).edge(Ids.of("edge:self")).orElseThrow().path();
    assertEquals(5, loop.size());
    assertTrue(loop.get(1).y() < 40 && loop.get(2).x() > 240);
  }

  @Test
  void endLabelsClearTheNodeAndSitOnBothSidesOfTheLine() {
    // A line leaving a node to the right at (100, 50).
    var right = Routing.endLabels(List.of("lines", "0..*"), new Pt(100, 50), new Pt(300, 50));
    assertEquals("lines", right.get(0).text());
    var name = right.get(0).baseline();
    var multiplicity = right.get(1).baseline();
    assertTrue(name.x() - Notation.textWidth("lines") / 2 > 100, "clear of the node");
    assertTrue(multiplicity.x() - Notation.textWidth("0..*") / 2 > 100);
    assertTrue(name.y() < 50 && multiplicity.y() - 12 > 50, "name above, multiplicity below");
    // A line leaving downwards: the texts go left and right of it.
    var down = Routing.endLabels(List.of("order", "1"), new Pt(100, 50), new Pt(100, 300));
    assertTrue(down.get(0).baseline().y() - 12 > 50, "below the node");
    var sides =
        List.of(
            down.get(0).baseline().x() - Notation.textWidth("order") / 2,
            down.get(1).baseline().x() + Notation.textWidth("1") / 2);
    assertTrue(sides.get(0) > 100 && sides.get(1) < 100, sides.toString());
    assertEquals(1, Routing.endLabels(List.of("1"), new Pt(0, 0), new Pt(0, 0)).size());
    // Exports include the labels: the extent covers every label box.
    var lines = overview.edge(LINES_EDGE).orElseThrow();
    for (var label :
        Routing.endLabels(
            lines.notation().targetLabels(),
            lines.path().getLast(),
            lines.path().get(lines.path().size() - 2)))
      assertTrue(overview.extent().contains(label.baseline()));
  }

  /** Distance of {@code p} from the line a→b, positive on the left of the direction. */
  static double signedDistance(Pt a, Pt b, Pt p) {
    double dx = b.x() - a.x(), dy = b.y() - a.y();
    return ((p.y() - a.y()) * dx - (p.x() - a.x()) * dy) / Math.hypot(dx, dy);
  }

  static DiagramEdge edge(UUID id, UUID relationship, UUID source, UUID target) {
    return new DiagramEdge(
        id, OVERVIEW, relationship, source, target, List.of(), Style.DEFAULT, Extensions.NONE);
  }

  @Test
  void hitTestingPrefersTheTopmostItemAndMarqueeSelectsContainedViews() {
    assertEquals(Optional.of(ORDER_NODE), overview.hit(new Pt(100, 100), 4));
    var middle = Routing.midpoint(overview.edge(LINES_EDGE).orElseThrow().path());
    assertEquals(Optional.of(LINES_EDGE), overview.hit(middle.plus(0, 3), 4));
    assertEquals(Optional.empty(), overview.hit(new Pt(300, 300), 4));
    assertEquals(Optional.of(GENERALIZATION_EDGE), overview.hit(new Pt(141, 230), 4));
    var marquee = overview.within(new Rect(30, 30, 500, 160));
    assertEquals(Set.of(ORDER_NODE, LINE_NODE, LINES_EDGE), Set.copyOf(marquee));
    assertEquals(LINES_EDGE, marquee.getLast(), "nodes come first");
    var extent = overview.extent();
    assertTrue(extent.contains(new Rect(-120.5, 40, 640.5, 280.25)));
  }
}
