package dev.architect.mcp;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.generic.Editor;
import dev.architect.commands.generic.ProfileRuntime;
import dev.architect.commands.generic.Session;
import dev.architect.commands.generic.TextEdits;
import dev.architect.diagrams.profile.Layouts;
import dev.architect.profile.kerml.KermlProfile;
import dev.architect.profiles.*;
import dev.architect.profiles.model.Snapshot;
import dev.architect.storage.GenericStore;
import java.nio.file.Path;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * An agent reads and edits a KerML model as text (ADR 0018, phase 5): get_text prints a scope,
 * preview_text_edit shows what an edited text changes, and apply_text_edit applies it as one
 * undoable transaction guarded like a change set; deletions need the preview's token.
 */
class TextToolsTest {
  @TempDir Path temp;
  final AgentClient reader = new AgentClient("r", "Reader", AccessMode.READ_ONLY);
  final AgentClient writer = new AgentClient("w", "Writer", AccessMode.READ_WRITE);

  static Map<String, Object> args(Object... pairs) {
    var out = new LinkedHashMap<String, Object>();
    for (int i = 0; i < pairs.length; i += 2) out.put((String) pairs[i], pairs[i + 1]);
    return out;
  }

  @Test
  @SuppressWarnings("unchecked")
  void anAgentReadsPreviewsAndAppliesText() throws Exception {
    var capabilities = KermlProfile.install(Capabilities.none());
    var runtime = new ProfileRuntime(capabilities, Map.of(), Layouts.standard());
    var env =
        Profiles.compile(KermlProfile.bundledPackage(), Repository.empty(), capabilities)
            .environment();
    var dir = temp.resolve("m");
    var initial = Snapshot.create(UUID.randomUUID(), "M", env);
    // Content written through the text notation.
    var seed = new Editor(initial, UUID::randomUUID, 10, Map.of());
    var notation = TextEdits.notation(env).orElseThrow();
    seed.execute(
        TextEdits.edit(
            TextEdits.read(
                notation,
                initial,
                initial.modelId(),
                "package P { class Vehicle; class Car specializes Vehicle; }",
                null,
                UUID::randomUUID)));
    try (var store = GenericStore.create(dir, seed.state().snapshot())) {}

    try (var session =
        Session.open(dir, capabilities, Map.of(), UUID::randomUUID, Editor.DEFAULT_HISTORY_LIMIT)) {
      var tools =
          new ProfileTools(
              ProfileSource.live(session, "desktop-session"),
              AccessMode.READ_WRITE,
              new ActivityLog(),
              runtime);
      var text = tools.call(reader, "get_text", Map.of());
      var printed = (String) text.get("text");
      assertTrue(printed.contains("class Car specializes Vehicle;"), printed);
      var pkg =
          session.state().snapshot().children(session.state().snapshot().modelId()).getFirst();
      var vehicle =
          session.state().snapshot().children(pkg.id()).stream()
              .filter(i -> i.values().get("name").toString().contains("Vehicle"))
              .findFirst()
              .orElseThrow()
              .id();
      assertTrue(((Map<String, Object>) text.get("elements")).containsKey(vehicle.toString()));
      var sessionId = text.get("sessionId");

      // A rename: previewed, then applied; the element keeps its ID.
      var renamed = printed.replace("Vehicle", "Auto");
      var preview =
          tools.call(
              reader,
              "preview_text_edit",
              args("text", renamed, "expectedSessionId", sessionId, "expectedRevision", 0));
      assertEquals("valid", preview.get("outcome"), preview.toString());
      assertEquals(List.of(), preview.get("deletions"));
      var applied =
          tools.call(
              writer,
              "apply_text_edit",
              args(
                  "text",
                  renamed,
                  "expectedSessionId",
                  sessionId,
                  "expectedRevision",
                  0,
                  "idempotencyKey",
                  "rename-1"));
      assertEquals("applied", applied.get("outcome"), applied.toString());
      assertEquals(
          "Auto",
          ((dev.architect.model.generic.Value.Text)
                  session.state().snapshot().item(vehicle).orElseThrow().values().get("name"))
              .value());
      assertEquals(1L, session.state().revision());

      // A deletion needs the preview's token.
      var shorter =
          ((String) tools.call(reader, "get_text", Map.of()).get("text"))
              .replace("class Car specializes Auto;", "");
      var refused =
          assertThrows(
              ToolError.class,
              () ->
                  tools.call(
                      writer,
                      "apply_text_edit",
                      args(
                          "text",
                          shorter,
                          "expectedSessionId",
                          sessionId,
                          "expectedRevision",
                          1,
                          "idempotencyKey",
                          "delete-1")));
      assertEquals("PREVIEW_REQUIRED", refused.code());
      var deleting =
          tools.call(
              reader,
              "preview_text_edit",
              args("text", shorter, "expectedSessionId", sessionId, "expectedRevision", 1));
      assertEquals(1, ((List<?>) deleting.get("deletions")).size(), deleting.toString());
      var deleted =
          tools.call(
              writer,
              "apply_text_edit",
              args(
                  "text",
                  shorter,
                  "expectedSessionId",
                  sessionId,
                  "expectedRevision",
                  1,
                  "idempotencyKey",
                  "delete-2",
                  "previewToken",
                  deleting.get("previewToken")));
      assertEquals("applied", deleted.get("outcome"));

      // A text with errors changes nothing.
      var invalid =
          tools.call(
              reader,
              "preview_text_edit",
              args(
                  "text", "package P { class Car specializes ; }", "expectedSessionId", sessionId));
      assertEquals("invalid", invalid.get("outcome"));
      assertFalse(((List<?>) invalid.get("diagnostics")).isEmpty());
      var bad =
          assertThrows(
              ToolError.class,
              () ->
                  tools.call(
                      writer,
                      "apply_text_edit",
                      args(
                          "text",
                          "package P { class Car specializes ; }",
                          "expectedSessionId",
                          sessionId,
                          "expectedRevision",
                          2,
                          "idempotencyKey",
                          "bad-1")));
      assertEquals("TEXT_INVALID", bad.code());
      assertEquals(2L, session.state().revision());
    }
  }

  @Test
  void anArchiveTravelsAsBase64() throws Exception {
    var capabilities = KermlProfile.install(Capabilities.none());
    var runtime = new ProfileRuntime(capabilities, Map.of(), Layouts.standard());
    var env =
        Profiles.compile(KermlProfile.bundledPackage(), Repository.empty(), capabilities)
            .environment();
    var dir = temp.resolve("k");
    var initial = Snapshot.create(UUID.randomUUID(), "K", env);
    var seed = new Editor(initial, UUID::randomUUID, 10, Map.of());
    seed.execute(
        TextEdits.edit(
            TextEdits.read(
                TextEdits.notation(env).orElseThrow(),
                initial,
                initial.modelId(),
                "package P { class A; }",
                null,
                UUID::randomUUID)));
    try (var store = GenericStore.create(dir, seed.state().snapshot())) {}
    dev.architect.interchange.Formats.install(
        List.of(dev.architect.interchange.sysml.KparFormat.INSTANCE));
    try (var session =
        Session.open(dir, capabilities, Map.of(), UUID::randomUUID, Editor.DEFAULT_HISTORY_LIMIT)) {
      var tools =
          new ProfileTools(
              ProfileSource.live(session, "desktop-session"),
              AccessMode.READ_WRITE,
              new ActivityLog(),
              runtime);
      var export = tools.call(reader, "export_model", args("format", "kpar"));
      assertEquals("base64", export.get("encoding"));
      var content = (String) export.get("content");
      var preview =
          tools.call(
              reader,
              "preview_import",
              args("format", "kpar", "content", content, "encoding", "base64", "source", "k"));
      assertEquals(0, preview.get("created"), preview.toString());
      assertEquals(0, preview.get("updated"), preview.toString());
      var thrown =
          assertThrows(
              ToolError.class,
              () ->
                  tools.call(
                      reader,
                      "preview_import",
                      args(
                          "format", "kpar", "content", "%%", "encoding", "base64", "source", "k")));
      assertTrue(thrown.getMessage().contains("base64"), thrown.getMessage());
    } finally {
      dev.architect.interchange.Formats.install(List.of());
    }
  }
}
