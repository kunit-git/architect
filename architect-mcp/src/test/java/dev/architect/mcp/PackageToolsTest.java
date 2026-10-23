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
 * Package imports and merges for agents (ADR 0008 §7): discovery and edits equal to the desktop.
 */
class PackageToolsTest {
  @TempDir Path temp;

  @Test
  @SuppressWarnings("unchecked")
  void readOnlyAgentsDiscoverImportAndMergeKindsAndRelationships() throws Exception {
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
    assertEquals(List.of("Model", "Package"), kinds.get("PackageImport").get("owners"));
    assertEquals(true, kinds.get("PackageMerge").get("relationship"));
    assertEquals(
        List.of("importedPackageId", "visibility", "documentation"),
        ((List<Map<String, Object>>) kinds.get("PackageImport").get("properties"))
            .stream().map(p -> p.get("name")).toList());
    assertTrue(((List<?>) supported.get("diagramKinds")).contains("PackageDiagram"));

    var relationships = rows(tools.call(agent, "get_relationships", args("id", DOMAIN.toString())));
    assertEquals(
        Set.of(INTERFACES_IMPORT_DOMAIN.toString(), COMPONENTS_ACCESS_DOMAIN.toString()),
        new HashSet<>(
            relationships.stream()
                .filter(r -> "PackageImport".equals(r.get("kind")))
                .map(r -> r.get("id"))
                .toList()));
    assertFalse(
        rows(tools.call(agent, "get_diagram", args("id", PACKAGE_DIAGRAM.toString()))).isEmpty());
    assertEquals(0, rows(tools.call(agent, "validate_model", Map.of())).size());
    assertEquals(before, everything(dir), "read-only analysis changes nothing");
  }

  @Test
  void agentsModelPackageDependenciesLikeTheDesktop() throws Exception {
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
                      create("p", "Package", MODEL.toString(), args("name", "Reporting")),
                      create(
                          "i",
                          "PackageImport",
                          "$p",
                          args("importedPackageId", DOMAIN.toString(), "visibility", "private")),
                      create(
                          "m",
                          "PackageMerge",
                          "$p",
                          args("mergedPackageId", INTERFACES.toString())),
                      args(
                          "op",
                          "create_diagram",
                          "alias",
                          "d",
                          "ownerId",
                          "$p",
                          "diagramKind",
                          "PackageDiagram",
                          "name",
                          "Reporting packages")),
                  "expectedRevision",
                  session.state().revision(),
                  "idempotencyKey",
                  "k1"));
      assertEquals("applied", result.get("outcome"), result.toString());
      ids = (Map<?, ?>) result.get("ids");
      // A protected import is rejected atomically.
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
                                  ids.get("i"),
                                  "properties",
                                  args("visibility", "protected"))),
                          "idempotencyKey",
                          "k2",
                          "expectedRevision",
                          session.state().revision())));
      assertTrue(rejected.getMessage().contains("public or private"), rejected.getMessage());
      tools.call(agent, "save_model", args("idempotencyKey", "save"));
    }
    try (var desktop = ModelSession.open(desktopDir)) {
      var reporting = id(ids, "p");
      desktop.execute(
          "Desktop",
          List.of(
              new CreateElement(
                  reporting, ElementKind.PACKAGE, MODEL, Map.of("name", "Reporting"), null),
              new CreateElement(
                  id(ids, "i"),
                  ElementKind.PACKAGE_IMPORT,
                  reporting,
                  Map.of("importedPackageId", DOMAIN, "visibility", Visibility.PRIVATE),
                  null),
              new CreateElement(
                  id(ids, "m"),
                  ElementKind.PACKAGE_MERGE,
                  reporting,
                  Map.of("mergedPackageId", INTERFACES),
                  null),
              new CreateDiagram(
                  id(ids, "d"), reporting, DiagramKind.PACKAGE_DIAGRAM, "Reporting packages")));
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
