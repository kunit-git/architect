package dev.architect.commands;

import static dev.architect.testkit.SampleModels.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.*;
import dev.architect.storage.*;
import dev.architect.testkit.*;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

class DiagramCommandsTest {
  static final UUID LINE_NODE = Ids.of("node:overview/LineItem");
  static final UUID PRIORITY_NODE = Ids.of("node:overview/PriorityOrder");
  static final UUID PRICED_NODE = Ids.of("node:overview/Priced");
  static final UUID CUSTOMER_ORDER_NODE = Ids.of("node:customer/Order");
  static final UUID LINES_EDGE = Ids.of("edge:overview/lines");
  static final UUID GENERALIZATION_EDGE = Ids.of("edge:overview/generalization");
  static final UUID REALIZATION_EDGE = Ids.of("edge:overview/realization");
  static final UUID GENERALIZATION_ID = Ids.of("generalization:PriorityOrder->Order");
  static final UUID ASSOCIATION_ID = Ids.of("association:Order-LineItem");
  static final UUID DEPENDENCY_ID = Ids.of("dependency:Order->Customer");

  @TempDir Path temp;
  ModelEditor editor;

  @BeforeEach
  void setUp() {
    editor = new ModelEditor(SampleModels.orders(), Ids.seeded(4), 100);
  }

  ModelSnapshot snapshot() {
    return editor.state().snapshot();
  }

  String rejection(Command... commands) {
    var before = editor.state();
    var e = assertThrows(CommandException.class, () -> editor.execute("test", List.of(commands)));
    assertSame(before, editor.state(), "a rejected transaction must not change the state");
    return e.code();
  }

  static BigDecimal d(String value) {
    return Geometry.of(value);
  }

  @Test
  void nodesShowExistingElementsAndAnElementCanAppearSeveralTimes() {
    var elementsBefore = snapshot().elements();
    var result =
        editor.execute(new AddNode(null, OVERVIEW, CUSTOMER, Bounds.of(400, 300, 160, 80.5)));
    var nodeId = result.created().getFirst();
    var node = snapshot().nodes().get(nodeId);
    assertEquals(new Bounds(d("400"), d("300"), d("160"), d("80.5")), node.bounds());
    assertEquals(Style.DEFAULT, node.style());
    assertEquals(elementsBefore, snapshot().elements(), "adding a view never touches elements");
    assertEquals(1, result.delta().size());

    // A second view of Order on the same diagram is a separate record.
    var second = editor.execute(new AddNode(null, OVERVIEW, ORDER, Bounds.of(600, 40, 200, 140)));
    assertEquals(
        2,
        editor.state().index().views(ORDER).stream()
            .filter(
                id ->
                    snapshot().nodes().containsKey(id)
                        && snapshot().nodes().get(id).diagramId().equals(OVERVIEW))
            .count());
    assertNotEquals(ORDER_NODE, second.created().getFirst());

    assertEquals("NOT_FOUND", rejection(new AddNode(null, UUID.randomUUID(), ORDER, b())));
    assertEquals("NOT_FOUND", rejection(new AddNode(null, OVERVIEW, UUID.randomUUID(), b())));
    assertEquals("INVALID_VIEW_KIND", rejection(new AddNode(null, OVERVIEW, ORDER_NUMBER, b())));
    assertEquals("INVALID_VIEW_KIND", rejection(new AddNode(null, OVERVIEW, ASSOCIATION_ID, b())));
    assertEquals("DUPLICATE_ID", rejection(new AddNode(ORDER, OVERVIEW, CUSTOMER, b())));
    assertThrows(IllegalArgumentException.class, () -> Bounds.of(0, 0, 0, 10));
  }

  static Bounds b() {
    return Bounds.of(0, 0, 100, 50);
  }

  @Test
  void edgesConnectNodesShowingTheRelationshipEndsInItsDirection() {
    // The customer view shows Order; add PriorityOrder and the generalization between them.
    var add =
        editor.execute(
            "Add",
            List.of(
                new AddNode(
                    Ids.of("n:prio"), CUSTOMER_VIEW, PRIORITY_ORDER, Bounds.of(0, 200, 160, 60)),
                new AddEdge(
                    null,
                    CUSTOMER_VIEW,
                    GENERALIZATION_ID,
                    Ids.of("n:prio"),
                    CUSTOMER_ORDER_NODE,
                    List.of(Point.of(80, 150)))));
    var edgeId = add.created().get(1);
    var edge = snapshot().edges().get(edgeId);
    assertEquals(List.of(Point.of(80, 150)), edge.points());
    assertEquals(1, editor.history().size(), "node and edge are one undoable transaction");

    // Reversed generalization, other diagram's node, non-relationship, wrong ends.
    assertEquals(
        "EDGE_ENDPOINT_MISMATCH",
        rejection(
            new AddEdge(
                null,
                CUSTOMER_VIEW,
                GENERALIZATION_ID,
                CUSTOMER_ORDER_NODE,
                Ids.of("n:prio"),
                List.of())));
    assertEquals(
        "EDGE_ENDPOINT_MISSING",
        rejection(
            new AddEdge(
                null,
                CUSTOMER_VIEW,
                GENERALIZATION_ID,
                PRIORITY_NODE,
                CUSTOMER_ORDER_NODE,
                List.of())));
    assertEquals(
        "INVALID_VIEW_KIND",
        rejection(
            new AddEdge(
                null, CUSTOMER_VIEW, ORDER, Ids.of("n:prio"), CUSTOMER_ORDER_NODE, List.of())));
    assertEquals(
        "EDGE_ENDPOINT_MISMATCH",
        rejection(new AddEdge(null, OVERVIEW, DEPENDENCY_ID, ORDER_NODE, LINE_NODE, List.of())));
    // Associations may be drawn in either direction.
    editor.execute(new AddEdge(null, OVERVIEW, ASSOCIATION_ID, LINE_NODE, ORDER_NODE, List.of()));
  }

  @Test
  void movingNodesRewritesOnlyTheirRecordsAndRoutesBetweenThem() {
    var before = snapshot();
    var result = editor.execute(MoveViews.of(Set.of(ORDER_NODE), 10, -5.5));
    var moved = snapshot().nodes().get(ORDER_NODE);
    assertEquals(new Bounds(d("50"), d("34.5"), d("200"), d("140.5")), moved.bounds());
    // The generalization's manual bend points stay where the user put them.
    assertEquals(
        before.edges().get(GENERALIZATION_EDGE), snapshot().edges().get(GENERALIZATION_EDGE));
    assertEquals(Set.of(ORDER_NODE), result.delta().changedIds());
    assertEquals("Move shape", result.transaction().label());

    // Moving both ends of an edge carries its bend points along.
    var both = editor.execute(MoveViews.of(Set.of(ORDER_NODE, PRIORITY_NODE), -10, 5.5));
    assertEquals(Set.of(ORDER_NODE, PRIORITY_NODE, GENERALIZATION_EDGE), both.delta().changedIds());
    assertEquals(
        List.of(Point.of(130, 225.5), Point.of(130.5, 205.5)),
        snapshot().edges().get(GENERALIZATION_EDGE).points());
    // Straight edges between moved nodes have nothing to rewrite.
    assertEquals(before.edges().get(REALIZATION_EDGE), snapshot().edges().get(REALIZATION_EDGE));

    // A listed edge moves its own bend points.
    var edgeOnly = editor.execute(MoveViews.of(Set.of(GENERALIZATION_EDGE), 1, 1));
    assertEquals(Set.of(GENERALIZATION_EDGE), edgeOnly.delta().changedIds());

    var zero = editor.execute(MoveViews.of(Set.of(ORDER_NODE), 0, 0));
    assertFalse(zero.changed(), "a zero move is no transaction");
    assertEquals("NOT_FOUND", rejection(MoveViews.of(Set.of(ORDER), 1, 1)));
    assertEquals("INVALID_VALUE", rejection(MoveViews.of(Set.of(ORDER_NODE), 999_990, 0)));
  }

  @Test
  void oneGestureIsOneUndoStepThatRestoresEveryRecord() {
    var before = snapshot();
    editor.execute(MoveViews.of(Set.of(ORDER_NODE, PRIORITY_NODE, LINE_NODE), 33.33, 12));
    editor.execute(new SetBounds(LINE_NODE, Bounds.of(1, 2, 300, 200)));
    editor.execute(new SetRoute(LINES_EDGE, List.of(Point.of(300, 100), Point.of(300, 60))));
    editor.execute(new SetStyle(ORDER_NODE, new Style("#ffeecc", null, "#112233")));
    editor.execute(new SetStyle(LINES_EDGE, new Style(null, "#ff0000", null)));
    assertEquals(
        List.of(Point.of(300, 100), Point.of(300, 60)),
        snapshot().edges().get(LINES_EDGE).points());
    assertEquals("#ff0000", snapshot().edges().get(LINES_EDGE).style().lineColor());
    assertEquals(Bounds.of(1, 2, 300, 200), snapshot().nodes().get(LINE_NODE).bounds());
    for (int i = 0; i < 5; i++) editor.undo();
    assertEquals(before.nodes(), snapshot().nodes());
    assertEquals(before.edges(), snapshot().edges());
    editor.redo();
    assertEquals(Bounds.of(73.33, 52, 200, 140.5), snapshot().nodes().get(ORDER_NODE).bounds());

    assertEquals("NOT_FOUND", rejection(new SetBounds(LINES_EDGE, b())));
    assertEquals("NOT_FOUND", rejection(new SetRoute(ORDER_NODE, List.of())));
    assertEquals("NOT_FOUND", rejection(new SetStyle(ORDER, Style.DEFAULT)));
    assertEquals("Straighten connector", new SetRoute(LINES_EDGE, List.of()).label());
  }

  @Test
  void removingAViewNeverDeletesTheElementButDeletingTheElementRemovesItsViews() {
    var removed = editor.execute("Remove from diagram", List.of(Delete.of(ORDER_NODE)));
    assertTrue(snapshot().elements().containsKey(ORDER));
    assertFalse(snapshot().nodes().containsKey(ORDER_NODE));
    // Edges attached to the removed view go with it; other diagrams keep their views.
    for (var edge : List.of(LINES_EDGE, GENERALIZATION_EDGE, REALIZATION_EDGE))
      assertFalse(snapshot().edges().containsKey(edge));
    assertTrue(snapshot().nodes().containsKey(CUSTOMER_ORDER_NODE));
    assertTrue(removed.delta().elements().isEmpty());
    editor.undo();

    var impact = editor.previewDelete(List.of(ORDER));
    assertTrue(impact.views().containsAll(List.of(ORDER_NODE, CUSTOMER_ORDER_NODE, LINES_EDGE)));
    editor.execute(Delete.of(ORDER));
    assertTrue(Collections.disjoint(snapshot().nodes().keySet(), impact.views()));
    assertTrue(snapshot().diagrams().containsKey(OVERVIEW));
  }

  @Test
  void movingANodeSavesOnlyItsPresentationRecord() throws Exception {
    var dir = temp.resolve("model");
    try (var store = ModelStore.create(dir, MODEL, "Orders")) {
      store.save(SampleModels.orders());
    }
    try (var session = ModelSession.open(dir)) {
      session.execute(MoveViews.of(Set.of(ORDER_NODE), 25, 25));
      assertEquals(List.of(ModelLayout.node(OVERVIEW, ORDER_NODE)), session.save().written());
      session.execute(MoveViews.of(Set.of(ORDER_NODE, PRIORITY_NODE), 5, 5));
      assertEquals(
          new TreeSet<>(
              List.of(
                  ModelLayout.node(OVERVIEW, ORDER_NODE),
                  ModelLayout.node(OVERVIEW, PRIORITY_NODE),
                  ModelLayout.edge(OVERVIEW, GENERALIZATION_EDGE))),
          new TreeSet<>(session.save().written()));
      var node =
          session.execute(new AddNode(null, CUSTOMER_VIEW, PRICED, Bounds.of(10, 10, 120, 60)));
      assertEquals(
          List.of(ModelLayout.node(CUSTOMER_VIEW, node.created().getFirst())),
          session.save().written());
    }
    try (var reopened = ModelSession.open(dir)) {
      assertEquals(
          Bounds.of(70, 70, 200, 140.5),
          reopened.state().snapshot().nodes().get(ORDER_NODE).bounds());
    }
  }
}
