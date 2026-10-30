package dev.architect.mcp;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.generic.Editor;
import dev.architect.commands.generic.ProfileRuntime;
import dev.architect.commands.generic.Session;
import dev.architect.interchange.Formats;
import dev.architect.interchange.uml.UmlXmi;
import dev.architect.profile.uml.UmlSamples;
import dev.architect.testkit.Ids;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 * The profile tools on the UML shop sample (milestone 4b, replacing the format-1 UML tools):
 * relationships, standard-file export and import preview through the installed adapter, and the
 * receipts of change sets with their status and undo.
 */
class UmlProfileToolsTest {
  static final UUID SHOP = Ids.of("shop:model");
  static final UUID ORDER = Ids.of("shop:class:Order");
  static final UUID COMPONENTS = Ids.of("shop:package:Components");
  static final UUID PLACE_ORDER = Ids.of("shop:usecase:PlaceOrder");

  @TempDir Path temp;
  final AgentClient reader = new AgentClient("r", "Reader", AccessMode.READ_ONLY);
  final AgentClient writer = new AgentClient("w", "Writer", AccessMode.READ_WRITE);
  final AgentClient other = new AgentClient("o", "Other", AccessMode.READ_WRITE);

  static ProfileRuntime runtime() {
    return new ProfileRuntime(
        UmlSamples.capabilities(),
        Map.of(),
        dev.architect.profile.uml.UmlProfile.install(
            dev.architect.diagrams.profile.Layouts.standard()));
  }

  @BeforeAll
  static void install() {
    Formats.install(List.of(UmlXmi.INSTANCE));
  }

  @AfterAll
  static void uninstall() {
    Formats.install(List.of());
  }

  Path shop() {
    return UmlSamples.write(temp.resolve("shop"), UmlSamples.shop());
  }

  static Map<String, Object> args(Object... pairs) {
    var out = new LinkedHashMap<String, Object>();
    for (int i = 0; i < pairs.length; i += 2) out.put((String) pairs[i], pairs[i + 1]);
    return out;
  }

  static ToolError fails(String code, Runnable call) {
    var e = assertThrows(ToolError.class, call::run);
    assertEquals(code, e.code(), e.getMessage());
    return e;
  }

  ProfileTools disk(Path dir) {
    return new ProfileTools(
        ProfileSource.disk(dir, runtime()), AccessMode.READ_ONLY, new ActivityLog(), runtime());
  }

  /**
   * Milestone 4d's exit: every UML diagram family is usable over MCP. Each diagram of the gallery
   * reads and exports without problems, and an agent creates a diagram of every type and draws on
   * it with a palette tool.
   */
  @Test
  void everyDiagramFamilyIsReadExportedCreatedAndDrawnOverMcp() throws Exception {
    var dir =
        UmlSamples.write(temp.resolve("gallery"), dev.architect.profile.uml.UmlGallery.build());
    try (var session =
        Session.open(
            dir,
            UmlSamples.capabilities(),
            Map.of(),
            UUID::randomUUID,
            Editor.DEFAULT_HISTORY_LIMIT)) {
      var tools =
          new ProfileTools(
              ProfileSource.live(session, "standalone-session"),
              AccessMode.READ_WRITE,
              new ActivityLog(),
              runtime());
      var snapshot = session.state().snapshot();
      for (var d : snapshot.diagrams().values()) {
        var diagram = tools.call(reader, "get_diagram", args("id", d.id().toString()));
        assertEquals(List.of(), diagram.get("problems"), d.name());
        var svg =
            (String)
                tools.call(reader, "export_diagram_svg", args("id", d.id().toString())).get("svg");
        assertTrue(svg.startsWith("<?xml") && svg.contains("<svg"), d.name());
      }
      var env = snapshot.environment();
      int key = 0;
      var drawn = new TreeSet<String>();
      for (var type : env.diagramTypes()) {
        var owner =
            snapshot.items().stream()
                .filter(i -> env.isAnyOf(i.stereotype(), type.owners()))
                .min(Comparator.comparing(dev.architect.model.generic.Item::id))
                .orElseThrow();
        // The first palette tool that needs nothing but the diagram's owner.
        var tool =
            type.palette().stream()
                .flatMap(g -> g.tools().stream())
                .map(t -> type.recipe(t.recipe()).orElseThrow())
                .filter(
                    r ->
                        !r.inputs().isEmpty()
                            && r.inputs().stream()
                                .allMatch(i -> env.isAnyOf(owner.stereotype(), i.targets()))
                            && r.steps().stream()
                                .filter(dev.architect.profiles.Recipe.Step.Place.class::isInstance)
                                .map(dev.architect.profiles.Recipe.Step.Place.class::cast)
                                .allMatch(
                                    p ->
                                        env.notation(p.presentation()).orElseThrow()
                                            instanceof dev.architect.profiles.Notation.Node))
                .findFirst()
                .orElseThrow(() -> new AssertionError("no tool for " + type.id()));
        var inputs = new LinkedHashMap<String, Object>();
        for (var input : tool.inputs()) inputs.put(input.id(), owner.id().toString());
        var applied =
            tools.call(
                writer,
                "apply_change_set",
                args(
                    "operations",
                    List.of(
                        args(
                            "op", "create_diagram",
                            "alias", "d",
                            "diagramType", type.id().toString(),
                            "ownerId", owner.id().toString(),
                            "name", type.label()),
                        args(
                            "op",
                            "run_recipe",
                            "diagramId",
                            "$d",
                            "recipe",
                            tool.id(),
                            "inputs",
                            inputs,
                            "x",
                            40,
                            "y",
                            40)),
                    "expectedRevision",
                    session.state().revision(),
                    "idempotencyKey",
                    "family-" + key++));
        assertEquals("applied", applied.get("outcome"), type.label());
        var diagramId =
            session.state().snapshot().diagrams().values().stream()
                .filter(x -> x.type().equals(type.id()) && x.name().equals(type.label()))
                .findFirst()
                .orElseThrow()
                .id();
        var diagram = tools.call(reader, "get_diagram", args("id", diagramId.toString()));
        assertFalse(((List<?>) diagram.get("nodes")).isEmpty(), type.label() + " via " + tool.id());
        drawn.add(type.id().name());
      }
      assertEquals(14, drawn.size(), drawn.toString());
    }
  }

  @Test
  @SuppressWarnings("unchecked")
  void relationshipsListTheConnectionsOfAnItem() throws Exception {
    var tools = disk(shop());
    var result = tools.call(reader, "get_relationships", args("id", PLACE_ORDER.toString()));
    var rows = (List<Map<String, Object>>) result.get("relationships");
    assertFalse(rows.isEmpty());
    var include =
        rows.stream()
            .filter(r -> r.get("stereotype").equals("org.architect.uml:Include"))
            .findFirst()
            .orElseThrow();
    assertEquals("outgoing", include.get("direction"));
    var ends = (List<Map<String, Object>>) include.get("ends");
    assertEquals(PLACE_ORDER.toString(), ends.getFirst().get("itemId"));
    var incoming =
        (List<Map<String, Object>>)
            tools
                .call(
                    reader,
                    "get_relationships",
                    args("id", PLACE_ORDER.toString(), "direction", "incoming"))
                .get("relationships");
    assertTrue(incoming.stream().noneMatch(r -> r.get("id").equals(include.get("id"))));
    fails(
        "INVALID_ARGUMENT",
        () ->
            tools.call(
                reader, "get_relationships", args("id", ORDER.toString(), "direction", "up")));
  }

  @Test
  @SuppressWarnings("unchecked")
  void readOnlyAgentsExportAndPreviewImportsWithoutChangingAnything() throws Exception {
    var dir = shop();
    var before = dev.architect.testkit.DirectoryContents.read(dir);
    var tools = disk(dir);
    var info = tools.call(reader, "get_model_info", args("catalog", false));
    assertEquals(
        List.of(Map.of("id", "uml-xmi", "label", "XMI 2.5.1 (UML 2.5.1)")), info.get("formats"));

    var export = tools.call(reader, "export_model", Map.of());
    assertEquals("uml-xmi", export.get("format"));
    assertEquals(UmlXmi.INSTANCE.export(UmlSamples.shop()).text(), export.get("content"));
    assertEquals(1, ((List<?>) export.get("report")).size());
    fails("UNSUPPORTED_FORMAT", () -> tools.call(reader, "export_model", args("format", "bpmn")));

    var same =
        tools.call(
            reader,
            "preview_import",
            args("source", "test:library", "content", export.get("content")));
    assertEquals(0, same.get("created"));
    assertEquals(UmlSamples.shop().items().size() - 1, same.get("unchanged"));

    var xmi =
        """
        <uml:Model xmlns:uml="http://www.omg.org/spec/UML/20161101" xmlns:xmi="http://www.omg.org/spec/XMI/20131001" xmi:id="m" name="M">
          <packagedElement xmi:type="uml:Class" xmi:id="c" name="Imported"/>
          <packagedElement xmi:type="uml:Classifier" xmi:id="s" name="Ping"/>
        </uml:Model>
        """;
    var preview =
        tools.call(
            reader,
            "preview_import",
            args("source", "test:library", "content", xmi, "targetId", COMPONENTS.toString()));
    assertEquals(1, preview.get("created"));
    var change = ((List<Map<String, Object>>) preview.get("changes")).getFirst();
    assertEquals("create", change.get("change"));
    assertEquals("org.architect.uml:Class", change.get("stereotype"));
    assertEquals("Imported", change.get("name"));
    assertEquals(COMPONENTS.toString(), change.get("ownerId"));
    var report = (List<Map<String, Object>>) preview.get("report");
    assertEquals("UNSUPPORTED_METACLASS", report.getFirst().get("code"));
    assertEquals("s", report.getFirst().get("externalId"));
    fails(
        "INVALID_ARGUMENT",
        () -> tools.call(reader, "preview_import", args("source", "k", "content", "<x")));
    fails(
        "INVALID_ARGUMENT",
        () ->
            tools.call(
                reader,
                "preview_import",
                args("source", "k", "content", xmi, "targetId", ORDER.toString())));
    assertEquals(
        Set.of(),
        dev.architect.testkit.DirectoryContents.changedPaths(
            before, dev.architect.testkit.DirectoryContents.read(dir)));
  }

  @Test
  @SuppressWarnings("unchecked")
  void changeSetsHaveAStatusAndCanBeUndoneByTheirAgent() throws Exception {
    try (var session =
        Session.open(
            shop(),
            UmlSamples.capabilities(),
            Map.of(),
            UUID::randomUUID,
            Editor.DEFAULT_HISTORY_LIMIT)) {
      var tools =
          new ProfileTools(
              ProfileSource.live(session, "standalone-session"),
              AccessMode.READ_WRITE,
              new ActivityLog(),
              runtime());
      var create =
          List.of(
              args(
                  "op",
                  "create",
                  "stereotype",
                  "org.architect.uml:Class",
                  "ownerId",
                  COMPONENTS.toString(),
                  "values",
                  Map.of("name", "Invoice")));
      var applied =
          tools.call(
              writer,
              "apply_change_set",
              args("operations", create, "expectedRevision", 0, "idempotencyKey", "invoice-1"));
      assertEquals("applied", applied.get("outcome"));
      var operation = (String) applied.get("operationId");
      var created = ((List<String>) applied.get("created")).getFirst();

      var status = tools.call(writer, "get_operation_status", args("idempotencyKey", "invoice-1"));
      assertEquals("applied", status.get("status"));
      assertEquals(
          "unknown",
          tools.call(writer, "get_operation_status", args("idempotencyKey", "nope")).get("status"));
      fails("INVALID_ARGUMENT", () -> tools.call(writer, "get_operation_status", Map.of()));
      fails(
          "ACCESS_DENIED",
          () -> tools.call(reader, "get_operation_status", args("operationId", operation)));

      // A later, unrelated change set: the earlier one is still undoable on its own.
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
                      ORDER.toString(),
                      "path",
                      "documentation",
                      "value",
                      "Changed.")),
              "expectedRevision",
              1,
              "idempotencyKey",
              "doc-1"));
      fails(
          "ACCESS_DENIED",
          () ->
              tools.call(
                  other,
                  "undo_change_set",
                  args("operationId", operation, "idempotencyKey", "u-other")));
      var undone =
          tools.call(
              writer, "undo_change_set", args("operationId", operation, "idempotencyKey", "u-1"));
      assertEquals("undone", undone.get("outcome"));
      assertFalse(session.state().snapshot().contains(UUID.fromString(created)));
      assertEquals(
          "Changed.",
          dev.architect.profile.uml.UmlModels.text(
              session.state().snapshot().item(ORDER).orElseThrow(), "documentation"));
      assertEquals(
          "undone",
          tools.call(writer, "get_operation_status", args("operationId", operation)).get("status"));
      fails(
          "UNDO_UNAVAILABLE",
          () ->
              tools.call(
                  writer,
                  "undo_change_set",
                  args("operationId", operation, "idempotencyKey", "u-2")));
      assertEquals(
          Boolean.TRUE,
          tools
              .call(
                  writer,
                  "undo_change_set",
                  args("operationId", operation, "idempotencyKey", "u-1"))
              .get("replayed"),
          "the same key replays the receipt");
    }
  }

  // ---- change sets on the Orders sample (ported from the format-1 tool tests) ------------

  static final UUID O_MODEL = dev.architect.profile.uml.UmlSamples.MODEL;
  static final UUID O_ORDER = dev.architect.profile.uml.UmlSamples.ORDER;
  static final UUID O_CUSTOMER = dev.architect.profile.uml.UmlSamples.CUSTOMER;
  static final UUID O_SALES = dev.architect.profile.uml.UmlSamples.SALES;
  static final UUID O_TYPES = dev.architect.profile.uml.UmlSamples.TYPES;
  static final UUID O_PAYMENTS = dev.architect.profile.uml.UmlSamples.PAYMENTS;
  static final UUID O_PRICED = dev.architect.profile.uml.UmlSamples.PRICED;

  Session orders(Path dir) throws Exception {
    return Session.open(
        UmlSamples.write(dir, UmlSamples.orders()),
        UmlSamples.capabilities(),
        Map.of(),
        UUID::randomUUID,
        Editor.DEFAULT_HISTORY_LIMIT);
  }

  ProfileTools live(Session session) {
    return new ProfileTools(
        ProfileSource.live(session, "desktop-session"),
        AccessMode.READ_WRITE,
        new ActivityLog(),
        runtime());
  }

  static Map<String, Object> set(UUID id, String path, Object value) {
    return args("op", "set", "id", id.toString(), "path", path, "value", value);
  }

  @Test
  @SuppressWarnings("unchecked")
  void changeSetsApplyAtomicallyWithAliasesRevisionsAndIdempotency() throws Exception {
    try (var session = orders(temp.resolve("m"))) {
      var tools = live(session);
      var revision = session.state().revision();
      var operations =
          List.of(
              args(
                  "op",
                  "create",
                  "alias",
                  "billing",
                  "stereotype",
                  "org.architect.uml:Package",
                  "ownerId",
                  O_MODEL.toString(),
                  "values",
                  Map.of("name", "Billing")),
              args(
                  "op",
                  "create",
                  "alias",
                  "money",
                  "stereotype",
                  "org.architect.uml:PrimitiveType",
                  "ownerId",
                  "$billing",
                  "values",
                  Map.of("name", "Money")),
              args(
                  "op",
                  "create",
                  "alias",
                  "invoice",
                  "stereotype",
                  "org.architect.uml:Class",
                  "ownerId",
                  "$billing",
                  "values",
                  Map.of("name", "Invoice", "isAbstract", true)),
              args(
                  "op",
                  "create",
                  "stereotype",
                  "org.architect.uml:Property",
                  "ownerId",
                  "$invoice",
                  "values",
                  Map.of(
                      "name",
                      "amount",
                      "type",
                      "$money",
                      "multiplicity",
                      "0..1",
                      "visibility",
                      "private")),
              set(O_ORDER, "documentation", "Edited by an agent"));
      var request =
          args(
              "operations",
              operations,
              "expectedRevision",
              revision,
              "idempotencyKey",
              "k1",
              "label",
              "Add billing");
      var result = tools.call(writer, "apply_change_set", request);
      assertEquals("applied", result.get("outcome"));
      assertEquals(revision + 1, result.get("revision"));
      var ids = (Map<?, ?>) result.get("ids");
      var invoice =
          session
              .state()
              .snapshot()
              .item(UUID.fromString((String) ids.get("invoice")))
              .orElseThrow();
      assertEquals(UUID.fromString((String) ids.get("billing")), invoice.ownerId());
      assertEquals(
          new dev.architect.model.generic.Value.Bool(true),
          invoice.get("isAbstract").orElseThrow());
      assertEquals(
          "Agent Writer: Add billing",
          session.editor().nextUndo().orElseThrow().label(),
          "one labelled undo entry");
      assertEquals(1, session.editor().history().size());

      // A retry with the same key returns the recorded result and changes nothing.
      var replay = tools.call(writer, "apply_change_set", request);
      assertEquals(true, replay.get("replayed"));
      assertEquals(result.get("transactionId"), replay.get("transactionId"));
      assertEquals(revision + 1, session.state().revision());
      var other = new LinkedHashMap<>(request);
      other.put("label", "Something else");
      fails("IDEMPOTENCY_CONFLICT", () -> tools.call(writer, "apply_change_set", other));

      // Stale and invalid batches change nothing, and their keys may be retried.
      var state = session.state();
      fails(
          "STALE_REVISION",
          () ->
              tools.call(
                  writer,
                  "apply_change_set",
                  args(
                      "operations",
                      List.of(set(O_ORDER, "name", "X")),
                      "expectedRevision",
                      revision,
                      "idempotencyKey",
                      "k2")));
      var invalid =
          args(
              "operations",
              List.of(
                  set(O_ORDER, "name", "Fine"),
                  args(
                      "op",
                      "create",
                      "stereotype",
                      "org.architect.uml:Package",
                      "ownerId",
                      O_PRICED.toString(),
                      "values",
                      Map.of("name", "x"))),
              "expectedRevision",
              state.revision(),
              "idempotencyKey",
              "k3");
      var rejected = fails("REJECTED", () -> tools.call(writer, "apply_change_set", invalid));
      assertFalse(((List<?>) rejected.details().get("problems")).isEmpty());
      fails(
          "INVALID_ARGUMENT",
          () ->
              tools.call(
                  writer,
                  "apply_change_set",
                  args(
                      "operations",
                      List.of(args("op", "set", "id", "$nope", "path", "name", "value", "X")),
                      "expectedRevision",
                      state.revision(),
                      "idempotencyKey",
                      "k4")));
      assertSame(state, session.state(), "rejected batches leave no partial edit");
      var retried =
          tools.call(
              writer,
              "apply_change_set",
              args(
                  "operations",
                  List.of(set(O_ORDER, "name", "Fine")),
                  "expectedRevision",
                  state.revision(),
                  "idempotencyKey",
                  "k3"));
      assertEquals("applied", retried.get("outcome"));
    }
  }

  @Test
  void deletionsNeedAMatchingPreview() throws Exception {
    try (var session = orders(temp.resolve("m"))) {
      var tools = live(session);
      var delete = List.of(args("op", "delete", "ids", List.of(O_SALES.toString())));
      var preview = tools.call(writer, "preview_change_set", args("operations", delete));
      var removed =
          (List<?>) ((Map<?, ?>) ((Map<?, ?>) preview.get("changes")).get("items")).get("removed");
      assertTrue(removed.size() > 3, "the preview lists descendants and connections");
      var token = (String) preview.get("previewToken");
      var revision = session.state().revision();
      fails(
          "PREVIEW_REQUIRED",
          () ->
              tools.call(
                  writer,
                  "apply_change_set",
                  args(
                      "operations", delete, "expectedRevision", revision, "idempotencyKey", "d1")));
      var wider =
          List.of(args("op", "delete", "ids", List.of(O_SALES.toString(), O_TYPES.toString())));
      fails(
          "PREVIEW_MISMATCH",
          () ->
              tools.call(
                  writer,
                  "apply_change_set",
                  args(
                      "operations",
                      wider,
                      "expectedRevision",
                      revision,
                      "idempotencyKey",
                      "d2",
                      "previewToken",
                      token)));
      var applied =
          tools.call(
              writer,
              "apply_change_set",
              args(
                  "operations",
                  delete,
                  "expectedRevision",
                  revision,
                  "idempotencyKey",
                  "d3",
                  "previewToken",
                  token));
      assertEquals(
          removed.size(),
          ((List<?>) ((Map<?, ?>) ((Map<?, ?>) applied.get("changes")).get("items")).get("removed"))
              .size());
      assertFalse(session.state().snapshot().contains(O_SALES));
      assertTrue(
          session.state().structuralFindings().stream().noneMatch(f -> f.blocking()),
          session.state().structuralFindings().toString());
    }
  }

  @Test
  void downgradeAndRevocationApplyToTheNextCall() throws Exception {
    try (var session = orders(temp.resolve("m"))) {
      var tools = live(session);
      var agent = new AgentClient("a", "Agent", AccessMode.READ_WRITE);
      var rename =
          args(
              "operations",
              List.of(set(O_ORDER, "name", "X")),
              "expectedRevision",
              0L,
              "idempotencyKey",
              "r1");
      agent.setMode(AccessMode.READ_ONLY);
      fails("ACCESS_DENIED", () -> tools.call(agent, "apply_change_set", rename));
      tools.call(agent, "get_model_info", Map.of("catalog", false));
      agent.revoke();
      fails("ACCESS_DENIED", () -> tools.call(agent, "get_model_info", Map.of()));
      assertEquals(0, session.state().revision());
      assertTrue(
          tools.specs(AccessMode.READ_ONLY).stream()
              .noneMatch(t -> t.required() == AccessMode.READ_WRITE));
    }
  }

  @Test
  @SuppressWarnings("unchecked")
  void savingPersistsEveryPendingChangeAndNeverOverwritesDiskChanges() throws Exception {
    var dir = temp.resolve("m");
    try (var session = orders(dir)) {
      var tools = live(session);
      session.execute(
          dev.architect.commands.generic.SetValue.of(
              O_CUSTOMER, "name", new dev.architect.model.generic.Value.Text("Client")));
      tools.call(
          writer,
          "apply_change_set",
          args(
              "operations",
              List.of(
                  set(O_ORDER, "name", "PurchaseOrder"),
                  args(
                      "op", "move", "id", O_CUSTOMER.toString(), "ownerId", O_PAYMENTS.toString())),
              "expectedRevision",
              session.state().revision(),
              "idempotencyKey",
              "s1"));
      var dry = tools.call(writer, "save_model", args("dryRun", true));
      assertEquals("preview", dry.get("outcome"));
      var pending = (Map<String, Object>) ((Map<?, ?>) dry.get("pendingChanges")).get("items");
      assertEquals(2, ((List<?>) pending.get("updated")).size(), "desktop and agent edits");
      var saved = tools.call(writer, "save_model", Map.of());
      assertEquals("saved", saved.get("outcome"));
      assertEquals(false, saved.get("gitCommit"));
      assertFalse(session.isDirty());

      // A change on disk is never overwritten.
      tools.call(
          writer,
          "apply_change_set",
          args(
              "operations",
              List.of(set(O_ORDER, "name", "Mine")),
              "expectedRevision",
              session.state().revision(),
              "idempotencyKey",
              "c1"));
      var file = dir.resolve(dev.architect.storage.ModelLayout.element(O_ORDER));
      var external = Files.readString(file).replace("\"PurchaseOrder\"", "\"Theirs\"");
      Files.writeString(file, external);
      var e = fails("EXTERNAL_CHANGE", () -> tools.call(writer, "save_model", Map.of()));
      assertTrue(e.details().get("paths").toString().contains(O_ORDER.toString()));
      assertEquals(external, Files.readString(file));
      assertTrue(session.isDirty());
    }
  }
}
