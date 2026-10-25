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

/** Interaction modeling for agents (ADR 0008 §11): discovery and edits equal to the desktop. */
class InteractionToolsTest {
  static final UUID AUTHORIZED = Ids.of("shop:message:Checkout.authorized");

  @TempDir Path temp;

  @Test
  @SuppressWarnings("unchecked")
  void readOnlyAgentsDiscoverInteractionKindsAndTheSharedOrder() throws Exception {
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
    assertEquals(List.of("Interaction"), kinds.get("Lifeline").get("owners"));
    // A message is owned by its source lifeline (ADR 0009), among an enclosing one's fragments.
    assertEquals(List.of("Lifeline"), kinds.get("Message").get("owners"));
    assertEquals(true, kinds.get("Message").get("relationship"));
    assertEquals(true, kinds.get("Message").get("ordered"));
    assertEquals(
        List.of("CombinedFragment", "Message"), kinds.get("CombinedFragment").get("orderedWith"));
    assertNull(kinds.get("Attribute").get("orderedWith"));
    assertEquals(
        List.of("name", "messageSort", "enclosingId", "targetId", "documentation"),
        ((List<Map<String, Object>>) kinds.get("Message").get("properties"))
            .stream().map(p -> p.get("name")).toList());
    assertTrue(((List<?>) supported.get("diagramKinds")).contains("SequenceDiagram"));
    assertTrue(((List<?>) supported.get("diagramOwners")).contains("Interaction"));
    assertTrue(((List<?>) supported.get("nodeKinds")).contains("Lifeline"));
    assertFalse(((List<?>) supported.get("nodeKinds")).contains("InteractionOperand"));
    var values = (Map<String, Object>) supported.get("values");
    assertEquals(
        Arrays.stream(MessageSort.values()).map(MessageSort::jsonName).toList(),
        values.get("messageSort"));
    assertFalse(((List<?>) values.get("interactionOperator")).contains("ignore"));

    var relationships =
        rows(tools.call(agent, "get_relationships", args("id", ORDER_LIFELINE.toString())));
    assertEquals(3, relationships.size(), relationships.toString());
    assertTrue(relationships.stream().allMatch(r -> r.get("kind").equals("Message")));
    assertFalse(
        rows(tools.call(agent, "get_diagram", args("id", SEQUENCE_DIAGRAM.toString()))).isEmpty());
    assertEquals(0, rows(tools.call(agent, "validate_model", Map.of())).size());
    assertEquals(before, everything(dir), "read-only analysis changes nothing");
  }

  @Test
  void agentsModelInteractionsLikeTheDesktop() throws Exception {
    var agentDir = shop(temp.resolve("agent"));
    var desktopDir = shop(temp.resolve("desktop"));
    Map<?, ?> ids;
    try (var session = ModelSession.open(agentDir)) {
      var tools =
          new ModelTools(ModelSource.live(session, "s"), AccessMode.READ_WRITE, new ActivityLog());
      var agent = new AgentClient("a", "Agent", AccessMode.READ_WRITE);
      var after = args("anchor", "after", "siblingId", AUTHORIZED.toString());
      var result =
          tools.call(
              agent,
              "apply_change_set",
              args(
                  "operations",
                  List.of(
                      create(
                          "opt",
                          "CombinedFragment",
                          CHECKOUT.toString(),
                          args("interactionOperator", "opt"),
                          after),
                      create("op", "InteractionOperand", "$opt", args("guard", "gift"), null),
                      create(
                          "wrap",
                          "Message",
                          SERVICE_LIFELINE.toString(),
                          args(
                              "enclosingId",
                              "$op",
                              "targetId",
                              ORDER_LIFELINE.toString(),
                              "name",
                              "wrap()",
                              "messageSort",
                              "asynchSignal"),
                          null),
                      args(
                          "op",
                          "add_node",
                          "alias",
                          "view",
                          "diagramId",
                          SEQUENCE_DIAGRAM.toString(),
                          "elementId",
                          "$opt",
                          "x",
                          200,
                          "y",
                          300)),
                  "expectedRevision",
                  session.state().revision(),
                  "idempotencyKey",
                  "k1"));
      assertEquals("applied", result.get("outcome"), result.toString());
      ids = (Map<?, ?>) result.get("ids");
      tools.call(agent, "save_model", args("idempotencyKey", "save"));
    }
    try (var desktop = ModelSession.open(desktopDir)) {
      var opt = id(ids, "opt");
      var operand = id(ids, "op");
      desktop.execute(
          "Desktop",
          List.of(
              new CreateElement(
                  opt,
                  ElementKind.COMBINED_FRAGMENT,
                  CHECKOUT,
                  Map.of("interactionOperator", InteractionOperator.OPT),
                  Placement.after(AUTHORIZED)),
              new CreateElement(
                  operand, ElementKind.INTERACTION_OPERAND, opt, Map.of("guard", "gift"), null),
              new CreateElement(
                  id(ids, "wrap"),
                  ElementKind.MESSAGE,
                  SERVICE_LIFELINE,
                  Map.of(
                      "enclosingId",
                      operand,
                      "targetId",
                      ORDER_LIFELINE,
                      "name",
                      "wrap()",
                      "messageSort",
                      MessageSort.ASYNCH_SIGNAL),
                  null),
              AddNode.defaultSize(id(ids, "view"), SEQUENCE_DIAGRAM, opt, Point.of(200, 300))));
      desktop.save();
    }
    assertEquals(modelFiles(desktopDir), modelFiles(agentDir));
  }

  private static Map<String, Object> create(
      String alias,
      String kind,
      String owner,
      Map<String, Object> properties,
      Map<String, Object> placement) {
    var op =
        args(
            "op",
            "create",
            "alias",
            alias,
            "kind",
            kind,
            "ownerId",
            owner,
            "properties",
            properties);
    if (placement != null) {
      op = new LinkedHashMap<>(op);
      op.put("placement", placement);
    }
    return op;
  }

  private static UUID id(Map<?, ?> ids, String alias) {
    return UUID.fromString((String) ids.get(alias));
  }
}
