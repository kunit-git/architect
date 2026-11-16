package dev.architect.mcp;

import static dev.architect.testkit.ServicesModel.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.application.ApplicationRuntime;
import dev.architect.commands.generic.Session;
import dev.architect.model.generic.Value;
import dev.architect.storage.GenericReader;
import dev.architect.storage.GenericStore;
import dev.architect.testkit.DirectoryContents;
import dev.architect.testkit.ServicesModel;
import io.modelcontextprotocol.spec.McpSchema;
import java.nio.file.*;
import java.time.Clock;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * An agent models with the file-defined services profile through MCP (docs/mcp.md, milestone 3):
 * discovery comes from the profile catalog, edits are typed operations on profile IDs decoded
 * against its descriptors, and results carry the environment digest used for stale checks and
 * preview tokens.
 */
class ProfileToolsTest {
  @TempDir Path temp;
  final AgentClient reader = new AgentClient("r", "Reader", AccessMode.READ_ONLY);
  final AgentClient writer = new AgentClient("w", "Writer", AccessMode.READ_WRITE);

  Path model() throws Exception {
    var dir = temp.resolve("landscape");
    try (var store = GenericStore.create(dir, ServicesModel.build())) {}
    return dir;
  }

  static Map<String, Object> args(Object... pairs) {
    var out = new LinkedHashMap<String, Object>();
    for (int i = 0; i < pairs.length; i += 2) out.put((String) pairs[i], pairs[i + 1]);
    return out;
  }

  static ProfileTools live(Session session) {
    return new ProfileTools(
        ProfileSource.live(session, "standalone-session"),
        AccessMode.READ_WRITE,
        new ActivityLog(),
        ApplicationRuntime.standard());
  }

  @Test
  void nodePositionsSurviveDefaultSizingAndEarlierDiagramAliases() throws Exception {
    var dir = model();
    UUID top, nested, sized;
    try (var session = Session.open(dir)) {
      var tools = live(session);
      var operations =
          List.of(
              args(
                  "op",
                  "create_diagram",
                  "alias",
                  "map",
                  "diagramType",
                  "com.example.services:ServiceMap",
                  "ownerId",
                  MODEL.toString(),
                  "name",
                  "New map"),
              args(
                  "op",
                  "add_node",
                  "alias",
                  "top",
                  "diagramId",
                  "$map",
                  "itemId",
                  LEDGER.toString(),
                  "x",
                  150,
                  "y",
                  250),
              args(
                  "op",
                  "add_node",
                  "alias",
                  "nested",
                  "diagramId",
                  MAP.toString(),
                  "itemId",
                  LEDGER.toString(),
                  "parentId",
                  PAYMENTS_NODE.toString(),
                  "x",
                  20,
                  "y",
                  40),
              args(
                  "op",
                  "add_node",
                  "alias",
                  "sized",
                  "diagramId",
                  "$map",
                  "itemId",
                  LEDGER.toString(),
                  "x",
                  300,
                  "y",
                  400,
                  "width",
                  200,
                  "height",
                  120));
      assertEquals(
          "valid",
          tools.call(writer, "preview_change_set", args("operations", operations)).get("outcome"));
      var result =
          tools.call(
              writer,
              "apply_change_set",
              args(
                  "operations",
                  operations,
                  "expectedSessionId",
                  session.state().sessionId().toString(),
                  "expectedRevision",
                  session.state().revision(),
                  "idempotencyKey",
                  "positions"));
      var ids = (Map<?, ?>) result.get("ids");
      top = UUID.fromString((String) ids.get("top"));
      nested = UUID.fromString((String) ids.get("nested"));
      sized = UUID.fromString((String) ids.get("sized"));
      tools.call(writer, "save_model", Map.of());
    }
    var snapshot = GenericReader.load(dir).snapshot();
    assertEquals(
        dev.architect.model.Bounds.of(150, 250, 160, 90), snapshot.nodes().get(top).bounds());
    assertEquals(
        dev.architect.model.Bounds.of(20, 40, 160, 90), snapshot.nodes().get(nested).bounds());
    assertEquals(PAYMENTS_NODE, snapshot.nodes().get(nested).parentId());
    assertEquals(
        dev.architect.model.Bounds.of(300, 400, 200, 120), snapshot.nodes().get(sized).bounds());
  }

  @Test
  void discoveryDescribesTheSelectedProfileAndADiskSnapshotIsReadOnly() throws Exception {
    var dir = model();
    var before = DirectoryContents.read(dir);
    var tools =
        new ProfileTools(
            ProfileSource.disk(dir, ApplicationRuntime.standard()),
            AccessMode.READ_ONLY,
            new ActivityLog(),
            ApplicationRuntime.standard());
    var info = tools.call(reader, "get_model_info", Map.of());
    var profile = (Map<?, ?>) info.get("profile");
    assertEquals("com.example.services", profile.get("id"));
    assertEquals(info.get("environment"), profile.get("environment"));
    var catalog = (Map<?, ?>) info.get("catalog");
    var stereotypes = (List<?>) catalog.get("stereotypes");
    assertTrue(
        stereotypes.stream()
            .anyMatch(s -> ((Map<?, ?>) s).get("id").equals("com.example.services:DependsOn")));
    assertEquals("disk-snapshot", ((Map<?, ?>) info.get("access")).get("source"));
    assertTrue(
        tools.specs(AccessMode.READ_WRITE).stream()
            .noneMatch(s -> s.id().equals("apply_change_set")),
        "a disk snapshot never lists mutations");
    var denied =
        assertThrows(
            ToolError.class,
            () -> tools.call(reader, "apply_change_set", args("operations", List.of())));
    assertEquals("ACCESS_DENIED", denied.code());

    var children = tools.call(reader, "list_children", Map.of());
    var names =
        ((List<?>) children.get("items")).stream().map(i -> ((Map<?, ?>) i).get("name")).toList();
    assertTrue(names.containsAll(List.of("Payments", "Platform", "Invoices")), names.toString());
    var diagram = tools.call(reader, "get_diagram", args("id", MAP.toString()));
    assertEquals(4, ((List<?>) diagram.get("nodes")).size());
    assertEquals(List.of(), diagram.get("problems"));
    var svg =
        (String) tools.call(reader, "export_diagram_svg", args("id", MAP.toString())).get("svg");
    assertTrue(svg.contains("<title>Service Billing, tier core</title>"));
    var usages = tools.call(reader, "find_usages", args("id", LEDGER.toString()));
    assertFalse(((List<?>) usages.get("connectionEnds")).isEmpty());
    assertEquals(
        Set.of(),
        DirectoryContents.changedPaths(before, DirectoryContents.read(dir)),
        "reading never writes");
  }

  @Test
  void anAgentModelsWithPaletteToolsConnectionsAndStructuredValuesThenSaves() throws Exception {
    var dir = model();
    try (var session = Session.open(dir)) {
      var tools = live(session);
      var info = tools.call(writer, "get_model_info", args("catalog", false));
      long revision = (Long) info.get("revision");
      var environment = (String) info.get("environment");
      var ops =
          List.of(
              args(
                  "op",
                  "run_recipe",
                  "diagramId",
                  MAP.toString(),
                  "recipe",
                  "newService",
                  "inputs",
                  Map.of("owner", PAYMENTS.toString()),
                  "x",
                  20,
                  "y",
                  140,
                  "parentId",
                  PAYMENTS_NODE.toString()),
              args(
                  "op", "create",
                  "alias", "audit",
                  "stereotype", "com.example.services:Service",
                  "ownerId", PLATFORM.toString(),
                  "values",
                      Map.of(
                          "name", "Audit",
                          "onCall", PLATFORM.toString(),
                          "endpoints", List.of(Map.of("protocol", "grpc", "port", 7070)))),
              args(
                  "op", "connect",
                  "alias", "dep",
                  "stereotype", "com.example.services:DependsOn",
                  "endpoints",
                      Map.of("client", List.of(LEDGER.toString()), "supplier", List.of("$audit")),
                  "values", Map.of("protocol", "grpc")),
              args("op", "set", "id", "$audit", "path", "endpoints[0].port", "value", 7071));
      var applied =
          tools.call(
              writer,
              "apply_change_set",
              args(
                  "operations",
                  ops,
                  "expectedSessionId",
                  session.state().sessionId().toString(),
                  "expectedRevision",
                  revision,
                  "expectedEnvironment",
                  environment,
                  "idempotencyKey",
                  "k1"));
      assertEquals("applied", applied.get("outcome"));
      var audit = UUID.fromString((String) ((Map<?, ?>) applied.get("ids")).get("audit"));
      var item = session.state().snapshot().item(audit).orElseThrow();
      var port =
          ((Value.Struct) ((Value.Many) item.get("endpoints").orElseThrow()).values().getFirst())
              .fields()
              .get("port");
      assertEquals(Value.Int.of(7071), port);
      var dep = UUID.fromString((String) ((Map<?, ?>) applied.get("ids")).get("dep"));
      assertEquals(
          LEDGER,
          session.state().snapshot().item(dep).orElseThrow().ownerId(),
          "owned by its client");
      var nested =
          session.state().snapshot().nodes().values().stream()
              .filter(n -> PAYMENTS_NODE.equals(n.parentId()))
              .count();
      assertEquals(3, nested, "the palette tool drew the new service inside the team");

      var replay =
          tools.call(
              writer,
              "apply_change_set",
              args(
                  "operations",
                  ops,
                  "expectedSessionId",
                  session.state().sessionId().toString(),
                  "expectedRevision",
                  revision,
                  "expectedEnvironment",
                  environment,
                  "idempotencyKey",
                  "k1"));
      assertEquals(true, replay.get("replayed"), "the same key never applies twice");

      var stale =
          assertThrows(
              ToolError.class,
              () ->
                  tools.call(
                      writer,
                      "apply_change_set",
                      args(
                          "operations",
                          List.of(args("op", "rename_diagram", "id", MAP.toString(), "name", "x")),
                          "expectedSessionId",
                          session.state().sessionId().toString(),
                          "expectedRevision",
                          session.state().revision(),
                          "expectedEnvironment",
                          "0".repeat(64),
                          "idempotencyKey",
                          "k2")));
      assertEquals("STALE_ENVIRONMENT", stale.code());

      var bad =
          assertThrows(
              ToolError.class,
              () ->
                  tools.call(
                      writer,
                      "apply_change_set",
                      args(
                          "operations",
                          List.of(
                              args(
                                  "op",
                                  "set",
                                  "id",
                                  audit.toString(),
                                  "path",
                                  "tier",
                                  "value",
                                  "gold")),
                          "expectedSessionId",
                          session.state().sessionId().toString(),
                          "expectedRevision",
                          session.state().revision(),
                          "idempotencyKey",
                          "k3")));
      assertEquals("INVALID_ARGUMENT", bad.code(), "values are checked against the descriptors");

      var delete = List.of(args("op", "delete", "ids", List.of(audit.toString())));
      var required =
          assertThrows(
              ToolError.class,
              () ->
                  tools.call(
                      writer,
                      "apply_change_set",
                      args(
                          "operations",
                          delete,
                          "expectedSessionId",
                          session.state().sessionId().toString(),
                          "expectedRevision",
                          session.state().revision(),
                          "idempotencyKey",
                          "k4")));
      assertEquals("PREVIEW_REQUIRED", required.code());
      var preview = tools.call(writer, "preview_change_set", args("operations", delete));
      assertEquals("valid", preview.get("outcome"));
      var removed =
          (List<?>) ((Map<?, ?>) ((Map<?, ?>) preview.get("changes")).get("items")).get("removed");
      assertTrue(
          removed.contains(dep.toString()), "the dependency on the deleted service goes too");

      var saved = tools.call(writer, "save_model", Map.of());
      assertEquals("saved", saved.get("outcome"));
    }
    var reopened = GenericReader.load(dir);
    assertTrue(reopened.writable(), reopened.diagnostics().toString());
    assertTrue(
        reopened.snapshot().items().stream()
            .anyMatch(i -> i.get("name").equals(Optional.of(new Value.Text("Audit")))));
  }

  @Test
  void anAgentMovesALinesLabelAndPutsItBack() throws Exception {
    var dir = model();
    try (var session = Session.open(dir)) {
      var tools = live(session);
      var diagram = tools.call(writer, "get_diagram", args("id", MAP.toString()));
      var edge = (Map<?, ?>) ((List<?>) diagram.get("edges")).getFirst();
      var id = (String) edge.get("id");
      assertNull(edge.get("labels"));
      tools.call(
          writer,
          "apply_change_set",
          args(
              "operations",
              List.of(
                  args(
                      "op",
                      "set_label",
                      "id",
                      id,
                      "label",
                      "label",
                      "offset",
                      args("x", 12, "y", -8))),
              "expectedSessionId",
              session.state().sessionId().toString(),
              "expectedRevision",
              session.state().revision(),
              "idempotencyKey",
              "label-1"));
      var moved =
          ((List<?>) tools.call(writer, "get_diagram", args("id", MAP.toString())).get("edges"))
              .stream()
                  .map(e -> (Map<?, ?>) e)
                  .filter(e -> e.get("id").equals(id))
                  .findFirst()
                  .orElseThrow();
      assertEquals(
          Map.of("label", Map.of("x", 12, "y", -8)).toString(),
          String.valueOf(moved.get("labels")));
      var bad =
          assertThrows(
              ToolError.class,
              () ->
                  tools.call(
                      writer,
                      "apply_change_set",
                      args(
                          "operations",
                          List.of(
                              args("op", "set_label", "id", id, "label", "end7", "offset", null)),
                          "expectedSessionId",
                          session.state().sessionId().toString(),
                          "expectedRevision",
                          session.state().revision(),
                          "idempotencyKey",
                          "label-2")));
      assertEquals("REJECTED", bad.code());
      assertTrue(bad.getMessage().contains("No label end7"), bad.getMessage());
      tools.call(
          writer,
          "apply_change_set",
          args(
              "operations",
              List.of(args("op", "set_label", "id", id, "label", "label", "offset", null)),
              "expectedSessionId",
              session.state().sessionId().toString(),
              "expectedRevision",
              session.state().revision(),
              "idempotencyKey",
              "label-3"));
      assertTrue(
          ((List<?>) tools.call(writer, "get_diagram", args("id", MAP.toString())).get("edges"))
              .stream().map(e -> (Map<?, ?>) e).noneMatch(e -> e.containsKey("labels")),
          "back where it is drawn by default");
    }
  }

  @Test
  void theProfileToolsServeOverTheMcpProtocol() throws Exception {
    try (var session = Session.open(model());
        var endpoint = new LocalEndpoint(live(session), 0, Clock.systemUTC())) {
      var issued = endpoint.addClient("Agent", AccessMode.READ_WRITE);
      var client = LocalEndpointTest.client(endpoint, issued.credential());
      try {
        client.initialize();
        var names = LocalEndpointTest.toolNames(client);
        assertTrue(
            names.containsAll(List.of("get_model_info", "apply_change_set", "export_diagram_svg")));
        var result =
            client.callTool(
                new McpSchema.CallToolRequest(
                    "get_items", Map.of("ids", List.of(BILLING.toString()))));
        assertFalse(Boolean.TRUE.equals(result.isError()));
        var text = ((McpSchema.TextContent) result.content().getFirst()).text();
        assertTrue(text.contains("\"endpoints\""), text);
        assertTrue(text.contains("com.example.services:Service"), text);
      } finally {
        client.closeGracefully();
      }
    }
  }
}
