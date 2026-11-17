package dev.architect.mcp;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.application.ApplicationRuntime;
import dev.architect.application.ModelSessions;
import dev.architect.application.OpenModels;
import dev.architect.profiles.Capabilities;
import dev.architect.project.Project;
import dev.architect.storage.GenericStore;
import dev.architect.testkit.ServicesModel;
import dev.architect.testkit.TestProfiles;
import java.nio.file.Path;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The tools of a project (docs/mcp.md): an agent lists, creates, opens and closes models, and every
 * model tool names the open model it acts on.
 */
class ProjectToolsTest {
  static final ApplicationRuntime RUNTIME = ApplicationRuntime.standard();

  @TempDir Path temp;
  final AgentClient writer = new AgentClient("w", "Writer", AccessMode.READ_WRITE);
  final AgentClient reader = new AgentClient("r", "Reader", AccessMode.READ_ONLY);

  /** A project holding the services landscape; its custom profile is in the library. */
  Project project() throws Exception {
    var source = temp.resolve("outside/landscape");
    try (var store = GenericStore.create(source, ServicesModel.build())) {}
    return Project.create(temp.resolve("p"), "P")
        .importModel(source, Capabilities.none())
        .project();
  }

  static String code(Runnable call) {
    return assertThrows(ToolError.class, call::run).code();
  }

  @SuppressWarnings("unchecked")
  static List<Map<String, Object>> models(Map<String, Object> listing) {
    return (List<Map<String, Object>>) listing.get("models");
  }

  @Test
  void anAgentCreatesOpensEditsAndClosesModelsOfTheProject() throws Exception {
    var host = new ProjectHosts.Live(new OpenModels(project(), new ModelSessions(RUNTIME)));
    try (host) {
      var tools = new ProjectTools(host, AccessMode.READ_WRITE, new ActivityLog(), RUNTIME);
      var names = tools.specs(AccessMode.READ_WRITE).stream().map(McpTools.Spec::id).toList();
      assertTrue(
          names.containsAll(List.of("list_models", "open_model", "create_model", "close_model")));
      assertTrue(
          tools.specs(AccessMode.READ_WRITE).stream()
              .filter(s -> s.id().equals("get_items"))
              .allMatch(s -> s.schema().contains("\"model\": {")),
          "model tools take a model argument");

      var listing = tools.call(reader, "list_models", Map.of());
      assertEquals("P", ((Map<?, ?>) listing.get("project")).get("name"));
      assertEquals(1, models(listing).size());
      assertEquals("Shop landscape", models(listing).getFirst().get("name"));
      assertEquals(false, models(listing).getFirst().get("open"));
      assertEquals("MODEL_NOT_OPEN", code(() -> tools.call(reader, "get_model_info", Map.of())));

      // Open one: model tools act on it without naming it.
      var opened = tools.call(reader, "open_model", Map.of("model", "Shop landscape"));
      assertEquals(ServicesModel.MODEL.toString(), ((Map<?, ?>) opened.get("model")).get("id"));
      var info = tools.call(reader, "get_model_info", Map.of());
      assertEquals(ServicesModel.MODEL.toString(), info.get("modelId"));

      // Create a second one from the project's library; then the model must be named.
      assertEquals(
          "ACCESS_DENIED",
          code(
              () ->
                  tools.call(
                      reader,
                      "create_model",
                      Map.of("name", "Search", "profile", TestProfiles.SERVICES))));
      var created =
          tools.call(
              writer, "create_model", Map.of("name", "Search", "profile", TestProfiles.SERVICES));
      var search = (String) ((Map<?, ?>) created.get("model")).get("id");
      assertEquals("MODEL_REQUIRED", code(() -> tools.call(reader, "get_model_info", Map.of())));
      assertEquals(
          "NOT_FOUND",
          code(() -> tools.call(reader, "get_model_info", Map.of("model", "no such model"))));

      // A change set in Search references the landscape's team; saving shows Search's new
      // element to the landscape.
      var searchInfo = tools.call(reader, "get_model_info", Map.of("model", "Search"));
      var applied =
          tools.call(
              writer,
              "apply_change_set",
              Map.of(
                  "model",
                  search,
                  "operations",
                  List.of(
                      Map.of(
                          "op",
                          "create",
                          "alias",
                          "svc",
                          "stereotype",
                          TestProfiles.SERVICES + ":Team",
                          "ownerId",
                          search,
                          "values",
                          Map.of("name", "Search team"))),
                  "expectedSessionId",
                  searchInfo.get("sessionId"),
                  "expectedRevision",
                  searchInfo.get("revision"),
                  "idempotencyKey",
                  "k1"));
      assertEquals("applied", applied.get("outcome"), applied.toString());
      assertEquals(search, applied.get("modelId"));
      assertEquals(
          true,
          models(tools.call(reader, "list_models", Map.of())).stream()
              .filter(m -> m.get("id").equals(search))
              .findFirst()
              .orElseThrow()
              .get("dirty"));

      // A model with unsaved changes is never closed.
      assertEquals(
          "UNSAVED_CHANGES",
          code(() -> tools.call(reader, "close_model", Map.of("model", search))));
      var landscape = host.models().get(ServicesModel.MODEL).orElseThrow();
      assertTrue(
          landscape.state().foreign().all().stream()
              .noneMatch(
                  f -> f.modelName().equals("Search") && !f.item().id().toString().equals(search)),
          "an unsaved element is not seen by the other model");
      tools.call(writer, "save_model", Map.of("model", search));
      assertTrue(
          landscape.state().foreign().all().stream()
              .anyMatch(
                  f -> f.modelName().equals("Search") && !f.item().id().toString().equals(search)),
          "saving shows it");

      var closed = tools.call(reader, "close_model", Map.of("model", search));
      assertEquals(true, closed.get("closed"));
      assertFalse(host.models().isOpen(UUID.fromString(search)));
      assertEquals(
          ServicesModel.MODEL.toString(),
          tools.call(reader, "get_model_info", Map.of()).get("modelId"));
      assertEquals(false, tools.call(reader, "close_model", Map.of("model", search)).get("closed"));
    }
  }

  @Test
  void aReadOnlyServerOpensDiskSnapshotsAndCannotCreate() throws Exception {
    var project = project();
    var tools =
        new ProjectTools(
            new ProjectHosts.Disk(project, RUNTIME),
            AccessMode.READ_ONLY,
            new ActivityLog(),
            RUNTIME);
    var names = tools.specs(AccessMode.READ_WRITE).stream().map(McpTools.Spec::id).toList();
    assertFalse(names.contains("create_model"));
    assertFalse(names.contains("apply_change_set"));
    tools.call(reader, "open_model", Map.of("model", ServicesModel.MODEL.toString()));
    assertEquals(
        ServicesModel.MODEL.toString(),
        tools.call(reader, "get_model_info", Map.of()).get("modelId"));
    assertEquals(
        "ACCESS_DENIED",
        code(
            () ->
                tools.call(
                    writer,
                    "create_model",
                    Map.of("name", "X", "profile", TestProfiles.SERVICES))));
  }

  @Test
  void theModelArgumentIsAddedToEverySchema() {
    assertEquals(
        "{\"properties\": {" + ProjectTools.MODEL_ARG + "}}",
        ProjectTools.withModel("{\"properties\": {}}"));
    assertEquals(
        "{\"properties\": {" + ProjectTools.MODEL_ARG + ", \"a\": 1}}",
        ProjectTools.withModel("{\"properties\": {\"a\": 1}}"));
  }
}
