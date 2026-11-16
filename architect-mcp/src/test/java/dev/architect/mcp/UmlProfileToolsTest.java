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

  /** An agent changes a class into a component, keeping its ID (PX2 of FIX_ARCH.md). */
  @Test
  void anAgentRetypesAnItemAlongItsHierarchy() throws Exception {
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
      var toComponent =
          List.of(
              args(
                  "op",
                  "retype",
                  "id",
                  ORDER.toString(),
                  "stereotype",
                  "org.architect.uml:Component"));
      var preview =
          tools.call(
              reader,
              "preview_change_set",
              args(
                  "operations",
                  toComponent,
                  "expectedSessionId",
                  session.state().sessionId().toString(),
                  "expectedRevision",
                  session.state().revision()));
      assertEquals("valid", preview.get("outcome"), preview.toString());
      assertNull(preview.get("droppedValues"), "a component declares every class property");
      var applied =
          tools.call(
              writer,
              "apply_change_set",
              args(
                  "operations",
                  toComponent,
                  "expectedSessionId",
                  session.state().sessionId().toString(),
                  "expectedRevision",
                  session.state().revision(),
                  "idempotencyKey",
                  "retype-1"));
      assertEquals("applied", applied.get("outcome"), applied.toString());
      assertEquals(
          "org.architect.uml:Component",
          session.state().snapshot().item(ORDER).orElseThrow().stereotype().toString());
      var unrelated =
          tools.call(
              reader,
              "preview_change_set",
              args(
                  "operations",
                  List.of(
                      args(
                          "op",
                          "retype",
                          "id",
                          ORDER.toString(),
                          "stereotype",
                          "org.architect.uml:Interface")),
                  "expectedSessionId",
                  session.state().sessionId().toString(),
                  "expectedRevision",
                  session.state().revision()));
      assertEquals("rejected", unrelated.get("outcome"));
      assertEquals("INVALID_VALUE", unrelated.get("code"));
    }
  }

  /** An agent finds UML's standard libraries in the catalog and adds them (milestone 4e). */
  @Test
  void anAgentAddsAStandardLibraryListedInTheCatalog() throws Exception {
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
      var catalog = (Map<?, ?>) tools.call(reader, "get_model_info", args()).get("catalog");
      var libraries =
          ((List<?>) catalog.get("libraries"))
              .stream().map(l -> (String) ((Map<?, ?>) l).get("id")).toList();
      assertEquals(
          List.of("org.architect.uml:PrimitiveTypes", "org.architect.uml:StandardProfile"),
          libraries);
      var applied =
          tools.call(
              writer,
              "apply_change_set",
              args(
                  "operations",
                  List.of(
                      args(
                          "op",
                          "add_library",
                          "library",
                          "org.architect.uml:PrimitiveTypes",
                          "ownerId",
                          SHOP.toString())),
                  "expectedSessionId",
                  session.state().sessionId().toString(),
                  "expectedRevision",
                  session.state().revision(),
                  "idempotencyKey",
                  "library-1"));
      assertEquals("applied", applied.get("outcome"));
      var env = session.state().snapshot().environment();
      var string =
          env.library("org.architect.uml:PrimitiveTypes")
              .orElseThrow()
              .named("String")
              .orElseThrow();
      assertTrue(session.state().snapshot().item(string.id()).isPresent());
      var unknown =
          fails(
              "INVALID_ARGUMENT",
              () ->
                  tools.call(
                      writer,
                      "apply_change_set",
                      args(
                          "operations",
                          List.of(
                              args(
                                  "op",
                                  "add_library",
                                  "library",
                                  "x:Y",
                                  "ownerId",
                                  SHOP.toString())),
                          "expectedSessionId",
                          session.state().sessionId().toString(),
                          "expectedRevision",
                          session.state().revision(),
                          "idempotencyKey",
                          "library-2")));
      assertTrue(unknown.getMessage().contains("org.architect.uml:StandardProfile"));
    }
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
        if (!type.graphical()) continue; // tables and matrices have no palette to draw with
        var owner =
            snapshot.items().stream()
                .filter(i -> env.isAnyOf(i.stereotype(), type.owners()))
                .min(Comparator.comparing(dev.architect.model.generic.Item::id))
                .orElseThrow();
        // The first palette tool that needs nothing but the diagram's owner and draws a shape.
        var tool =
            type.palette().stream()
                .flatMap(g -> g.tools().stream())
                .map(t -> type.recipe(t.recipe()).orElseThrow())
                .filter(
                    r ->
                        !r.inputs().isEmpty()
                            && r.steps().stream()
                                .anyMatch(
                                    dev.architect.profiles.Recipe.Step.Place.class::isInstance)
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
                    "expectedSessionId",
                    session.state().sessionId().toString(),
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
    assertEquals(List.of(), export.get("report"), "diagrams are exported too (UMLDI)");
    fails("UNSUPPORTED_FORMAT", () -> tools.call(reader, "export_model", args("format", "bpmn")));

    var same =
        tools.call(
            reader,
            "preview_import",
            args("source", "test:library", "content", export.get("content")));
    assertEquals(0, same.get("created"));
    assertEquals(0, same.get("diagrams"), "its own diagrams are found again unchanged");
    assertEquals(0, same.get("views"));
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
              args(
                  "operations",
                  create,
                  "expectedSessionId",
                  session.state().sessionId().toString(),
                  "expectedRevision",
                  0,
                  "idempotencyKey",
                  "invoice-1"));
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
              "expectedSessionId",
              session.state().sessionId().toString(),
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
              "expectedSessionId",
              session.state().sessionId().toString(),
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
                      "expectedSessionId",
                      session.state().sessionId().toString(),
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
              "expectedSessionId",
              session.state().sessionId().toString(),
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
                      "expectedSessionId",
                      session.state().sessionId().toString(),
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
                  "expectedSessionId",
                  session.state().sessionId().toString(),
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
                      "operations",
                      delete,
                      "expectedSessionId",
                      session.state().sessionId().toString(),
                      "expectedRevision",
                      revision,
                      "idempotencyKey",
                      "d1")));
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
                      "expectedSessionId",
                      session.state().sessionId().toString(),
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
                  "expectedSessionId",
                  session.state().sessionId().toString(),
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
              "expectedSessionId",
              session.state().sessionId().toString(),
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
              "expectedSessionId",
              session.state().sessionId().toString(),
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
              "expectedSessionId",
              session.state().sessionId().toString(),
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

  // ---- autonomous use: sessions, pages and selective discovery ---------------------------

  static Map<String, Object> rename(UUID id, String name) {
    return set(id, "name", name);
  }

  /**
   * Revisions start over in every session, so a request written against the model before a restart
   * would match the revision of the reopened model; the session ID tells them apart.
   */
  @Test
  void aRequestFromBeforeARestartCannotOverwriteALaterEdit() throws Exception {
    var dir = temp.resolve("m");
    Map<String, Object> old;
    try (var session = orders(dir)) {
      var tools = live(session);
      old =
          args(
              "operations",
              List.of(rename(O_ORDER, "Stale")),
              "expectedSessionId",
              session.state().sessionId().toString(),
              "expectedRevision",
              session.state().revision(),
              "idempotencyKey",
              "late");
      tools.call(
          writer,
          "apply_change_set",
          args(
              "operations",
              List.of(rename(O_ORDER, "Saved")),
              "expectedSessionId",
              session.state().sessionId().toString(),
              "expectedRevision",
              session.state().revision(),
              "idempotencyKey",
              "first"));
      tools.call(writer, "save_model", Map.of());
    }
    try (var session =
        Session.open(
            dir,
            UmlSamples.capabilities(),
            Map.of(),
            UUID::randomUUID,
            Editor.DEFAULT_HISTORY_LIMIT)) {
      var tools = live(session);
      assertEquals(old.get("expectedRevision"), session.state().revision());
      var stale = fails("STALE_SESSION", () -> tools.call(writer, "apply_change_set", old));
      assertEquals(session.state().sessionId().toString(), stale.details().get("sessionId"));
      var withoutSession = new LinkedHashMap<>(old);
      withoutSession.remove("expectedSessionId");
      withoutSession.put("idempotencyKey", "late-2");
      fails("INVALID_ARGUMENT", () -> tools.call(writer, "apply_change_set", withoutSession));
      fails(
          "STALE_SESSION",
          () ->
              tools.call(
                  writer,
                  "save_model",
                  args("expectedSessionId", old.get("expectedSessionId"), "dryRun", true)));
      assertEquals(
          new dev.architect.model.generic.Value.Text("Saved"),
          session.state().snapshot().item(O_ORDER).orElseThrow().get("name").orElseThrow());
    }
  }

  @Test
  @SuppressWarnings("unchecked")
  void listingsReachEveryItemThroughCursorsBoundToTheRevision() throws Exception {
    try (var session = orders(temp.resolve("m"))) {
      var tools = live(session);
      var created = new HashSet<String>();
      for (int batch = 0; batch < 3; batch++) {
        var operations = new ArrayList<Map<String, Object>>();
        for (int i = 0; i < (batch < 2 ? 200 : 101); i++)
          operations.add(
              args(
                  "op",
                  "create",
                  "stereotype",
                  "org.architect.uml:Class",
                  "ownerId",
                  O_SALES.toString(),
                  "values",
                  Map.of("name", "Same")));
        var applied =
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
                    "bulk-" + batch));
        created.addAll((List<String>) applied.get("created"));
      }
      assertEquals(501, created.size());

      for (var request :
          List.of(
              args("tool", "list_children", "ownerId", O_SALES.toString()),
              args("tool", "search_items", "query", "Same"))) {
        var tool = (String) request.remove("tool");
        var seen = new LinkedHashSet<String>();
        String cursor = null;
        int pages = 0;
        do {
          var call = new LinkedHashMap<>(request);
          call.put("limit", 200);
          if (cursor != null) call.put("cursor", cursor);
          var page = tools.call(reader, tool, call);
          var key = tool.equals("search_items") ? "results" : "items";
          for (var row : (List<Map<String, Object>>) page.get(key))
            seen.add((String) row.get("id"));
          cursor = (String) page.get("nextCursor");
          assertEquals(cursor != null, page.get("truncated"));
          pages++;
        } while (cursor != null);
        assertEquals(3, pages, tool);
        assertTrue(seen.containsAll(created), tool + " reaches every item");
      }

      var first = tools.call(reader, "search_items", args("query", "Same", "limit", 10));
      var cursor = (String) first.get("nextCursor");
      fails(
          "STALE_CURSOR",
          () -> tools.call(reader, "search_items", args("query", "Sam", "cursor", cursor)));
      fails(
          "STALE_CURSOR",
          () ->
              tools.call(
                  reader,
                  "search_items",
                  args("query", "Same", "cursor", cursor.replaceFirst("^10\\.", "490."))));
      tools.call(
          writer,
          "apply_change_set",
          args(
              "operations",
              List.of(rename(O_ORDER, "Changed")),
              "expectedSessionId",
              session.state().sessionId().toString(),
              "expectedRevision",
              session.state().revision(),
              "idempotencyKey",
              "change"));
      fails(
          "STALE_CURSOR",
          () -> tools.call(reader, "search_items", args("query", "Same", "cursor", cursor)));
    }
  }

  @Test
  @SuppressWarnings("unchecked")
  void discoveryIsASummaryAndCatalogEntriesAreLookedUpWithCompleteRecipeContracts()
      throws Exception {
    try (var session = orders(temp.resolve("m"))) {
      var tools = live(session);
      var info = tools.call(reader, "get_model_info", Map.of());
      var summary = Json.canonical(info.get("catalog"));
      var full =
          Json.canonical(
              tools.call(reader, "get_model_info", args("catalog", "full")).get("catalog"));
      assertTrue(
          summary.length() * 10 < full.length(),
          summary.length() + " characters of summary, " + full.length() + " of catalog");
      var catalog = (Map<String, Object>) info.get("catalog");
      var classDiagram =
          ((List<Map<String, Object>>) catalog.get("diagramTypes"))
              .stream()
                  .filter(d -> d.get("id").equals("org.architect.uml:ClassDiagram"))
                  .findFirst()
                  .orElseThrow();
      assertTrue(
          ((List<?>) classDiagram.get("recipes")).containsAll(List.of("class", "attribute")));
      assertNull(tools.call(reader, "get_model_info", args("catalog", "none")).get("catalog"));
      fails("INVALID_ARGUMENT", () -> tools.call(reader, "get_catalog", Map.of()));

      var lookup =
          (Map<String, Object>)
              tools
                  .call(
                      reader,
                      "get_catalog",
                      args(
                          "stereotypes",
                          List.of("org.architect.uml:Class", "org.architect.uml:Nope"),
                          "diagramTypes",
                          List.of("org.architect.uml:ClassDiagram")))
                  .get("catalog");
      assertEquals(
          List.of("org.architect.uml:Class"),
          ((List<Map<String, Object>>) lookup.get("stereotypes"))
              .stream().map(x -> x.get("id")).toList());
      assertEquals(
          List.of("org.architect.uml:Nope"),
          ((Map<String, Object>) lookup.get("missing")).get("stereotypes"));
      var type = ((List<Map<String, Object>>) lookup.get("diagramTypes")).getFirst();
      var recipes = (List<Map<String, Object>>) type.get("recipes");
      var classRecipe =
          recipes.stream().filter(r -> r.get("id").equals("class")).findFirst().orElseThrow();
      var input = ((List<Map<String, Object>>) classRecipe.get("inputs")).getFirst();
      assertEquals("owner", input.get("id"));
      assertEquals("1", input.get("count"));
      assertTrue(((List<?>) input.get("targets")).contains("org.architect.uml:Package"));
      var step = ((List<Map<String, Object>>) classRecipe.get("steps")).getFirst();
      assertEquals("org.architect.uml:Class", step.get("create"));
      assertEquals("item", step.get("as"));
      assertEquals(Map.of("$input", "owner"), step.get("owner"));
      var paletteRecipes =
          ((List<Map<String, Object>>) type.get("palette"))
              .stream()
                  .flatMap(g -> ((List<Map<String, Object>>) g.get("tools")).stream())
                  .map(t -> t.get("recipe"))
                  .toList();
      assertTrue(paletteRecipes.contains("class"));
      assertTrue(
          recipes.stream().anyMatch(r -> r.get("id").equals("attribute")),
          "recipes outside the palette are listed too");

      var byRecipe =
          (Map<String, Object>)
              tools
                  .call(reader, "get_catalog", args("recipes", List.of("attribute")))
                  .get("catalog");
      for (var d : (List<Map<String, Object>>) byRecipe.get("diagramTypes"))
        assertEquals(
            List.of("attribute"),
            ((List<Map<String, Object>>) d.get("recipes")).stream().map(r -> r.get("id")).toList());

      // The recipe ID runs as listed; a qualified name is refused with the IDs to use.
      Map<String, Object> diagram =
          args(
              "op",
              "create_diagram",
              "alias",
              "d",
              "diagramType",
              "org.architect.uml:ClassDiagram",
              "ownerId",
              O_SALES.toString(),
              "name",
              "Recipes");
      Map<String, Object> qualified =
          args(
              "op",
              "run_recipe",
              "diagramId",
              "$d",
              "recipe",
              "org.architect.uml:class",
              "inputs",
              Map.of("owner", O_SALES.toString()));
      var preview =
          tools.call(writer, "preview_change_set", args("operations", List.of(diagram, qualified)));
      assertEquals("UNKNOWN_RECIPE", preview.get("code"));
      assertTrue(
          ((List<Map<String, Object>>) preview.get("problems"))
              .getFirst()
              .get("message")
              .toString()
              .contains("class, "),
          preview.toString());
      var plain = new LinkedHashMap<>(qualified);
      plain.put("recipe", "class");
      assertEquals(
          "valid",
          tools
              .call(writer, "preview_change_set", args("operations", List.of(diagram, plain)))
              .get("outcome"));
    }
  }
}
