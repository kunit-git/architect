package dev.architect.cli;

import static dev.architect.testkit.SampleModels.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.*;
import dev.architect.model.json.StrictJson;
import dev.architect.storage.*;
import dev.architect.testkit.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/** Headless review, merge and resolution commands (P6-09, P6-10). */
class GitCommandsTest {
  @TempDir Path temp;
  final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
  final PrintStream out = new PrintStream(bytes, true, StandardCharsets.UTF_8);

  int run(String... args) {
    bytes.reset();
    return Architect.run(args, out, out);
  }

  String output() {
    return bytes.toString(StandardCharsets.UTF_8);
  }

  @AfterEach
  void reset() {
    GitCommands.gitEnvironment = Map.of();
  }

  Path model(String name, UnaryOperator<ModelSnapshot> edit) throws IOException {
    var dir = temp.resolve(name);
    try (var store = ModelStore.create(dir, MODEL, "Orders")) {
      store.save(edit.apply(SampleModels.orders()));
    }
    return dir;
  }

  static UnaryOperator<ModelSnapshot> rename(UUID id, String name) {
    return m -> m.edit().put(ElementEdits.renamed(m.elements().get(id), name)).build();
  }

  static UnaryOperator<ModelSnapshot> move(UUID id, UUID owner) {
    return m -> m.edit().put(ElementEdits.moved(m.elements().get(id), owner)).build();
  }

  @Test
  void diffPrintsChangesByElementAsTextAndJson() throws Exception {
    var a = model("a", m -> m);
    var b = model("b ✓", m -> rename(ORDER, "Bestellung").apply(move(CUSTOMER, PAYMENTS).apply(m)));
    assertEquals(0, run("diff", a.toString(), b.toString()));
    var text = output();
    assertTrue(text.startsWith("0 added, 0 deleted, 2 modified (2 model, 0 presentation)"), text);
    assertTrue(text.contains("~ Class Sales::Ordering::Bestellung (renamed)"), text);
    assertTrue(text.contains("    ownerId: Sales -> Zahlungen 💳"), text);
    assertEquals(0, run("diff", a.toString(), b.toString(), "--json"));
    var json = (dev.architect.model.json.JsonValue.JsonObject) StrictJson.parse(output());
    assertTrue(json.members().containsKey("summary"));
    assertEquals(0, run("diff", a.toString(), a.toString()));
    assertEquals("No changes\n", output().replace("\r\n", "\n"));
    assertEquals(1, run("diff", a.toString(), temp.resolve("missing").toString()));
    assertEquals(2, run("diff", a.toString()));
    assertEquals(2, run("diff", a.toString(), b.toString(), "--output", "x"));
  }

  @Test
  void mergeOfDirectoriesWritesOnlyConflictFreeResultsAndFailsInvalidOnes() throws Exception {
    var base = model("base", m -> m);
    var ours = model("ours", rename(LINE_ITEM, "Line"));
    var theirs =
        model(
            "theirs",
            m ->
                m.edit()
                    .put(
                        ElementProperties.with(
                            m.elements().get(LINE_ITEM), "visibility", Visibility.PACKAGE))
                    .build());
    var merged = temp.resolve("merged");
    assertEquals(
        0,
        run(
            "merge",
            base.toString(),
            ours.toString(),
            theirs.toString(),
            "--output",
            merged.toString()),
        output());
    var line = (UmlClass) ModelReader.load(merged).snapshot().elements().get(LINE_ITEM);
    assertEquals("Line", line.name());
    assertEquals(Visibility.PACKAGE, line.visibility());

    var conflicting = model("conflict", rename(LINE_ITEM, "Other"));
    var none = temp.resolve("none");
    assertEquals(
        1,
        run(
            "merge",
            base.toString(),
            ours.toString(),
            conflicting.toString(),
            "--output",
            none.toString()));
    assertTrue(output().contains("! PROPERTY Class Sales::Ordering::LineItem — name"), output());
    assertTrue(output().contains("    ours:   \"Line\""), output());
    assertFalse(Files.exists(none), "nothing is written with conflicts");

    var cycleA = model("cycle-a", move(SALES, PAYMENTS));
    var cycleB = model("cycle-b", move(PAYMENTS, ORDERING));
    var invalid = temp.resolve("invalid");
    assertEquals(
        1,
        run(
            "merge",
            base.toString(),
            cycleA.toString(),
            cycleB.toString(),
            "--output",
            invalid.toString()));
    assertTrue(output().contains("merge error OWNERSHIP_CYCLE"), output());
    assertEquals(
        1, run("validate", invalid.toString()), "the clean but invalid merge fails validation");
  }

  @Test
  void reviewStatusConflictsAndResolveWorkWithARealRepository() throws Exception {
    var repo = GitRepo.init(temp.resolve("repo"));
    GitCommands.gitEnvironment = repo.environment();
    var model = repo.dir().resolve("model");
    try (var store = ModelStore.create(model, MODEL, "Orders")) {
      store.save(SampleModels.orders());
    }
    repo.commitAll("base");
    repo.require("branch", "feature");
    save(model, rename(ORDER, "Ours"));
    repo.commitAll("ours");
    repo.require("checkout", "-q", "feature");
    save(model, m -> rename(ORDER, "Theirs").apply(rename(CUSTOMER, "Kunde").apply(m)));
    repo.commitAll("theirs");
    repo.require("checkout", "-q", "main");

    assertEquals(0, run("review", model.toString(), "HEAD", "feature"));
    assertTrue(output().contains("    name: \"Ours\" -> \"Theirs\""), output());
    save(model, rename(CUSTOMER, "Client"));
    assertEquals(0, run("review", model.toString()));
    assertTrue(output().contains("    name: \"顧客\" -> \"Client\""), output());
    assertEquals(0, run("git-status", model.toString()));
    assertTrue(output().contains("Branch: main"), output());
    assertTrue(output().contains("modified               model/elements/"), output());
    assertTrue(output().contains("Class Client"), output());
    repo.require("checkout", "--", ".");

    assertEquals(1, run("conflicts", model.toString()));
    assertTrue(output().contains("No merge"), output());
    assertFalse(repo.run("merge", "--no-edit", "feature").ok());
    assertEquals(1, run("conflicts", model.toString()));
    assertTrue(output().contains("Ours:   your branch main"), output());
    assertTrue(output().contains("1 conflict(s) need a decision"), output());
    assertEquals(1, run("resolve", model.toString()));
    assertTrue(output().contains("not resolved"), output());
    assertTrue(output().contains("Nothing was written"), output());
    assertFalse(ModelReader.load(model).writable());

    var choices = temp.resolve("choices.json");
    var id = "elements/" + ORDER.toString().substring(0, 2) + "/" + ORDER + ".json#name";
    Files.writeString(choices, "{\"" + id + "\": {\"value\": \"Agreed\"}}");
    assertEquals(0, run("resolve", model.toString(), "--choices", choices.toString()), output());
    assertTrue(output().contains("Finish the merge in progress"), output());
    var snapshot = ModelReader.load(model).snapshot();
    assertEquals("Agreed", snapshot.elements().get(ORDER).label());
    assertEquals("Kunde", snapshot.elements().get(CUSTOMER).label());
    assertEquals(List.of(), repo.unmergedPaths());
    assertTrue(repo.run("commit", "--no-edit").ok());
    assertEquals(0, run("git-status", model.toString()));
    assertTrue(output().contains("Model files: 0 changed"), output());
  }

  static void save(Path model, UnaryOperator<ModelSnapshot> edit) throws IOException {
    try (var store = ModelStore.open(model)) {
      store.save(edit.apply(store.snapshot()));
    }
  }

  @Test
  void usageErrorsExplainTheSyntax() {
    assertEquals(2, run("merge", "a", "b", "c"));
    assertTrue(output().contains("Usage: java -jar architect.jar merge <base-dir>"), output());
    assertEquals(2, run("resolve", "x", "--take"));
    assertEquals(2, run("git-setup", "x", "--remove", "--command", "y"));
    assertEquals(2, run("review", "x", "--allow-invalid"));
    assertEquals(2, run("merge-driver", "a"));
    assertEquals(0, run("--help"));
    assertTrue(output().contains("git-setup <dir>"), output());
  }
}
