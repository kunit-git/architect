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

/** Deployment modeling for agents (ADR 0008 §8): discovery and edits equal to the desktop. */
class DeploymentToolsTest {
  @TempDir Path temp;

  @Test
  @SuppressWarnings("unchecked")
  void readOnlyAgentsDiscoverDeploymentKindsAndRelationships() throws Exception {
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
        List.of("Device", "ExecutionEnvironment", "Node"), kinds.get("Deployment").get("owners"));
    assertEquals(
        List.of("Device", "ExecutionEnvironment", "Model", "Node", "Package"),
        kinds.get("ExecutionEnvironment").get("owners"));
    assertEquals(true, kinds.get("CommunicationPath").get("relationship"));
    assertEquals(
        List.of("name", "visibility", "fileName", "documentation"),
        ((List<Map<String, Object>>) kinds.get("Artifact").get("properties"))
            .stream().map(p -> p.get("name")).toList());
    assertTrue(((List<?>) supported.get("diagramKinds")).contains("DeploymentDiagram"));
    assertTrue(((List<?>) supported.get("nodeKinds")).contains("Device"));

    var relationships =
        rows(tools.call(agent, "get_relationships", args("id", SHOP_JAR.toString())));
    assertEquals(
        Set.of("Deployment", "Manifestation"),
        new HashSet<>(relationships.stream().map(r -> r.get("kind")).toList()));
    assertFalse(
        rows(tools.call(agent, "get_diagram", args("id", DEPLOYMENT_DIAGRAM.toString())))
            .isEmpty());
    assertEquals(0, rows(tools.call(agent, "validate_model", Map.of())).size());
    assertEquals(before, everything(dir), "read-only analysis changes nothing");
  }

  @Test
  void agentsModelDeploymentsLikeTheDesktop() throws Exception {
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
                      create("n", "Node", DEPLOYMENT.toString(), args("name", "Cache server")),
                      create("e", "ExecutionEnvironment", "$n", args("name", "Redis")),
                      create(
                          "a",
                          "Artifact",
                          DEPLOYMENT.toString(),
                          args("name", "cache.conf", "fileName", "redis.conf")),
                      create("d", "Deployment", "$e", args("deployedArtifactId", "$a")),
                      create(
                          "p",
                          "CommunicationPath",
                          DEPLOYMENT.toString(),
                          args("sourceId", APP_SERVER.toString(), "targetId", "$n"))),
                  "expectedRevision",
                  session.state().revision(),
                  "idempotencyKey",
                  "k1"));
      assertEquals("applied", result.get("outcome"), result.toString());
      ids = (Map<?, ?>) result.get("ids");
      tools.call(agent, "save_model", args("idempotencyKey", "save"));
    }
    try (var desktop = ModelSession.open(desktopDir)) {
      var node = id(ids, "n");
      var environment = id(ids, "e");
      var artifact = id(ids, "a");
      desktop.execute(
          "Desktop",
          List.of(
              new CreateElement(
                  node, ElementKind.NODE, DEPLOYMENT, Map.of("name", "Cache server"), null),
              new CreateElement(
                  environment,
                  ElementKind.EXECUTION_ENVIRONMENT,
                  node,
                  Map.of("name", "Redis"),
                  null),
              new CreateElement(
                  artifact,
                  ElementKind.ARTIFACT,
                  DEPLOYMENT,
                  Map.of("name", "cache.conf", "fileName", "redis.conf"),
                  null),
              new CreateElement(
                  id(ids, "d"),
                  ElementKind.DEPLOYMENT,
                  environment,
                  Map.of("deployedArtifactId", artifact),
                  null),
              new CreateElement(
                  id(ids, "p"),
                  ElementKind.COMMUNICATION_PATH,
                  DEPLOYMENT,
                  Map.of("sourceId", APP_SERVER, "targetId", node),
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
