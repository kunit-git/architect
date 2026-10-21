package dev.architect.mcp;

import static dev.architect.testkit.SampleModels.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.*;
import dev.architect.model.*;
import dev.architect.storage.ModelStore;
import dev.architect.testkit.*;
import java.nio.file.*;
import java.util.*;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ModelToolsTest {
  @TempDir Path temp;

  static Path orders(Path dir) throws Exception {
    try (var store = ModelStore.create(dir, MODEL, "Orders")) {
      store.save(SampleModels.orders());
    }
    return dir;
  }

  /** Every file below {@code root}, including local state, with its content and timestamp. */
  static Map<String, String> everything(Path root) throws Exception {
    try (var walk = Files.walk(root)) {
      return walk.filter(Files::isRegularFile)
          .collect(
              Collectors.toMap(
                  p -> root.relativize(p).toString(),
                  p -> {
                    try {
                      return HexFormat.of().formatHex(Files.readAllBytes(p))
                          + "@"
                          + Files.getLastModifiedTime(p);
                    } catch (Exception e) {
                      throw new RuntimeException(e);
                    }
                  },
                  (a, b) -> a,
                  TreeMap::new));
    }
  }

  static Map<String, String> modelFiles(Path root) throws Exception {
    var out = new TreeMap<String, String>();
    DirectoryContents.read(root).forEach((k, v) -> out.put(k, HexFormat.of().formatHex(v)));
    return out;
  }

  private static ModelSession open(Path dir) throws Exception {
    return ModelSession.open(dir);
  }

  private static Map<String, Object> args(Object... pairs) {
    var out = new LinkedHashMap<String, Object>();
    for (int i = 0; i < pairs.length; i += 2) out.put((String) pairs[i], pairs[i + 1]);
    return out;
  }

  private static ToolError fails(String code, Runnable call) {
    var e = assertThrows(ToolError.class, call::run);
    assertEquals(code, e.code(), e.getMessage());
    return e;
  }

  @SuppressWarnings("unchecked")
  private static List<Map<String, Object>> items(Map<String, Object> result) {
    return (List<Map<String, Object>>) result.get("items");
  }

  @Test
  void readOnlyAnalysisChangesNothingAndMutationsAreDenied() throws Exception {
    var dir = orders(temp.resolve("m"));
    var before = everything(dir);
    var tools =
        new ModelTools(ModelSource.diskSnapshot(dir), AccessMode.READ_ONLY, new ActivityLog());
    var agent = new AgentClient("a", "Analyst", AccessMode.READ_ONLY);

    var info = tools.call(agent, "get_model_info", Map.of());
    assertEquals("disk-snapshot", ((Map<?, ?>) info.get("access")).get("source"));
    assertEquals(false, ((Map<?, ?>) info.get("access")).get("includesUnsavedEdits"));
    assertEquals(MODEL.toString(), ((Map<?, ?>) info.get("model")).get("id"));
    var roots = items(tools.call(agent, "list_children", Map.of()));
    assertTrue(roots.stream().anyMatch(r -> r.get("id").equals(SALES.toString())));
    var details = items(tools.call(agent, "get_elements", args("ids", List.of(ORDER.toString()))));
    assertEquals("Order", details.getFirst().get("label"));
    assertEquals("Class", ((Map<?, ?>) details.getFirst().get("record")).get("kind"));
    assertFalse(items(tools.call(agent, "search_elements", args("query", "order"))).isEmpty());
    assertFalse(
        items(tools.call(agent, "get_relationships", args("id", ORDER.toString()))).isEmpty());
    assertFalse(items(tools.call(agent, "find_usages", args("id", ORDER.toString()))).isEmpty());
    assertFalse(items(tools.call(agent, "get_diagram", args("id", OVERVIEW.toString()))).isEmpty());
    tools.call(agent, "validate_model", Map.of());
    var preview =
        tools.call(
            agent,
            "preview_change_set",
            args("operations", List.of(args("op", "delete", "ids", List.of(ORDER.toString())))));
    assertEquals("valid", preview.get("outcome"));

    for (var tool :
        List.of("apply_change_set", "save_model", "undo_change_set", "get_operation_status"))
      fails("ACCESS_DENIED", () -> tools.call(agent, tool, Map.of()));
    // Even a client claiming read-write cannot write through a read-only server.
    var forged = new AgentClient("f", "Forged", AccessMode.READ_WRITE);
    fails("ACCESS_DENIED", () -> tools.call(forged, "apply_change_set", Map.of()));
    assertThrows(
        IllegalArgumentException.class,
        () ->
            new ModelTools(
                ModelSource.diskSnapshot(dir), AccessMode.READ_WRITE, new ActivityLog()));
    // Unexpected arguments, such as file paths, are refused rather than ignored.
    fails("INVALID_ARGUMENT", () -> tools.call(agent, "get_model_info", args("path", "/etc")));
    fails(
        "INVALID_ARGUMENT", () -> tools.call(agent, "get_elements", args("ids", List.of("../x"))));

    assertEquals(before, everything(dir), "read-only analysis must not touch any file");
    assertTrue(
        tools.activity().entries().stream().anyMatch(e -> e.outcome().equals("denied")),
        "denials are recorded");
  }

  @Test
  void diskSnapshotsFollowSavedChangesButNotUnsavedOnes() throws Exception {
    var dir = orders(temp.resolve("m"));
    var tools =
        new ModelTools(ModelSource.diskSnapshot(dir), AccessMode.READ_ONLY, new ActivityLog());
    var agent = new AgentClient("a", "Analyst", AccessMode.READ_ONLY);
    var first = (long) tools.call(agent, "get_model_info", Map.of()).get("revision");
    try (var desktop = open(dir)) {
      desktop.execute(new Rename(ORDER, "Unsaved"));
      assertEquals(first, tools.call(agent, "get_model_info", Map.of()).get("revision"));
      desktop.save();
      var after = tools.call(agent, "get_elements", args("ids", List.of(ORDER.toString())));
      assertEquals("Unsaved", items(after).getFirst().get("label"));
      assertTrue((long) after.get("revision") > first);
    }
  }

  @Test
  void pagesStayConsistentWhileTheModelChangesUntilTheirStateExpires() throws Exception {
    try (var session = open(orders(temp.resolve("m")))) {
      var tools =
          new ModelTools(
              ModelSource.live(session, "desktop-session"),
              AccessMode.READ_WRITE,
              new ActivityLog());
      var agent = new AgentClient("a", "Agent", AccessMode.READ_ONLY);
      var page = tools.call(agent, "list_children", args("limit", 1));
      var total = (int) page.get("total");
      assertTrue(total > 1);
      var cursor = (String) page.get("nextCursor");
      session.execute(CreateElement.named(ElementKind.PACKAGE, MODEL, "Added later"));
      var next = tools.call(agent, "list_children", args("limit", 1, "cursor", cursor));
      assertEquals(page.get("revision"), next.get("revision"), "the cursor keeps its revision");
      assertEquals(total, next.get("total"));
      fails(
          "INVALID_ARGUMENT",
          () -> tools.call(agent, "search_elements", args("query", "x", "cursor", cursor)));
      for (int i = 0; i < 10; i++) {
        session.execute(new Rename(ORDER, "Order " + i));
        tools.call(agent, "get_model_info", Map.of());
      }
      fails("REVISION_CHANGED", () -> tools.call(agent, "list_children", args("cursor", cursor)));
    }
  }

  @Test
  void changeSetsApplyAtomicallyWithAliasesRevisionsAndIdempotency() throws Exception {
    try (var session = open(orders(temp.resolve("m")))) {
      var tools =
          new ModelTools(
              ModelSource.live(session, "desktop-session"),
              AccessMode.READ_WRITE,
              new ActivityLog());
      var agent = new AgentClient("a", "Agent", AccessMode.READ_WRITE);
      var revision = session.state().revision();
      var operations =
          List.of(
              args(
                  "op",
                  "create",
                  "alias",
                  "billing",
                  "kind",
                  "Package",
                  "ownerId",
                  MODEL.toString(),
                  "properties",
                  args("name", "Billing")),
              args(
                  "op",
                  "create",
                  "alias",
                  "money",
                  "kind",
                  "PrimitiveType",
                  "ownerId",
                  "$billing",
                  "properties",
                  args("name", "Money")),
              args(
                  "op",
                  "create",
                  "alias",
                  "invoice",
                  "kind",
                  "Class",
                  "ownerId",
                  "$billing",
                  "properties",
                  args("name", "Invoice", "isAbstract", true)),
              args(
                  "op",
                  "create",
                  "kind",
                  "Attribute",
                  "ownerId",
                  "$invoice",
                  "properties",
                  args(
                      "name",
                      "amount",
                      "typeId",
                      "$money",
                      "multiplicity",
                      "0..1",
                      "visibility",
                      "private")),
              args(
                  "op",
                  "update",
                  "id",
                  ORDER.toString(),
                  "properties",
                  args("documentation", "Edited by an agent")));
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
      var result = tools.call(agent, "apply_change_set", request);
      assertEquals("applied", result.get("outcome"));
      assertEquals(revision + 1, result.get("revision"));
      var ids = (Map<?, ?>) result.get("ids");
      var invoice = UUID.fromString((String) ids.get("invoice"));
      var element = session.state().snapshot().element(invoice).orElseThrow();
      assertEquals(UUID.fromString((String) ids.get("billing")), element.ownerId());
      assertEquals(true, ElementProperties.get(element, "isAbstract"));
      assertEquals(
          "Agent Agent: Add billing",
          session.nextUndo().orElseThrow().label(),
          "one labelled undo entry");
      assertEquals(1, session.history().size());

      // A retry with the same key returns the recorded result and changes nothing.
      var replay = tools.call(agent, "apply_change_set", request);
      assertEquals(true, replay.get("replayed"));
      assertEquals(result.get("transactionId"), replay.get("transactionId"));
      assertEquals(revision + 1, session.state().revision());
      // The same key for a different request is refused.
      var other = new LinkedHashMap<>(request);
      other.put("label", "Something else");
      fails("IDEMPOTENCY_CONFLICT", () -> tools.call(agent, "apply_change_set", other));
      var status = tools.call(agent, "get_operation_status", args("idempotencyKey", "k1"));
      assertEquals("applied", status.get("status"));
      assertEquals(
          "unknown",
          tools.call(agent, "get_operation_status", args("idempotencyKey", "never")).get("status"));

      // Stale and invalid batches change nothing, and their keys may be retried.
      var state = session.state();
      fails(
          "STALE_REVISION",
          () ->
              tools.call(
                  agent,
                  "apply_change_set",
                  args(
                      "operations",
                      List.of(args("op", "rename", "id", ORDER.toString(), "name", "X")),
                      "expectedRevision",
                      revision,
                      "idempotencyKey",
                      "k2")));
      var invalid =
          args(
              "operations",
              List.of(
                  args("op", "rename", "id", ORDER.toString(), "name", "Fine"),
                  args(
                      "op",
                      "create",
                      "kind",
                      "Attribute",
                      "ownerId",
                      PRICED.toString(),
                      "properties",
                      args("name", "x")),
                  args("op", "rename", "id", CUSTOMER.toString(), "name", "")),
              "expectedRevision",
              state.revision(),
              "idempotencyKey",
              "k3");
      var rejected = fails("REJECTED", () -> tools.call(agent, "apply_change_set", invalid));
      assertFalse(((List<?>) rejected.details().get("problems")).isEmpty());
      fails(
          "INVALID_ARGUMENT",
          () ->
              tools.call(
                  agent,
                  "apply_change_set",
                  args(
                      "operations",
                      List.of(args("op", "rename", "id", "$nope", "name", "X")),
                      "expectedRevision",
                      state.revision(),
                      "idempotencyKey",
                      "k4")));
      assertSame(state, session.state(), "rejected batches leave no partial edit");
      var retried =
          tools.call(
              agent,
              "apply_change_set",
              args(
                  "operations",
                  List.of(args("op", "rename", "id", ORDER.toString(), "name", "Fine")),
                  "expectedRevision",
                  state.revision(),
                  "idempotencyKey",
                  "k3"));
      assertEquals("applied", retried.get("outcome"));
    }
  }

  @Test
  void deletionsNeedAMatchingPreview() throws Exception {
    try (var session = open(orders(temp.resolve("m")))) {
      var tools =
          new ModelTools(
              ModelSource.live(session, "desktop-session"),
              AccessMode.READ_WRITE,
              new ActivityLog());
      var agent = new AgentClient("a", "Agent", AccessMode.READ_WRITE);
      var delete = List.of(args("op", "delete", "ids", List.of(SALES.toString())));
      var preview = tools.call(agent, "preview_change_set", args("operations", delete));
      var removed = (List<?>) ((Map<?, ?>) preview.get("changes")).get("removed");
      assertTrue(removed.size() > 3, "the preview lists descendants, relationships and views");
      var token = (String) preview.get("previewToken");
      var revision = session.state().revision();
      fails(
          "PREVIEW_REQUIRED",
          () ->
              tools.call(
                  agent,
                  "apply_change_set",
                  args(
                      "operations", delete, "expectedRevision", revision, "idempotencyKey", "d1")));
      var wider = List.of(args("op", "delete", "ids", List.of(SALES.toString(), TYPES.toString())));
      fails(
          "PREVIEW_MISMATCH",
          () ->
              tools.call(
                  agent,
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
              agent,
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
          removed.size(), ((List<?>) ((Map<?, ?>) applied.get("changes")).get("removed")).size());
      assertTrue(session.state().snapshot().element(SALES).isEmpty());
      assertTrue(session.state().structuralDiagnostics().isEmpty());
    }
  }

  @Test
  void downgradeAndRevocationApplyToTheNextCall() throws Exception {
    try (var session = open(orders(temp.resolve("m")))) {
      var tools =
          new ModelTools(
              ModelSource.live(session, "desktop-session"),
              AccessMode.READ_WRITE,
              new ActivityLog());
      var agent = new AgentClient("a", "Agent", AccessMode.READ_WRITE);
      var rename =
          args(
              "operations",
              List.of(args("op", "rename", "id", ORDER.toString(), "name", "X")),
              "expectedRevision",
              0L,
              "idempotencyKey",
              "r1");
      agent.setMode(AccessMode.READ_ONLY);
      fails("ACCESS_DENIED", () -> tools.call(agent, "apply_change_set", rename));
      tools.call(agent, "get_model_info", Map.of());
      agent.revoke();
      fails("ACCESS_DENIED", () -> tools.call(agent, "get_model_info", Map.of()));
      assertEquals(0, session.state().revision());
      assertEquals(
          List.of("get_model_info"),
          tools.visibleTools(AccessMode.READ_ONLY).stream()
              .map(ModelTools.Tool::id)
              .filter(t -> t.equals("get_model_info"))
              .toList());
      assertFalse(
          tools.visibleTools(AccessMode.READ_ONLY).stream()
              .anyMatch(t -> t.required() == AccessMode.READ_WRITE));
    }
  }

  @Test
  void agentsUndoOnlyTheirOwnChangeSetsAndOnlyWhenSafe() throws Exception {
    try (var session = open(orders(temp.resolve("m")))) {
      var tools =
          new ModelTools(
              ModelSource.live(session, "desktop-session"),
              AccessMode.READ_WRITE,
              new ActivityLog());
      var agent = new AgentClient("a", "Agent", AccessMode.READ_WRITE);
      var other = new AgentClient("b", "Other", AccessMode.READ_WRITE);
      var applied =
          tools.call(
              agent,
              "apply_change_set",
              args(
                  "operations",
                  List.of(args("op", "rename", "id", ORDER.toString(), "name", "AgentName")),
                  "expectedRevision",
                  0L,
                  "idempotencyKey",
                  "a1"));
      var operation = (String) applied.get("operationId");
      // The desktop user edits something else afterwards.
      session.execute(new Rename(CUSTOMER, "Client"));
      fails(
          "ACCESS_DENIED",
          () ->
              tools.call(
                  other,
                  "undo_change_set",
                  args("operationId", operation, "idempotencyKey", "u0")));
      var undone =
          tools.call(
              agent, "undo_change_set", args("operationId", operation, "idempotencyKey", "u1"));
      assertEquals("undone", undone.get("outcome"));
      var snapshot = session.state().snapshot();
      assertEquals("Order", ElementProperties.get(snapshot.element(ORDER).get(), "name"));
      assertEquals(
          "Client",
          ElementProperties.get(snapshot.element(CUSTOMER).get(), "name"),
          "user edit kept");
      fails(
          "UNDO_UNAVAILABLE",
          () ->
              tools.call(
                  agent,
                  "undo_change_set",
                  args("operationId", operation, "idempotencyKey", "u2")));

      // A change set whose records the user edited since cannot be undone alone.
      var second =
          tools.call(
              agent,
              "apply_change_set",
              args(
                  "operations",
                  List.of(args("op", "rename", "id", LINE_ITEM.toString(), "name", "Line")),
                  "expectedRevision",
                  session.state().revision(),
                  "idempotencyKey",
                  "a2"));
      session.execute(new Rename(LINE_ITEM, "UserLine"));
      var state = session.state();
      fails(
          "UNDO_CONFLICT",
          () ->
              tools.call(
                  agent,
                  "undo_change_set",
                  args("operationId", second.get("operationId"), "idempotencyKey", "u3")));
      assertSame(state, session.state());
    }
  }

  @Test
  void savingPersistsEveryPendingChangeAndAgentEditsWriteTheSameFilesAsDesktopEdits()
      throws Exception {
    var agentDir = orders(temp.resolve("agent"));
    var desktopDir = orders(temp.resolve("desktop"));
    try (var session = open(agentDir)) {
      var tools =
          new ModelTools(
              ModelSource.live(session, "desktop-session"),
              AccessMode.READ_WRITE,
              new ActivityLog());
      var agent = new AgentClient("a", "Agent", AccessMode.READ_WRITE);
      session.execute(new Rename(CUSTOMER, "Client"));
      tools.call(
          agent,
          "apply_change_set",
          args(
              "operations",
              List.of(
                  args("op", "rename", "id", ORDER.toString(), "name", "PurchaseOrder"),
                  args(
                      "op",
                      "update",
                      "id",
                      ORDER_TOTAL.toString(),
                      "properties",
                      args("multiplicity", "0..1", "documentation", "Total in ¤")),
                  args("op", "move", "id", CUSTOMER.toString(), "ownerId", PAYMENTS.toString())),
              "expectedRevision",
              session.state().revision(),
              "idempotencyKey",
              "s1"));
      var dry = tools.call(agent, "save_model", args("dryRun", true));
      assertEquals("preview", dry.get("outcome"));
      var pending = (Map<?, ?>) dry.get("pendingChanges");
      assertEquals(3, pending.get("recordCount"), "desktop and agent edits are both pending");
      assertTrue(session.isDirty());
      var saved = tools.call(agent, "save_model", args("idempotencyKey", "save-1"));
      assertEquals("saved", saved.get("outcome"));
      assertEquals(false, saved.get("gitCommit"));
      assertEquals(3, ((List<?>) saved.get("written")).size());
      assertFalse(session.isDirty());
      assertEquals(
          true, tools.call(agent, "save_model", args("idempotencyKey", "save-1")).get("replayed"));
    }
    try (var desktop = open(desktopDir)) {
      desktop.execute(new Rename(CUSTOMER, "Client"));
      desktop.execute(
          "edits",
          List.of(
              new Rename(ORDER, "PurchaseOrder"),
              new SetProperty(ORDER_TOTAL, "multiplicity", Multiplicity.OPTIONAL),
              new SetProperty(ORDER_TOTAL, "documentation", "Total in ¤"),
              Move.to(CUSTOMER, PAYMENTS)));
      desktop.save();
    }
    assertEquals(modelFiles(desktopDir), modelFiles(agentDir));
    try (var reopened = open(agentDir)) {
      assertEquals(
          "PurchaseOrder",
          ElementProperties.get(reopened.state().snapshot().element(ORDER).get(), "name"));
    }
  }

  @Test
  void saveConflictsAreReportedWithoutOverwritingDiskChanges() throws Exception {
    var dir = orders(temp.resolve("m"));
    try (var session = open(dir)) {
      var tools =
          new ModelTools(
              ModelSource.live(session, "standalone-session"),
              AccessMode.READ_WRITE,
              new ActivityLog());
      var agent = new AgentClient("a", "Agent", AccessMode.READ_WRITE);
      tools.call(
          agent,
          "apply_change_set",
          args(
              "operations",
              List.of(args("op", "rename", "id", ORDER.toString(), "name", "Mine")),
              "expectedRevision",
              0L,
              "idempotencyKey",
              "c1"));
      var file = dir.resolve(dev.architect.storage.ModelLayout.element(ORDER));
      var external = Files.readString(file).replace("\"Order\"", "\"Theirs\"");
      Files.writeString(file, external);
      var e = fails("EXTERNAL_CHANGE", () -> tools.call(agent, "save_model", Map.of()));
      assertTrue(e.details().get("paths").toString().contains(ORDER.toString()));
      assertEquals(external, Files.readString(file));
      assertTrue(session.isDirty());
    }
  }
}
