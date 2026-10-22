package dev.architect.mcp;

import static dev.architect.mcp.DiagramToolsTest.args;
import static dev.architect.mcp.DiagramToolsTest.fails;
import static dev.architect.mcp.ModelToolsTest.*;
import static dev.architect.testkit.ShopModel.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.*;
import dev.architect.model.*;
import dev.architect.storage.ModelStore;
import dev.architect.testkit.*;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Component modeling for agents: derived interfaces, scoped search, usages and connectors. */
class ComponentToolsTest {
  @TempDir Path temp;

  static Path shop(Path dir) throws Exception {
    try (var store = ModelStore.create(dir, MODEL, "Shop")) {
      store.save(ShopModel.snapshot());
    }
    return dir;
  }

  @SuppressWarnings("unchecked")
  static List<Map<String, Object>> rows(Map<String, Object> result) {
    return (List<Map<String, Object>>) result.get("items");
  }

  @Test
  void readOnlyAgentsSeeDerivedInterfacesConnectorKindsAndScopedSearch() throws Exception {
    var dir = shop(temp.resolve("shop"));
    var before = everything(dir);
    var tools =
        new ModelTools(ModelSource.diskSnapshot(dir), AccessMode.READ_ONLY, new ActivityLog());
    var agent = new AgentClient("r", "Reader", AccessMode.READ_ONLY);

    var elements =
        rows(
            tools.call(
                agent,
                "get_elements",
                args(
                    "ids",
                    List.of(
                        ORDER_SERVICE.toString(),
                        API_PORT.toString(),
                        DELEGATION.toString(),
                        PAYMENT_ASSEMBLY.toString()))));
    assertEquals(List.of(I_ORDERS.toString()), elements.get(0).get("providedInterfaces"));
    assertEquals(
        new TreeSet<>(List.of(I_PAYMENTS.toString(), I_INVENTORY.toString())),
        new TreeSet<>((List<?>) elements.get(0).get("requiredInterfaces")));
    assertEquals(List.of(I_ORDERS.toString()), elements.get(1).get("providedInterfaces"));
    assertEquals("delegation", elements.get(2).get("connectorKind"));
    assertEquals("assembly", elements.get(3).get("connectorKind"));

    // Relationships include usages and connectors.
    var relationships =
        rows(tools.call(agent, "get_relationships", args("id", ORDER_SERVICE.toString())));
    var kinds = relationships.stream().map(r -> r.get("kind")).toList();
    assertTrue(
        kinds.containsAll(List.of("Usage", "Connector", "InterfaceRealization")), kinds.toString());

    // Scoped search with documentation.
    var scoped =
        rows(
            tools.call(
                agent,
                "search_elements",
                args("query", "shop", "scopeId", COMPONENTS.toString(), "inDocumentation", true)));
    var ids = scoped.stream().map(r -> r.get("id")).toList();
    assertTrue(ids.contains(SHOP.toString()));
    assertFalse(ids.contains(MODEL.toString()), "the model root is outside the scope");
    var docHit =
        rows(
            tools.call(
                agent, "search_elements", args("query", "card payments", "inDocumentation", true)));
    assertEquals(1, docHit.size());
    assertEquals("documentation", docHit.getFirst().get("match"));
    assertEquals("Card payments.", docHit.getFirst().get("excerpt"));
    var diagramsOnly =
        rows(
            tools.call(
                agent, "search_elements", args("query", "shop", "kinds", List.of("Diagram"))));
    assertTrue(
        diagramsOnly.stream().allMatch(r -> r.get("kind").equals("Diagram")),
        diagramsOnly.toString());
    fails(
        "INVALID_ARGUMENT",
        () -> tools.call(agent, "search_elements", args("query", "x", "kinds", List.of("Gadget"))));
    fails(
        "NOT_FOUND",
        () ->
            tools.call(
                agent,
                "search_elements",
                args("query", "x", "scopeId", UUID.randomUUID().toString())));
    fails(
        "INVALID_ARGUMENT",
        () -> tools.call(agent, "search_elements", args("query", "x", "inDocumentation", "yes")));
    assertEquals(before, everything(dir), "read-only analysis changes nothing");
  }

  @Test
  void agentsCreateUsagesConnectorsAndAttachedPortsLikeTheDesktop() throws Exception {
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
                      args(
                          "op",
                          "create",
                          "alias",
                          "u",
                          "kind",
                          "Usage",
                          "ownerId",
                          PAYMENT_GATEWAY.toString(),
                          "properties",
                          args("supplierId", I_INVENTORY.toString())),
                      args(
                          "op",
                          "create",
                          "alias",
                          "p",
                          "kind",
                          "Port",
                          "ownerId",
                          INVENTORY.toString(),
                          "properties",
                          args("name", "events")),
                      args(
                          "op",
                          "add_node",
                          "alias",
                          "n",
                          "diagramId",
                          STRUCTURE_DIAGRAM.toString(),
                          "elementId",
                          "$p",
                          "x",
                          650,
                          "y",
                          300),
                      args(
                          "op",
                          "create",
                          "alias",
                          "c",
                          "kind",
                          "Connector",
                          "ownerId",
                          SHOP.toString(),
                          "properties",
                          args("sourceId", API_PORT.toString(), "targetId", "$p")),
                      args(
                          "op",
                          "move_views",
                          "ids",
                          List.of(Ids.of("shop:node:s/Inventory").toString()),
                          "dx",
                          0,
                          "dy",
                          10)),
                  "expectedRevision",
                  session.state().revision(),
                  "idempotencyKey",
                  "k1"));
      assertEquals("applied", result.get("outcome"), result.toString());
      ids = (Map<?, ?>) result.get("ids");
      var node = session.state().snapshot().nodes().get(UUID.fromString((String) ids.get("n")));
      // Attached on Inventory's right side (460,240 180×100) near y 300, then moved with it.
      assertEquals(Bounds.of(630, 300, 20, 20), node.bounds());
      // An out-of-scope connector is rejected atomically.
      var rejected =
          assertThrows(
              ToolError.class,
              () ->
                  tools.call(
                      agent,
                      "apply_change_set",
                      args(
                          "operations",
                          List.of(
                              args(
                                  "op",
                                  "create",
                                  "kind",
                                  "Connector",
                                  "ownerId",
                                  SHOP.toString(),
                                  "properties",
                                  args(
                                      "sourceId",
                                      API_PORT.toString(),
                                      "targetId",
                                      SHOP.toString()))),
                          "idempotencyKey",
                          "k2",
                          "expectedRevision",
                          session.state().revision())));
      assertEquals("REJECTED", rejected.code(), rejected.getMessage());
      tools.call(agent, "save_model", args("idempotencyKey", "save"));
    }
    try (var desktop = ModelSession.open(desktopDir)) {
      var port = UUID.fromString((String) ids.get("p"));
      desktop.execute(
          "Desktop",
          List.of(
              new CreateElement(
                  UUID.fromString((String) ids.get("u")),
                  ElementKind.USAGE,
                  PAYMENT_GATEWAY,
                  Map.of("supplierId", I_INVENTORY),
                  null),
              new CreateElement(port, ElementKind.PORT, INVENTORY, Map.of("name", "events"), null),
              AddNode.defaultSize(
                  UUID.fromString((String) ids.get("n")),
                  STRUCTURE_DIAGRAM,
                  port,
                  Point.of(650, 300)),
              new CreateElement(
                  UUID.fromString((String) ids.get("c")),
                  ElementKind.CONNECTOR,
                  SHOP,
                  Map.of("sourceId", API_PORT, "targetId", port),
                  null),
              MoveViews.of(Set.of(Ids.of("shop:node:s/Inventory")), 0, 10)));
      desktop.save();
    }
    assertEquals(modelFiles(desktopDir), modelFiles(agentDir));
  }
}
