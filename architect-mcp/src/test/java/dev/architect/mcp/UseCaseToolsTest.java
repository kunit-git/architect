package dev.architect.mcp;

import static dev.architect.mcp.ComponentToolsTest.rows;
import static dev.architect.mcp.ComponentToolsTest.shop;
import static dev.architect.mcp.DiagramToolsTest.args;
import static dev.architect.mcp.DiagramToolsTest.fails;
import static dev.architect.mcp.ModelToolsTest.*;
import static dev.architect.testkit.ShopModel.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.*;
import dev.architect.model.*;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Use case modeling for agents (ADR 0008): discovery, subjects, and edits equal to the desktop. */
class UseCaseToolsTest {
  @TempDir Path temp;

  @Test
  @SuppressWarnings("unchecked")
  void readOnlyAgentsDiscoverUseCaseKindsSubjectsAndRelationships() throws Exception {
    var dir = shop(temp.resolve("shop"));
    var before = everything(dir);
    var tools =
        new ModelTools(ModelSource.diskSnapshot(dir), AccessMode.READ_ONLY, new ActivityLog());
    var agent = new AgentClient("r", "Reader", AccessMode.READ_ONLY);

    var supported =
        (Map<String, Object>) tools.call(agent, "get_model_info", Map.of()).get("supported");
    var kinds =
        ((List<Map<String, Object>>) supported.get("elementKinds"))
            .stream()
                .collect(
                    HashMap<Object, Map<String, Object>>::new,
                    (m, k) -> m.put(k.get("kind"), k),
                    Map::putAll);
    assertEquals(
        List.of("Class", "Component", "Model", "Package"), kinds.get("UseCase").get("owners"));
    assertEquals(true, kinds.get("Extend").get("relationship"));
    assertEquals(
        List.of("extendedCaseId", "extensionPointId", "condition", "documentation"),
        ((List<Map<String, Object>>) kinds.get("Extend").get("properties"))
            .stream().map(p -> p.get("name")).toList());
    assertTrue(((List<?>) supported.get("diagramKinds")).contains("UseCaseDiagram"));
    assertTrue(((List<?>) supported.get("nodeKinds")).containsAll(List.of("Actor", "UseCase")));

    var elements =
        rows(
            tools.call(
                agent,
                "get_elements",
                args("ids", List.of(PLACE_ORDER.toString(), CUSTOMER.toString()))));
    assertEquals(SHOP.toString(), elements.get(0).get("subjectId"));
    assertFalse(elements.get(1).containsKey("subjectId"), "actors have no subject");

    var relationships =
        rows(tools.call(agent, "get_relationships", args("id", PLACE_ORDER.toString())));
    assertEquals(
        Set.of("Include", "Extend", "Association"),
        new HashSet<>(relationships.stream().map(r -> r.get("kind")).toList()));
    assertFalse(
        rows(tools.call(agent, "get_diagram", args("id", USE_CASE_DIAGRAM.toString()))).isEmpty());
    assertEquals(0, rows(tools.call(agent, "validate_model", Map.of())).size());
    fails("ACCESS_DENIED", () -> tools.call(agent, "apply_change_set", Map.of()));
    assertEquals(before, everything(dir), "read-only analysis changes nothing");
  }

  @Test
  void agentsModelUseCasesLikeTheDesktop() throws Exception {
    var agentDir = shop(temp.resolve("agent"));
    var desktopDir = shop(temp.resolve("desktop"));
    Map<?, ?> ids;
    try (var session = ModelSession.open(agentDir)) {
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
                      create("a", "Actor", REQUIREMENTS.toString(), args("name", "Clerk")),
                      create("u", "UseCase", ORDER_SERVICE.toString(), args("name", "Refund")),
                      create("p", "ExtensionPoint", "$u", args("name", "approval")),
                      create("i", "Include", "$u", args("additionId", PAY.toString())),
                      create(
                          "x",
                          "Extend",
                          APPLY_VOUCHER.toString(),
                          args(
                              "extendedCaseId",
                              "$u",
                              "extensionPointId",
                              "$p",
                              "condition",
                              "voucher")),
                      args(
                          "op",
                          "create_diagram",
                          "alias",
                          "d",
                          "ownerId",
                          REQUIREMENTS.toString(),
                          "diagramKind",
                          "UseCaseDiagram",
                          "name",
                          "Refunds"),
                      args(
                          "op",
                          "add_node",
                          "alias",
                          "n",
                          "diagramId",
                          "$d",
                          "elementId",
                          "$u",
                          "x",
                          100,
                          "y",
                          60)),
                  "expectedRevision",
                  session.state().revision(),
                  "idempotencyKey",
                  "k1"));
      assertEquals("applied", result.get("outcome"), result.toString());
      ids = (Map<?, ?>) result.get("ids");
      // An extension point of another use case is rejected atomically.
      var rejected =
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
                                  "update",
                                  "id",
                                  ids.get("x"),
                                  "properties",
                                  args("extensionPointId", PAYMENT_POINT.toString()))),
                          "idempotencyKey",
                          "k2",
                          "expectedRevision",
                          session.state().revision())));
      assertTrue(
          rejected.getMessage().contains("EXTENSION_POINT_OUT_OF_SCOPE"), rejected.getMessage());
      tools.call(agent, "save_model", args("idempotencyKey", "save"));
    }
    try (var desktop = ModelSession.open(desktopDir)) {
      var useCase = id(ids, "u");
      var diagram = id(ids, "d");
      desktop.execute(
          "Desktop",
          List.of(
              new CreateElement(
                  id(ids, "a"), ElementKind.ACTOR, REQUIREMENTS, Map.of("name", "Clerk"), null),
              new CreateElement(
                  useCase, ElementKind.USE_CASE, ORDER_SERVICE, Map.of("name", "Refund"), null),
              new CreateElement(
                  id(ids, "p"),
                  ElementKind.EXTENSION_POINT,
                  useCase,
                  Map.of("name", "approval"),
                  null),
              new CreateElement(
                  id(ids, "i"), ElementKind.INCLUDE, useCase, Map.of("additionId", PAY), null),
              new CreateElement(
                  id(ids, "x"),
                  ElementKind.EXTEND,
                  APPLY_VOUCHER,
                  Map.of(
                      "extendedCaseId",
                      useCase,
                      "extensionPointId",
                      id(ids, "p"),
                      "condition",
                      "voucher"),
                  null),
              new CreateDiagram(diagram, REQUIREMENTS, DiagramKind.USE_CASE_DIAGRAM, "Refunds"),
              AddNode.defaultSize(id(ids, "n"), diagram, useCase, Point.of(100, 60))));
      desktop.save();
    }
    assertEquals(modelFiles(desktopDir), modelFiles(agentDir));
  }

  private static Map<String, Object> create(
      String alias, String kind, String owner, Map<String, Object> properties) {
    return args(
        "op", "create", "alias", alias, "kind", kind, "ownerId", owner, "properties", properties);
  }

  private static UUID id(Map<?, ?> ids, String alias) {
    return UUID.fromString((String) ids.get(alias));
  }
}
