package dev.architect.profiles;

import static dev.architect.profiles.Fixtures.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.generic.Item;
import dev.architect.model.generic.StereotypeId;
import dev.architect.model.generic.Value;
import dev.architect.profiles.model.Names;
import dev.architect.profiles.model.Snapshot;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.*;
import org.junit.jupiter.api.Test;

/**
 * The schema 2 sample {@code samples/profiles/tasks} (FIX_ARCH.md P4 exit gate): property roles,
 * expression derivations and a model-scoped uniqueness rule in one custom profile without Java.
 */
class TasksSampleTest {
  static final Path DIR = Path.of("..", "samples", "profiles", "tasks");
  static final String NS = "com.example.tasks";
  static final StereotypeId TASK = new StereotypeId(NS, "Task");

  static ProfileEnvironment env() {
    var loaded = Profiles.load(DIR, List.of(), Capabilities.none());
    assertEquals(List.of(), loaded.problems());
    return loaded.environment();
  }

  static UUID id(String key) {
    return UUID.nameUUIDFromBytes(("tasks:" + key).getBytes(StandardCharsets.UTF_8));
  }

  @Test
  void theSampleCompilesCleanlyAndNeedsNoCapability() {
    var env = env();
    assertEquals(2, env.root().schemaVersion());
    assertTrue(env.lock().capabilities().isEmpty());
    assertEquals("title", env.nameProperty(TASK).orElseThrow().key());
    assertEquals("caption", env.labelProperty(TASK).orElseThrow().key());
    assertEquals("notes", env.documentationProperty(TASK).orElseThrow().key());
  }

  @Test
  void rolesDerivationsAndTheModelRuleWorkTogether() {
    var env = env();
    var root = id("plan");
    var b = Snapshot.create(root, "Launch", env).edit();
    var design = new Item(id("design"), root, TASK, Map.of("title", text("Design")));
    b.put(design);
    for (var key : List.of("a", "b"))
      b.put(
          new Item(
              id(key),
              design.id(),
              TASK,
              Map.of("title", text("Review"), "code", text("T-" + key.length()))));
    var s = b.build();
    assertEquals("Launch", Names.name(s, root));
    assertEquals("Design", Names.name(s, design.id()));
    assertEquals("T-1: Review", Names.name(s, id("a")));
    var review = s.item(id("a")).orElseThrow();
    assertEquals(
        new Value.Text("Launch / Design / Review"), env.value(s, review, "qualifiedName").get());
    assertEquals(Value.Int.of(2), env.value(s, design, "subtaskCount").get());
    var findings = new Validation(env).check(s);
    var titles =
        findings.stream()
            .filter(f -> f.code().equals("TASK_TITLE_UNIQUE"))
            .map(f -> f.diagnostic().message())
            .toList();
    assertEquals(
        List.of(
            "Another task here is also called Review", "Another task here is also called Review"),
        titles);
    assertTrue(
        findings.stream().anyMatch(f -> f.code().equals("DUPLICATE_VALUE")),
        "both reviews have code T-1: " + findings);
  }
}
