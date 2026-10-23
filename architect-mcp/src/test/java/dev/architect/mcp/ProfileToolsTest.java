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

/**
 * Profiles for agents (ADR 0008 §5): discovery, applied stereotypes, edits equal to the desktop.
 */
class ProfileToolsTest {
  @TempDir Path temp;

  @Test
  @SuppressWarnings("unchecked")
  void readOnlyAgentsDiscoverProfileKindsAndAppliedStereotypes() throws Exception {
    var dir = shop(temp.resolve("shop"));
    var before = everything(dir);
    var tools =
        new ModelTools(ModelSource.diskSnapshot(dir), AccessMode.READ_ONLY, new ActivityLog());
    var agent = new AgentClient("r", "Reader", AccessMode.READ_ONLY);

    var supported =
        (Map<String, Object>) tools.call(agent, "get_model_info", Map.of()).get("supported");
    var kinds = new HashMap<Object, Map<String, Object>>();
    for (var k : (List<Map<String, Object>>) supported.get("elementKinds"))
      kinds.put(k.get("kind"), k);
    assertEquals(List.of("Profile"), kinds.get("Stereotype").get("owners"));
    assertTrue(((List<?>) kinds.get("Attribute").get("owners")).contains("Stereotype"));
    assertTrue(((List<?>) kinds.get("StereotypeApplication").get("owners")).contains("Class"));
    assertFalse(((List<?>) kinds.get("StereotypeApplication").get("owners")).contains("Profile"));
    assertEquals(
        List.of("stereotypeId", "documentation", "values[<tagDefinitionId>]"),
        ((List<Map<String, Object>>) kinds.get("StereotypeApplication").get("properties"))
            .stream().map(p -> p.get("name")).toList());
    assertEquals(
        List.of("name", "metaclasses", "documentation"),
        ((List<Map<String, Object>>) kinds.get("Stereotype").get("properties"))
            .stream().map(p -> p.get("name")).toList());
    var metaclasses = (List<?>) ((Map<String, Object>) supported.get("values")).get("metaclasses");
    assertTrue(metaclasses.containsAll(List.of("Class", "Component", "UseCase")));
    assertFalse(metaclasses.contains("Stereotype"));

    var elements =
        rows(
            tools.call(
                agent,
                "get_elements",
                args(
                    "ids",
                    List.of(ORDER.toString(), ORDER_ENTITY.toString(), I_ORDERS.toString()))));
    assertEquals(
        List.of(
            Map.of(
                "applicationId",
                ORDER_ENTITY.toString(),
                "stereotypeId",
                ENTITY.toString(),
                "name",
                "Entity",
                "values",
                Map.of("table", "orders"))),
        elements.get(0).get("appliedStereotypes"));
    var record = (Map<String, Object>) elements.get(1).get("record");
    assertEquals(Map.of(TABLE_TAG.toString(), "orders"), record.get("values"));
    assertFalse(elements.get(2).containsKey("appliedStereotypes"));
    assertEquals(0, rows(tools.call(agent, "validate_model", Map.of())).size());
    fails("ACCESS_DENIED", () -> tools.call(agent, "apply_change_set", Map.of()));
    assertEquals(before, everything(dir), "read-only analysis changes nothing");
  }

  @Test
  void agentsDefineAndApplyStereotypesLikeTheDesktop() throws Exception {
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
                          "s",
                          "Stereotype",
                          PROFILE.toString(),
                          args("name", "Api", "metaclasses", List.of("Interface", "Component"))),
                      create(
                          "t",
                          "Attribute",
                          "$s",
                          args("name", "version", "typeId", TEXT.toString())),
                      create(
                          "x",
                          "StereotypeApplication",
                          I_ORDERS.toString(),
                          args("stereotypeId", "$s", "values[$t]", "v1")),
                      args(
                          "op",
                          "update",
                          "id",
                          ORDER_ENTITY.toString(),
                          "properties",
                          args("values[" + AUDITED_TAG + "]", "true"))),
                  "expectedRevision",
                  session.state().revision(),
                  "idempotencyKey",
                  "k1"));
      assertEquals("applied", result.get("outcome"), result.toString());
      ids = (Map<?, ?>) result.get("ids");
      // A value for another stereotype's tag is rejected atomically.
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
                                  ORDER_ENTITY.toString(),
                                  "properties",
                                  args("values[" + ids.get("t") + "]", "v2"))),
                          "idempotencyKey",
                          "k2",
                          "expectedRevision",
                          session.state().revision())));
      assertTrue(
          rejected.getMessage().contains("TAG_DEFINITION_OUT_OF_SCOPE"), rejected.getMessage());
      tools.call(agent, "save_model", args("idempotencyKey", "save"));
    }
    try (var desktop = ModelSession.open(desktopDir)) {
      var stereotype = id(ids, "s");
      var version = id(ids, "t");
      desktop.execute(
          "Desktop",
          List.of(
              new CreateElement(
                  stereotype,
                  ElementKind.STEREOTYPE,
                  PROFILE,
                  Map.of(
                      "name",
                      "Api",
                      "metaclasses",
                      Set.of(ElementKind.INTERFACE, ElementKind.COMPONENT)),
                  null),
              new CreateElement(
                  version,
                  ElementKind.ATTRIBUTE,
                  stereotype,
                  Map.of("name", "version", "typeId", TEXT),
                  null),
              new CreateElement(
                  id(ids, "x"),
                  ElementKind.STEREOTYPE_APPLICATION,
                  I_ORDERS,
                  Map.of(
                      "stereotypeId",
                      stereotype,
                      ElementProperties.tagValueProperty(version),
                      "v1"),
                  null),
              new SetProperty(
                  ORDER_ENTITY, ElementProperties.tagValueProperty(AUDITED_TAG), "true")));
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
