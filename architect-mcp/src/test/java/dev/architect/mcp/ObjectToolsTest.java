package dev.architect.mcp;

import static dev.architect.mcp.ComponentToolsTest.rows;
import static dev.architect.mcp.ComponentToolsTest.shop;
import static dev.architect.mcp.DiagramToolsTest.args;
import static dev.architect.mcp.ModelToolsTest.*;
import static dev.architect.testkit.ShopModel.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.*;
import dev.architect.model.*;
import dev.architect.testkit.Ids;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Objects, slots, links and lifelines of objects for agents (ADR 0008 §13): discovery and edits
 * equal to the desktop.
 */
class ObjectToolsTest {
  static final UUID QUANTITY = Ids.of("shop:attribute:OrderLine.quantity");

  @TempDir Path temp;

  @Test
  @SuppressWarnings("unchecked")
  void readOnlyAgentsDiscoverObjectKindsAndLinks() throws Exception {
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
    assertEquals(List.of("InstanceSpecification"), kinds.get("Slot").get("owners"));
    assertEquals(true, kinds.get("Link").get("relationship"));
    assertEquals(
        List.of("name", "associationId", "targetId", "documentation"),
        ((List<Map<String, Object>>) kinds.get("Link").get("properties"))
            .stream().map(p -> p.get("name")).toList());
    assertTrue(
        ((List<Map<String, Object>>) kinds.get("Lifeline").get("properties"))
            .stream().anyMatch(p -> p.get("name").equals("instanceId")));
    assertTrue(((List<?>) supported.get("diagramKinds")).contains("ObjectDiagram"));

    var relationships =
        rows(tools.call(agent, "get_relationships", args("id", ORDER_42.toString())));
    assertEquals(
        List.of(ORDER_42_LINE_1.toString()),
        relationships.stream()
            .filter(r -> "Link".equals(r.get("kind")))
            .map(r -> r.get("id"))
            .toList());
    assertFalse(
        rows(tools.call(agent, "get_diagram", args("id", OBJECT_DIAGRAM.toString()))).isEmpty());
    assertEquals(0, rows(tools.call(agent, "validate_model", Map.of())).size());
    assertEquals(before, everything(dir), "read-only analysis changes nothing");
  }

  @Test
  void agentsModelObjectsLikeTheDesktop() throws Exception {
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
                      create(
                          "o",
                          "InstanceSpecification",
                          DOMAIN.toString(),
                          args("name", "line2", "classifierId", ORDER_LINE.toString())),
                      create(
                          "s",
                          "Slot",
                          "$o",
                          args("definingFeatureId", QUANTITY.toString(), "value", "1")),
                      create(
                          "l",
                          "Link",
                          ORDER_42.toString(),
                          args("targetId", "$o", "associationId", ORDER_LINES.toString())),
                      create("ll", "Lifeline", CHECKOUT.toString(), args("instanceId", "$o")),
                      args(
                          "op",
                          "create_diagram",
                          "alias",
                          "d",
                          "ownerId",
                          DOMAIN.toString(),
                          "diagramKind",
                          "ObjectDiagram",
                          "name",
                          "Two lines")),
                  "expectedRevision",
                  session.state().revision(),
                  "idempotencyKey",
                  "k1"));
      assertEquals("applied", result.get("outcome"), result.toString());
      ids = (Map<?, ?>) result.get("ids");
      tools.call(agent, "save_model", args("idempotencyKey", "save"));
    }
    try (var desktop = ModelSession.open(desktopDir)) {
      var line2 = id(ids, "o");
      desktop.execute(
          "Desktop",
          List.of(
              new CreateElement(
                  line2,
                  ElementKind.INSTANCE_SPECIFICATION,
                  DOMAIN,
                  Map.of("name", "line2", "classifierId", ORDER_LINE),
                  null),
              new CreateElement(
                  id(ids, "s"),
                  ElementKind.SLOT,
                  line2,
                  Map.of("definingFeatureId", QUANTITY, "value", "1"),
                  null),
              new CreateElement(
                  id(ids, "l"),
                  ElementKind.LINK,
                  ORDER_42,
                  Map.of("targetId", line2, "associationId", ORDER_LINES),
                  null),
              new CreateElement(
                  id(ids, "ll"), ElementKind.LIFELINE, CHECKOUT, Map.of("instanceId", line2), null),
              new CreateDiagram(id(ids, "d"), DOMAIN, DiagramKind.OBJECT_DIAGRAM, "Two lines")));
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
