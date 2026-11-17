package dev.architect.mcp;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.application.ApplicationRuntime;
import dev.architect.commands.generic.Session;
import dev.architect.model.generic.Value;
import dev.architect.profiles.Capabilities;
import dev.architect.profiles.Profiles;
import dev.architect.profiles.model.Snapshot;
import dev.architect.storage.GenericStore;
import dev.architect.testkit.TestProfiles;
import java.nio.file.Path;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * An agent works with the tasks sample (FIX_ARCH.md P4b): items are named by {@code title}, shown
 * by their derived caption and documented in {@code notes}, through the same tools as any profile.
 */
class PropertyRolesToolsTest {
  @TempDir Path temp;
  final AgentClient writer = new AgentClient("w", "Writer", AccessMode.READ_WRITE);
  static final UUID PLAN = UUID.fromString("00000000-0000-4000-8000-0000000000a1");

  static Map<String, Object> args(Object... pairs) {
    var out = new LinkedHashMap<String, Object>();
    for (int i = 0; i < pairs.length; i += 2) out.put((String) pairs[i], pairs[i + 1]);
    return out;
  }

  @Test
  void anAgentCreatesAndReadsTasksByTheirRoles() throws Exception {
    var env = Profiles.load(TestProfiles.tasksDir(), List.of(), Capabilities.none()).environment();
    var dir = temp.resolve("launch");
    try (var store = GenericStore.create(dir, Snapshot.create(PLAN, "Launch", env))) {}
    try (var session = Session.open(dir)) {
      var tools =
          new ProfileTools(
              ProfileSource.live(session, "standalone-session"),
              AccessMode.READ_WRITE,
              new ActivityLog(),
              ApplicationRuntime.standard());
      var info = tools.call(writer, "get_model_info", args("catalog", false));
      assertEquals("Launch", ((Map<?, ?>) info.get("model")).get("name"));
      var applied =
          tools.call(
              writer,
              "apply_change_set",
              args(
                  "operations",
                  List.of(
                      args(
                          "op", "create",
                          "alias", "design",
                          "stereotype", "com.example.tasks:Task",
                          "ownerId", PLAN.toString(),
                          "values", Map.of("title", "Design", "notes", "Sketch the page"))),
                  "expectedSessionId",
                  session.state().sessionId().toString(),
                  "expectedRevision",
                  info.get("revision"),
                  "expectedEnvironment",
                  info.get("environment"),
                  "idempotencyKey",
                  "k1"));
      assertEquals("applied", applied.get("outcome"), applied.toString());
      var design = UUID.fromString((String) ((Map<?, ?>) applied.get("ids")).get("design"));
      var item = session.state().snapshot().item(design).orElseThrow();
      assertEquals(new Value.Text("T-1"), item.values().get("code"), "the sequence assigned it");
      var children = tools.call(writer, "list_children", Map.of());
      var names =
          ((List<?>) children.get("items")).stream().map(i -> ((Map<?, ?>) i).get("name")).toList();
      assertEquals(List.of("T-1: Design"), names, "items are shown by their label");
    }
  }
}
