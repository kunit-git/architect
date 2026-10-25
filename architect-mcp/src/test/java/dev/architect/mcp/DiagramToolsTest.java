package dev.architect.mcp;

import static dev.architect.mcp.ModelToolsTest.*;
import static dev.architect.testkit.SampleModels.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.*;
import dev.architect.diagrams.Notation;
import dev.architect.model.*;
import dev.architect.testkit.*;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Diagram operations of change sets: the same view commands and files as desktop edits. */
class DiagramToolsTest {
  static final UUID LINE_NODE = Ids.of("node:overview/LineItem");
  static final UUID LINES_EDGE = Ids.of("edge:overview/lines");

  @TempDir Path temp;

  static Map<String, Object> args(Object... pairs) {
    var out = new LinkedHashMap<String, Object>();
    for (int i = 0; i < pairs.length; i += 2) out.put((String) pairs[i], pairs[i + 1]);
    return out;
  }

  static ToolError fails(String code, Runnable call) {
    var e = assertThrows(ToolError.class, call::run);
    assertEquals(code, e.code(), e.getMessage());
    return e;
  }

  static List<Object> operations(UUID classId) {
    return List.of(
        args(
            "op",
            "create",
            "alias",
            "c",
            "kind",
            "Class",
            "ownerId",
            ORDERING.toString(),
            "properties",
            args("name", "Invoice")),
        args(
            "op",
            "add_node",
            "alias",
            "n",
            "diagramId",
            OVERVIEW.toString(),
            "elementId",
            "$c",
            "x",
            600.004,
            "y",
            300),
        args(
            "op",
            "create",
            "alias",
            "g",
            "kind",
            "Generalization",
            "ownerId",
            "$c",
            "properties",
            args("generalId", ORDER.toString())),
        args(
            "op",
            "add_edge",
            "alias",
            "e",
            "diagramId",
            OVERVIEW.toString(),
            "relationshipId",
            "$g",
            "sourceId",
            "$n",
            "targetId",
            ORDER_NODE.toString(),
            "points",
            List.of(args("x", 650, "y", 250))),
        args("op", "move_views", "ids", List.of(ORDER_NODE.toString()), "dx", 10, "dy", -0.5),
        args(
            "op",
            "set_bounds",
            "id",
            LINE_NODE.toString(),
            "x",
            380,
            "y",
            40,
            "width",
            180,
            "height",
            90.25),
        args(
            "op",
            "set_route",
            "id",
            LINES_EDGE.toString(),
            "points",
            List.of(args("x", 300, "y", 20))),
        args("op", "set_style", "id", ORDER_NODE.toString(), "fillColor", "#fff4cc"));
  }

  @Test
  void agentsEditDiagramsWithTheSameCommandsAndFilesAsTheDesktop() throws Exception {
    var agentDir = orders(temp.resolve("agent"));
    var desktopDir = orders(temp.resolve("desktop"));
    Map<?, ?> ids;
    try (var session = ModelSession.open(agentDir)) {
      var tools =
          new ModelTools(
              ModelSource.live(session, "desktop-session"),
              AccessMode.READ_WRITE,
              new ActivityLog());
      var agent = new AgentClient("a", "Agent", AccessMode.READ_WRITE);
      var depth = session.history().size();
      var result =
          tools.call(
              agent,
              "apply_change_set",
              args(
                  "operations", operations(null),
                  "expectedRevision", session.state().revision(),
                  "idempotencyKey", "d1"));
      assertEquals("applied", result.get("outcome"), result.toString());
      assertEquals(depth + 1, session.history().size(), "one undoable transaction");
      ids = (Map<?, ?>) result.get("ids");
      var snapshot = session.state().snapshot();
      var classId = UUID.fromString((String) ids.get("c"));
      var node = snapshot.nodes().get(UUID.fromString((String) ids.get("n")));
      // Rounded half-even to 0.01; default size from the notation of the new class.
      var size =
          Notation.defaultSize(
              Notation.node(snapshot, session.state().index(), snapshot.elements().get(classId)));
      assertEquals(
          Bounds.of(600, 300, size.width(), size.height()), node.bounds(), node.toString());
      var edge = snapshot.edges().get(UUID.fromString((String) ids.get("e")));
      assertEquals(List.of(Point.of(650, 250)), edge.points());
      assertEquals(Bounds.of(50, 39.5, 200, 140.5), snapshot.nodes().get(ORDER_NODE).bounds());
      assertEquals("#fff4cc", snapshot.nodes().get(ORDER_NODE).style().fillColor());
      assertEquals(Bounds.of(380, 40, 180, 90.25), snapshot.nodes().get(LINE_NODE).bounds());
      assertEquals(List.of(Point.of(300, 20)), snapshot.edges().get(LINES_EDGE).points());

      // get_diagram returns the new views.
      var diagram = tools.call(agent, "get_diagram", args("id", OVERVIEW.toString()));
      assertTrue(diagram.toString().contains(node.id().toString()));
      tools.call(agent, "save_model", args("idempotencyKey", "save"));
    }
    try (var desktop = ModelSession.open(desktopDir)) {
      var classId = UUID.fromString((String) ids.get("c"));
      var generalization = UUID.fromString((String) ids.get("g"));
      var nodeId = UUID.fromString((String) ids.get("n"));
      desktop.execute(
          "Desktop",
          List.of(
              new CreateElement(
                  classId, ElementKind.CLASS, ORDERING, Map.of("name", "Invoice"), null),
              AddNode.defaultSize(nodeId, OVERVIEW, classId, Point.of(600, 300)),
              new CreateElement(
                  generalization,
                  ElementKind.GENERALIZATION,
                  classId,
                  Map.of("generalId", ORDER),
                  null),
              new AddEdge(
                  UUID.fromString((String) ids.get("e")),
                  OVERVIEW,
                  generalization,
                  nodeId,
                  ORDER_NODE,
                  List.of(Point.of(650, 250))),
              MoveViews.of(Set.of(ORDER_NODE), 10, -0.5),
              new SetBounds(LINE_NODE, Bounds.of(380, 40, 180, 90.25)),
              new SetRoute(LINES_EDGE, List.of(Point.of(300, 20))),
              new SetStyle(ORDER_NODE, new Style("#fff4cc", null, null))));
      desktop.save();
    }
    assertEquals(modelFiles(desktopDir), modelFiles(agentDir));
  }

  @Test
  void malformedOrInvalidDiagramOperationsChangeNothing() throws Exception {
    var dir = orders(temp.resolve("m"));
    try (var session = ModelSession.open(dir)) {
      var tools =
          new ModelTools(ModelSource.live(session, "s"), AccessMode.READ_WRITE, new ActivityLog());
      var agent = new AgentClient("a", "Agent", AccessMode.READ_WRITE);
      var before = session.state();
      int key = 0;
      for (var op :
          List.<Map<String, Object>>of(
              args(
                  "op",
                  "add_node",
                  "diagramId",
                  OVERVIEW.toString(),
                  "elementId",
                  CUSTOMER.toString(),
                  "x",
                  0,
                  "y",
                  0,
                  "width",
                  100),
              args(
                  "op",
                  "add_node",
                  "diagramId",
                  OVERVIEW.toString(),
                  "elementId",
                  CUSTOMER.toString(),
                  "x",
                  "left",
                  "y",
                  0),
              args(
                  "op",
                  "add_node",
                  "diagramId",
                  OVERVIEW.toString(),
                  "elementId",
                  CUSTOMER.toString(),
                  "x",
                  2_000_000,
                  "y",
                  0),
              args(
                  "op",
                  "set_bounds",
                  "id",
                  ORDER_NODE.toString(),
                  "x",
                  0,
                  "y",
                  0,
                  "width",
                  0,
                  "height",
                  10),
              args("op", "set_route", "id", LINES_EDGE.toString()),
              args("op", "set_route", "id", LINES_EDGE.toString(), "points", List.of(args("x", 1))),
              args("op", "set_style", "id", ORDER_NODE.toString(), "fillColor", "red"),
              args("op", "move_views", "ids", List.of(ORDER_NODE.toString()), "dx", 1))) {
        var request =
            args(
                "operations", List.of(op),
                "expectedRevision", before.revision(),
                "idempotencyKey", "bad-" + key++);
        var e = fails("INVALID_ARGUMENT", () -> tools.call(agent, "apply_change_set", request));
        assertTrue(e.getMessage().startsWith("operations[0]"), e.getMessage());
      }
      // Engine rules: an edge must connect views of the relationship's ends.
      fails(
          "REJECTED",
          () ->
              tools.call(
                  agent,
                  "apply_change_set",
                  args(
                      "operations",
                      List.of(
                          args(
                              "op",
                              "add_edge",
                              "diagramId",
                              OVERVIEW.toString(),
                              "relationshipId",
                              Ids.of("dependency:Order->Customer").toString(),
                              "sourceId",
                              ORDER_NODE.toString(),
                              "targetId",
                              LINE_NODE.toString())),
                      "expectedRevision",
                      before.revision(),
                      "idempotencyKey",
                      "edge")));
      assertSame(before, session.state());

      // Removing a view is a deletion of presentation only; it needs the preview token too.
      var removal = List.<Object>of(args("op", "delete", "ids", List.of(ORDER_NODE.toString())));
      var preview = tools.call(agent, "preview_change_set", args("operations", removal));
      tools.call(
          agent,
          "apply_change_set",
          args(
              "operations",
              removal,
              "expectedRevision",
              before.revision(),
              "idempotencyKey",
              "remove",
              "previewToken",
              preview.get("previewToken")));
      assertTrue(session.state().snapshot().elements().containsKey(ORDER));
      assertFalse(session.state().snapshot().nodes().containsKey(ORDER_NODE));
    }
  }

  @Test
  void readOnlyClientsCannotChangeLayout() throws Exception {
    var dir = orders(temp.resolve("m"));
    try (var session = ModelSession.open(dir)) {
      var tools =
          new ModelTools(ModelSource.live(session, "s"), AccessMode.READ_WRITE, new ActivityLog());
      var reader = new AgentClient("r", "Reader", AccessMode.READ_ONLY);
      var before = session.state();
      fails(
          "ACCESS_DENIED",
          () ->
              tools.call(
                  reader,
                  "apply_change_set",
                  args(
                      "operations",
                      List.of(
                          args(
                              "op",
                              "move_views",
                              "ids",
                              List.of(ORDER_NODE.toString()),
                              "dx",
                              5,
                              "dy",
                              5)),
                      "expectedRevision",
                      before.revision(),
                      "idempotencyKey",
                      "r1")));
      // Previewing a layout change is analysis: allowed and side-effect free.
      var preview =
          tools.call(
              reader,
              "preview_change_set",
              args(
                  "operations",
                  List.of(
                      args(
                          "op",
                          "move_views",
                          "ids",
                          List.of(ORDER_NODE.toString()),
                          "dx",
                          5,
                          "dy",
                          5))));
      assertTrue(preview.toString().contains(ORDER_NODE.toString()), preview.toString());
      assertSame(before, session.state());
      var info = tools.call(reader, "get_model_info", Map.of());
      assertTrue(info.toString().contains("nodeKinds"));
    }
  }

  @Test
  void agentsNestViewsInTheViewsOfContainingElements() throws Exception {
    var dir = orders(temp.resolve("n"));
    try (var session = ModelSession.open(dir)) {
      var tools =
          new ModelTools(ModelSource.live(session, "s"), AccessMode.READ_WRITE, new ActivityLog());
      var agent = new AgentClient("a", "Agent", AccessMode.READ_WRITE);
      var result =
          tools.call(
              agent,
              "apply_change_set",
              args(
                  "operations",
                  List.of(
                      args(
                          "op",
                          "create",
                          "alias",
                          "p",
                          "kind",
                          "Package",
                          "ownerId",
                          ORDERING.toString(),
                          "properties",
                          args("name", "Billing")),
                      args(
                          "op",
                          "create",
                          "alias",
                          "c",
                          "kind",
                          "Class",
                          "ownerId",
                          "$p",
                          "properties",
                          args("name", "Invoice")),
                      args(
                          "op",
                          "add_node",
                          "alias",
                          "pv",
                          "diagramId",
                          OVERVIEW.toString(),
                          "elementId",
                          "$p",
                          "x",
                          700,
                          "y",
                          100,
                          "width",
                          300,
                          "height",
                          200),
                      args(
                          "op",
                          "add_node",
                          "alias",
                          "cv",
                          "diagramId",
                          OVERVIEW.toString(),
                          "elementId",
                          "$c",
                          "parentId",
                          "$pv",
                          "x",
                          20,
                          "y",
                          40),
                      args("op", "move_views", "ids", List.of("$pv"), "dx", 10, "dy", 0)),
                  "expectedRevision",
                  session.state().revision(),
                  "idempotencyKey",
                  "nest"));
      assertEquals("applied", result.get("outcome"), result.toString());
      var ids = (Map<?, ?>) result.get("ids");
      var packageView = UUID.fromString((String) ids.get("pv"));
      var classView = UUID.fromString((String) ids.get("cv"));
      var nested = session.state().snapshot().nodes().get(classView);
      assertEquals(packageView, nested.parentId());
      assertEquals(Point.of(20, 40), new Point(nested.x(), nested.y()), "relative, not moved");
      var diagram = tools.call(agent, "get_diagram", args("id", OVERVIEW.toString()));
      assertTrue(diagram.toString().contains("parentId=" + packageView), diagram.toString());

      // Order is not in the package: refused.
      var before = session.state();
      fails(
          "REJECTED",
          () ->
              tools.call(
                  agent,
                  "apply_change_set",
                  args(
                      "operations",
                      List.of(
                          args(
                              "op",
                              "set_parent",
                              "id",
                              ORDER_NODE.toString(),
                              "parentId",
                              packageView.toString())),
                      "expectedRevision",
                      before.revision(),
                      "idempotencyKey",
                      "wrong")));
      assertSame(before, session.state());
      // Out of the package again, where it is drawn.
      var parentNull = new LinkedHashMap<String, Object>();
      parentNull.put("op", "set_parent");
      parentNull.put("id", classView.toString());
      parentNull.put("parentId", null);
      tools.call(
          agent,
          "apply_change_set",
          args(
              "operations",
              List.of(parentNull),
              "expectedRevision",
              session.state().revision(),
              "idempotencyKey",
              "out"));
      var top = session.state().snapshot().nodes().get(classView);
      assertNull(top.parentId());
      assertEquals(Point.of(730, 140), new Point(top.x(), top.y()));
    }
  }
}
