package dev.architect.profiles;

import static dev.architect.profiles.Fixtures.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.generic.Value;
import dev.architect.profiles.model.Names;
import dev.architect.profiles.model.Snapshot;
import java.util.*;
import org.junit.jupiter.api.Test;

/**
 * Property roles (FIX_ARCH.md P4b, ADR 0019 §4): a profile names its items by {@code title} and
 * documents them in {@code notes}, and generic code finds both by role; schema 1 profiles keep the
 * {@code name} and {@code documentation} defaults.
 */
class PropertyRoleTest {
  private static final String T = "com.example.test";
  private static final String AT = T + "@1.0.0/";

  static final String MODEL =
      "{'id': 'Model', 'label': 'Model', 'properties': [{'key': 'title', 'label': 'Title',"
          + " 'type': 'text', 'role': 'name'}], 'contains': [{'role': 'tasks', 'targets': ['Task']}]}";

  static final String TASK =
      "{'id': 'Task', 'label': 'Task', 'contains': [{'role': 'tasks', 'targets': ['Task']}],"
          + " 'properties': ["
          + "{'key': 'title', 'label': 'Title', 'type': 'text', 'role': 'name'},"
          + "{'key': 'notes', 'label': 'Notes', 'type': 'text', 'role': 'documentation'},"
          + "{'key': 'name', 'label': 'Code', 'type': 'text'},"
          + "{'key': 'caption', 'label': 'Caption', 'type': 'text', 'derived': true, 'role': 'label',"
          + " 'derivation': {'expr': {'if': {'present': {'prop': 'name'}},"
          + " 'then': {'concat': [{'prop': 'name'}, ': ', {'prop': 'title'}]},"
          + " 'else': {'prop': 'title'}}}}]}";

  static Pkg pkg(String task) {
    return new Pkg(T)
        .schema(2)
        .file("stereotypes/model.json", MODEL)
        .file("stereotypes/task.json", task);
  }

  static ProfileEnvironment env() {
    var loaded = compile(pkg(TASK).build());
    assertTrue(loaded.ok(), () -> loaded.problems().toString());
    assertEquals(List.of(), loaded.problems());
    return loaded.environment();
  }

  @Test
  void theEnvironmentFindsPropertiesByRole() {
    var env = env();
    var task = sid(T + ":Task");
    assertEquals("title", env.nameProperty(task).orElseThrow().key());
    assertEquals("caption", env.labelProperty(task).orElseThrow().key());
    assertEquals("notes", env.documentationProperty(task).orElseThrow().key());
    assertEquals("title", env.nameProperty(sid(T + ":Model")).orElseThrow().key());
    assertTrue(env.documentationProperty(sid(T + ":Model")).isEmpty());
  }

  @Test
  void schema1KeysKeepTheirDefaultRoles() {
    var env = services();
    var service = sid(SERVICES + ":Service");
    assertEquals("name", env.nameProperty(service).orElseThrow().key());
    assertTrue(env.labelProperty(service).isEmpty());
  }

  @Test
  void namesUseTheRolesOfTheItemsStereotype() {
    var env = env();
    var root = UUID.nameUUIDFromBytes("root".getBytes());
    var s = Snapshot.create(root, "Plan", env);
    assertEquals("Plan", Names.name(s, root), "a new model is named through the name role");
    var b = s.edit();
    var a = UUID.nameUUIDFromBytes("a".getBytes());
    var c = UUID.nameUUIDFromBytes("c".getBytes());
    b.put(
        new dev.architect.model.generic.Item(
            a, root, sid(T + ":Task"), Map.of("title", text("Write"), "notes", text("Long text"))));
    b.put(
        new dev.architect.model.generic.Item(
            c, a, sid(T + ":Task"), Map.of("title", text("Draft"), "name", text("T-1"))));
    s = b.build();
    var task = s.item(a).orElseThrow();
    assertEquals("Write", Names.name(s, a), "the label falls back to the title");
    assertEquals("T-1: Draft", Names.name(s, c), "a derived label is shown");
    assertEquals("Write::Draft", Names.qualified(s, c), "qualified names use names, not labels");
    assertEquals(Optional.of("Long text"), Names.documentation(env, s, task));
    assertEquals(Optional.of("title"), Names.writableName(env, task));
    assertEquals(text("Renamed"), Names.withName(env, task, "Renamed").values().get("title"));
    assertEquals(
        "Write: T-1: Draft",
        Labels.message(env, s, "{title}: {ref}", task.with("ref", new Value.Ref(c))));
  }

  @Test
  void aRoleIsDeclaredOnASingleValuedTextAndANameIsStored() {
    var many =
        TASK.replace("'role': 'documentation'}", "'role': 'documentation', 'multiplicity': '*'}");
    assertTrue(
        errors(compile(pkg(many).build()).problems())
            .contains("INVALID_DEFINITION " + AT + "stereotypes/task.json#/properties/1/role"));
    var derived =
        TASK.replace(
            "{'key': 'title', 'label': 'Title', 'type': 'text', 'role': 'name'},",
            "{'key': 'title', 'label': 'Title', 'type': 'text', 'role': 'name', 'derived': true},");
    assertTrue(
        errors(compile(pkg(derived).build()).problems())
            .contains("INVALID_DEFINITION " + AT + "stereotypes/task.json#/properties/0/role"));
    var unknown = TASK.replace("'role': 'documentation'", "'role': 'summary'");
    assertTrue(
        errors(compile(pkg(unknown).build()).problems())
            .contains("INVALID_DEFINITION " + AT + "stereotypes/task.json#/properties/1/role"));
  }

  @Test
  void twoPropertiesWithOneRoleAreAmbiguousUnlessOneDeclarerSpecializesTheOther() {
    var twice =
        TASK.replace(
            "{'key': 'name', 'label': 'Code', 'type': 'text'}",
            "{'key': 'name', 'label': 'Code', 'type': 'text', 'role': 'name'}");
    assertEquals(
        List.of("AMBIGUOUS_PROPERTY " + AT + "stereotypes/task.json#"),
        errors(compile(pkg(twice).build()).problems()));
    var special =
        pkg(TASK)
            .file(
                "stereotypes/epic.json",
                "{'id': 'Epic', 'label': 'Epic', 'specializes': ['Task'], 'properties': [{'key':"
                    + " 'heading', 'label': 'Heading', 'type': 'text', 'role': 'name'}]}");
    var loaded = compile(special.build());
    assertTrue(loaded.ok(), () -> loaded.problems().toString());
    assertEquals(
        "heading", loaded.environment().nameProperty(sid(T + ":Epic")).orElseThrow().key());
    var a =
        "{'id': 'A', 'label': 'A', 'abstract': true, 'properties': [{'key': 'x', 'label': 'X',"
            + " 'type': 'text', 'role': 'name'}]}";
    var b = a.replace("'A'", "'B'").replace("'x'", "'y'");
    var diamond =
        pkg(TASK)
            .file("stereotypes/a.json", a)
            .file("stereotypes/b.json", b)
            .file("stereotypes/c.json", "{'id': 'C', 'label': 'C', 'specializes': ['A', 'B']}");
    assertEquals(
        List.of("AMBIGUOUS_PROPERTY " + AT + "stereotypes/c.json#"),
        errors(compile(diamond.build()).problems()));
  }

  @Test
  void aRedeclarationKeepsItsRole() {
    var override =
        pkg(TASK)
            .file(
                "stereotypes/epic.json",
                "{'id': 'Epic', 'label': 'Epic', 'specializes': ['Task'], 'properties': [{'key':"
                    + " 'notes', 'label': 'Notes', 'type': 'text', 'role': 'label'}]}");
    assertEquals(
        List.of("INCOMPATIBLE_OVERRIDE " + AT + "stereotypes/epic.json#/properties/0/role"),
        errors(compile(override.build()).problems()));
  }

  @Test
  void aSchema2RootWithoutANameIsAWarningAndRoleIsASchema2Key() {
    var nameless =
        new Pkg(T).schema(2).file("stereotypes/model.json", "{'id': 'Model', 'label': 'Model'}");
    var loaded = compile(nameless.build());
    assertTrue(loaded.ok());
    assertEquals(
        List.of("ROOT_WITHOUT_NAME " + AT + "profile.json#/rootStereotype"),
        codes(loaded.problems()));
    var schema1 = pkg(TASK).schema(1);
    assertTrue(
        errors(compile(schema1.build()).problems())
            .contains("UNKNOWN_KEY " + AT + "stereotypes/task.json#/properties/0/role"));
  }
}
