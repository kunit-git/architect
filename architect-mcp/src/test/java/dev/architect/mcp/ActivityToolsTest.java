package dev.architect.mcp;

import static dev.architect.mcp.ComponentToolsTest.rows;
import static dev.architect.mcp.ComponentToolsTest.shop;
import static dev.architect.mcp.DiagramToolsTest.args;
import static dev.architect.mcp.ModelToolsTest.*;
import static dev.architect.testkit.ShopModel.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.*;
import dev.architect.model.*;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Activity modeling for agents (ADR 0008 §9): discovery and edits equal to the desktop. */
class ActivityToolsTest {
  @TempDir Path temp;

  @Test
  @SuppressWarnings("unchecked")
  void readOnlyAgentsDiscoverActivityKindsAndFlows() throws Exception {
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
    // Top-level activity content may live where activities may (ADR 0008 §14).
    assertEquals(
        List.of("Activity", "Class", "Component", "Model", "Package", "UseCase"),
        kinds.get("DecisionNode").get("owners"));
    assertEquals(
        List.of("Activity", "ActivityPartition"), kinds.get("ActivityPartition").get("owners"));
    assertEquals(
        List.of("Activity", "Class", "Component", "Model", "Package", "UseCase"),
        kinds.get("Activity").get("owners"));
    assertEquals(true, kinds.get("ObjectFlow").get("relationship"));
    assertEquals(
        List.of("name", "targetId", "guard", "documentation"),
        ((List<Map<String, Object>>) kinds.get("ControlFlow").get("properties"))
            .stream().map(p -> p.get("name")).toList());
    assertTrue(((List<?>) supported.get("diagramKinds")).contains("ActivityDiagram"));
    assertTrue(((List<?>) supported.get("nodeKinds")).contains("ForkNode"));

    var relationships =
        rows(tools.call(agent, "get_relationships", args("id", FULFIL_FORK.toString())));
    assertEquals(3, relationships.size(), relationships.toString());
    assertTrue(relationships.stream().allMatch(r -> r.get("kind").equals("ControlFlow")));
    assertFalse(
        rows(tools.call(agent, "get_diagram", args("id", ACTIVITY_DIAGRAM.toString()))).isEmpty());
    assertEquals(0, rows(tools.call(agent, "validate_model", Map.of())).size());
    assertEquals(before, everything(dir), "read-only analysis changes nothing");
  }

  @Test
  void agentsModelActivitiesLikeTheDesktop() throws Exception {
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
                      create("act", "Activity", REQUIREMENTS.toString(), args("name", "Refund")),
                      create("lane", "ActivityPartition", "$act", args("name", "Clerk")),
                      create("start", "InitialNode", "$act", args()),
                      create(
                          "check",
                          "OpaqueAction",
                          "$act",
                          args("name", "Check receipt", "partitionId", "$lane")),
                      create(
                          "f",
                          "ControlFlow",
                          "$start",
                          args("targetId", "$check", "guard", "valid"))),
                  "expectedRevision",
                  session.state().revision(),
                  "idempotencyKey",
                  "k1"));
      assertEquals("applied", result.get("outcome"), result.toString());
      ids = (Map<?, ?>) result.get("ids");
      tools.call(agent, "save_model", args("idempotencyKey", "save"));
    }
    try (var desktop = ModelSession.open(desktopDir)) {
      var activity = id(ids, "act");
      var lane = id(ids, "lane");
      var start = id(ids, "start");
      var check = id(ids, "check");
      desktop.execute(
          "Desktop",
          List.of(
              new CreateElement(
                  activity, ElementKind.ACTIVITY, REQUIREMENTS, Map.of("name", "Refund"), null),
              new CreateElement(
                  lane, ElementKind.ACTIVITY_PARTITION, activity, Map.of("name", "Clerk"), null),
              new CreateElement(start, ElementKind.INITIAL_NODE, activity, Map.of(), null),
              new CreateElement(
                  check,
                  ElementKind.OPAQUE_ACTION,
                  activity,
                  Map.of("name", "Check receipt", "partitionId", lane),
                  null),
              new CreateElement(
                  id(ids, "f"),
                  ElementKind.CONTROL_FLOW,
                  start,
                  Map.of("targetId", check, "guard", "valid"),
                  null)));
      desktop.save();
    }
    assertEquals(modelFiles(desktopDir), modelFiles(agentDir));
  }

  @Test
  @SuppressWarnings("unchecked")
  void agentsCallOperationsOfDataTypesLikeTheDesktop() throws Exception {
    var agentDir = shop(temp.resolve("agent"));
    var desktopDir = shop(temp.resolve("desktop"));
    Map<?, ?> ids;
    try (var session = ModelSession.open(agentDir)) {
      var tools =
          new ModelTools(ModelSource.live(session, "s"), AccessMode.READ_WRITE, new ActivityLog());
      var agent = new AgentClient("a", "Agent", AccessMode.READ_WRITE);
      var supported =
          (Map<String, Object>) tools.call(agent, "get_model_info", Map.of()).get("supported");
      var kinds =
          ((List<Map<String, Object>>) supported.get("elementKinds"))
              .stream()
                  .collect(
                      HashMap<Object, Map<String, Object>>::new,
                      (m, k) -> m.put(k.get("kind"), k),
                      Map::putAll);
      assertEquals(List.of("Model", "Package"), kinds.get("DataType").get("owners"));
      assertEquals(List.of("Class", "DataType", "Interface"), kinds.get("Operation").get("owners"));
      assertEquals(
          List.of("name", "operationId", "partitionId", "responsibleId", "documentation"),
          ((List<Map<String, Object>>) kinds.get("CallOperationAction").get("properties"))
              .stream().map(p -> p.get("name")).toList());
      var result =
          tools.call(
              agent,
              "apply_change_set",
              args(
                  "operations",
                  List.of(
                      create("money", "DataType", DOMAIN.toString(), args("name", "Money")),
                      create(
                          "round",
                          "Operation",
                          "$money",
                          args("name", "round", "returnTypeId", "$money")),
                      create(
                          "call",
                          "CallOperationAction",
                          PLACE_ORDER_ACTIVITY.toString(),
                          args("name", "Round", "operationId", "$round"))),
                  "expectedRevision",
                  session.state().revision(),
                  "idempotencyKey",
                  "k1"));
      assertEquals("applied", result.get("outcome"), result.toString());
      ids = (Map<?, ?>) result.get("ids");
      tools.call(agent, "save_model", args("idempotencyKey", "save"));
    }
    try (var desktop = ModelSession.open(desktopDir)) {
      var money = id(ids, "money");
      var round = id(ids, "round");
      desktop.execute(
          "Desktop",
          List.of(
              new CreateElement(
                  money, ElementKind.DATA_TYPE, DOMAIN, Map.of("name", "Money"), null),
              new CreateElement(
                  round,
                  ElementKind.OPERATION,
                  money,
                  Map.of("name", "round", "returnTypeId", money),
                  null),
              new CreateElement(
                  id(ids, "call"),
                  ElementKind.CALL_OPERATION_ACTION,
                  PLACE_ORDER_ACTIVITY,
                  Map.of("name", "Round", "operationId", round),
                  null)));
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
