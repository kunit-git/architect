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

/** State machine modeling for agents (ADR 0008 §10): discovery and edits equal to the desktop. */
class StateMachineToolsTest {
  @TempDir Path temp;

  @Test
  @SuppressWarnings("unchecked")
  void readOnlyAgentsDiscoverStateMachineKindsAndTransitions() throws Exception {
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
    assertEquals(List.of("Region"), kinds.get("Pseudostate").get("owners"));
    assertEquals(List.of("State", "StateMachine"), kinds.get("Region").get("owners"));
    assertEquals(
        List.of("Class", "Component", "Model", "Package", "UseCase"),
        kinds.get("StateMachine").get("owners"));
    assertEquals(true, kinds.get("Transition").get("relationship"));
    assertEquals(
        List.of("name", "sourceId", "targetId", "trigger", "guard", "effect", "documentation"),
        ((List<Map<String, Object>>) kinds.get("Transition").get("properties"))
            .stream().map(p -> p.get("name")).toList());
    assertTrue(((List<?>) supported.get("diagramKinds")).contains("StateMachineDiagram"));
    assertTrue(((List<?>) supported.get("nodeKinds")).contains("Pseudostate"));
    assertEquals(
        Arrays.stream(PseudostateKind.values()).map(PseudostateKind::jsonName).toList(),
        ((Map<String, Object>) supported.get("values")).get("pseudostateKind"));

    var relationships = rows(tools.call(agent, "get_relationships", args("id", PAID.toString())));
    assertEquals(2, relationships.size(), relationships.toString());
    assertTrue(relationships.stream().allMatch(r -> r.get("kind").equals("Transition")));
    assertFalse(
        rows(tools.call(agent, "get_diagram", args("id", STATE_MACHINE_DIAGRAM.toString())))
            .isEmpty());
    assertEquals(0, rows(tools.call(agent, "validate_model", Map.of())).size());
    assertEquals(before, everything(dir), "read-only analysis changes nothing");
  }

  @Test
  void agentsModelStateMachinesLikeTheDesktop() throws Exception {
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
                      create("sm", "StateMachine", DOMAIN.toString(), args("name", "Account")),
                      create("r", "Region", "$sm", args()),
                      create("start", "Pseudostate", "$r", args()),
                      create("choice", "Pseudostate", "$r", args("pseudostateKind", "choice")),
                      create("open", "State", "$r", args("name", "Open", "entry", "welcome")),
                      create(
                          "t", "Transition", "$r", args("sourceId", "$start", "targetId", "$open")),
                      create(
                          "u",
                          "Transition",
                          "$r",
                          args(
                              "sourceId",
                              "$open",
                              "targetId",
                              "$choice",
                              "trigger",
                              "review",
                              "effect",
                              "score"))),
                  "expectedRevision",
                  session.state().revision(),
                  "idempotencyKey",
                  "k1"));
      assertEquals("applied", result.get("outcome"), result.toString());
      ids = (Map<?, ?>) result.get("ids");
      tools.call(agent, "save_model", args("idempotencyKey", "save"));
    }
    try (var desktop = ModelSession.open(desktopDir)) {
      var machine = id(ids, "sm");
      var region = id(ids, "r");
      var start = id(ids, "start");
      var choice = id(ids, "choice");
      var open = id(ids, "open");
      desktop.execute(
          "Desktop",
          List.of(
              new CreateElement(
                  machine, ElementKind.STATE_MACHINE, DOMAIN, Map.of("name", "Account"), null),
              new CreateElement(region, ElementKind.REGION, machine, Map.of(), null),
              new CreateElement(start, ElementKind.PSEUDOSTATE, region, Map.of(), null),
              new CreateElement(
                  choice,
                  ElementKind.PSEUDOSTATE,
                  region,
                  Map.of("pseudostateKind", PseudostateKind.CHOICE),
                  null),
              new CreateElement(
                  open,
                  ElementKind.STATE,
                  region,
                  Map.of("name", "Open", "entry", "welcome"),
                  null),
              new CreateElement(
                  id(ids, "t"),
                  ElementKind.TRANSITION,
                  region,
                  Map.of("sourceId", start, "targetId", open),
                  null),
              new CreateElement(
                  id(ids, "u"),
                  ElementKind.TRANSITION,
                  region,
                  Map.of(
                      "sourceId", open, "targetId", choice, "trigger", "review", "effect", "score"),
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
