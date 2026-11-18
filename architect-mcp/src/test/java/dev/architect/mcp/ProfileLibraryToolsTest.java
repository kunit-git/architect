package dev.architect.mcp;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.application.ApplicationRuntime;
import dev.architect.application.ModelSessions;
import dev.architect.application.OpenModels;
import dev.architect.interchange.uml.UmlXmi;
import dev.architect.profile.uml.UmlSamples;
import dev.architect.project.Project;
import java.nio.file.Path;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * An agent reads the profiles of a project and extends bundled UML with a profile of its own, then
 * moves a UML model to it (docs/mcp.md, docs/profile-editing.md).
 */
class ProfileLibraryToolsTest {
  static final ApplicationRuntime RUNTIME =
      new ApplicationRuntime(
          UmlSamples.capabilities(), dev.architect.interchange.FormatCatalog.of(UmlXmi.INSTANCE));
  static final String PAYMENTS = "com.example.payments";

  @TempDir Path temp;
  final AgentClient writer = new AgentClient("w", "Writer", AccessMode.READ_WRITE);
  final AgentClient reader = new AgentClient("r", "Reader", AccessMode.READ_ONLY);

  Project project() throws Exception {
    var shop = UmlSamples.write(temp.resolve("outside/shop"), UmlSamples.shop());
    return Project.create(temp.resolve("p"), "P")
        .importModel(shop, RUNTIME.capabilities())
        .project();
  }

  static String code(Runnable call) {
    return assertThrows(ToolError.class, call::run).code();
  }

  @SuppressWarnings("unchecked")
  static List<Map<String, Object>> list(Map<String, Object> result, String key) {
    return (List<Map<String, Object>>) result.get(key);
  }

  /** The newest listed version of {@code id}: versions are listed in ascending order. */
  static Optional<Map<String, Object>> profile(Map<String, Object> listing, String id) {
    return list(listing, "profiles").stream()
        .filter(p -> id.equals(p.get("id")))
        .reduce((a, b) -> b);
  }

  static final List<Map<String, Object>> MICROSERVICE =
      List.of(
          Map.of(
              "op",
              "put",
              "kind",
              "stereotype",
              "definition",
              Map.of(
                  "id",
                  "Microservice",
                  "label",
                  "Microservice",
                  "specializes",
                  List.of("org.architect.uml:Component"),
                  "properties",
                  List.of(Map.of("key", "team", "label", "Owning team", "type", "text")))));

  @Test
  void anAgentExtendsUmlWithAProfileOfItsOwn() throws Exception {
    var host = new ProjectHosts.Live(new OpenModels(project(), new ModelSessions(RUNTIME)));
    try (host) {
      var tools = new ProjectTools(host, AccessMode.READ_WRITE, new ActivityLog(), RUNTIME);
      var readOnly = tools.specs(AccessMode.READ_ONLY).stream().map(McpTools.Spec::id).toList();
      assertTrue(readOnly.containsAll(List.of("list_profiles", "get_profile")));
      assertFalse(readOnly.contains("create_profile"));

      // The bundled UML profile is listed and readable, file by file.
      var listing = tools.call(reader, "list_profiles", Map.of());
      var uml = profile(listing, "org.architect.uml").orElseThrow();
      assertEquals(true, uml.get("bundled"));
      var umlVersion = (String) uml.get("version");
      var umlPackage = tools.call(reader, "get_profile", Map.of("profile", "org.architect.uml"));
      var component =
          list(umlPackage, "definitions").stream()
              .filter(d -> "Component".equals(d.get("id")))
              .findFirst()
              .orElseThrow();
      assertEquals("stereotype", component.get("kind"));
      assertNull(umlPackage.get("files"), "files only on request");
      var read =
          tools.call(
              reader,
              "get_profile",
              Map.of(
                  "profile",
                  "org.architect.uml",
                  "paths",
                  List.of(component.get("path"), "no/such.json")));
      var files = (Map<?, ?>) read.get("files");
      assertEquals("Component", ((Map<?, ?>) files.get(component.get("path"))).get("id"));
      assertEquals(List.of("no/such.json"), read.get("missing"));
      assertEquals(
          "NOT_FOUND", code(() -> tools.call(reader, "get_profile", Map.of("profile", PAYMENTS))));

      // Creating needs write access; a dry run checks without adding.
      var create =
          Map.<String, Object>of(
              "profile",
              PAYMENTS,
              "label",
              "Payments",
              "base",
              "org.architect.uml",
              "edits",
              MICROSERVICE);
      assertEquals("ACCESS_DENIED", code(() -> tools.call(reader, "create_profile", create)));
      var dry = new LinkedHashMap<>(create);
      dry.put("dryRun", true);
      var checked = tools.call(writer, "create_profile", dry);
      assertEquals(true, checked.get("ok"), checked.toString());
      assertEquals(false, checked.get("added"));
      assertEquals("org.architect.uml@" + umlVersion, checked.get("base"));
      assertTrue(profile(tools.call(reader, "list_profiles", Map.of()), PAYMENTS).isEmpty());

      var created = tools.call(writer, "create_profile", create);
      assertEquals(true, created.get("added"), created.toString());
      assertEquals("1.0.0", created.get("version"));
      assertEquals(
          List.of(Map.of("kind", "stereotype", "id", "Microservice")), created.get("definitions"));
      var payments = profile(tools.call(reader, "list_profiles", Map.of()), PAYMENTS).orElseThrow();
      assertEquals(false, payments.get("bundled"));
      assertEquals(List.of("org.architect.uml@" + umlVersion), payments.get("dependencies"));
      var definition =
          tools.call(
              reader,
              "get_profile",
              Map.of("profile", PAYMENTS, "paths", List.of("stereotypes/microservice.json")));
      assertEquals(
          List.of("org.architect.uml:Component"),
          ((Map<?, ?>) ((Map<?, ?>) definition.get("files")).get("stereotypes/microservice.json"))
              .get("specializes"));

      // The ID is taken now, and bundled IDs are reserved.
      var again = tools.call(writer, "create_profile", create);
      assertEquals(false, again.get("ok"));
      assertEquals(false, again.get("added"));
      assertEquals("PROFILE_EXISTS", list(again, "problems").getFirst().get("code"));
      var reserved = new LinkedHashMap<>(create);
      reserved.put("profile", "org.architect.payments");
      assertEquals("INVALID_EDIT", code(() -> tools.call(writer, "create_profile", reserved)));

      // The UML model can adopt the extension, and a new model can select it.
      tools.call(reader, "open_model", Map.of("model", "Shop"));
      var plan = tools.call(writer, "plan_profile_upgrade", Map.of("profile", PAYMENTS));
      assertEquals(true, plan.get("ok"), plan.toString());
      var model =
          tools.call(writer, "create_model", Map.of("name", "Payments", "profile", PAYMENTS));
      assertTrue(
          ((String) ((Map<?, ?>) model.get("model")).get("profile")).startsWith(PAYMENTS + "@"));
    }
  }
}
