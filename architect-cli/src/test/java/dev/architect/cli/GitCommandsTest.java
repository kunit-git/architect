package dev.architect.cli;

import static dev.architect.profile.uml.UmlSamples.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.generic.Value;
import dev.architect.model.json.StrictJson;
import dev.architect.profile.uml.UmlSamples;
import dev.architect.profiles.model.Snapshot;
import dev.architect.storage.*;
import dev.architect.testkit.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/** Headless review, merge and resolution commands on UML-profile models (P6-09, P6-10). */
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

  Path model(String name, UnaryOperator<Snapshot> edit) {
    return UmlSamples.write(temp.resolve(name), edit.apply(UmlSamples.orders()));
  }

  static UnaryOperator<Snapshot> set(UUID id, String key, Value value) {
    return m -> m.edit().put(m.item(id).orElseThrow().with(key, value)).build();
  }

  static UnaryOperator<Snapshot> rename(UUID id, String name) {
    return set(id, "name", new Value.Text(name));
  }

  static UnaryOperator<Snapshot> move(UUID id, UUID owner) {
    return m -> m.edit().put(m.item(id).orElseThrow().withOwner(owner, null)).build();
  }

  static Snapshot read(Path dir) {
    return GenericReader.load(dir, UmlSamples.capabilities()).snapshot();
  }

  static String name(Snapshot s, UUID id) {
    return ((Value.Text) s.item(id).orElseThrow().get("name").orElseThrow()).value();
  }

  @Test
  void diffPrintsChangesByItemAsTextAndJson() throws Exception {
    var a = model("a", m -> m);
    var b = model("b ✓", m -> rename(ORDER, "Bestellung").apply(move(CUSTOMER, PAYMENTS).apply(m)));
    assertEquals(0, run("diff", a.toString(), b.toString()), output());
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
    var theirs = model("theirs", set(LINE_ITEM, "visibility", new Value.Literal("package")));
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
    var line = read(merged).item(LINE_ITEM).orElseThrow();
    assertEquals(new Value.Text("Line"), line.get("name").orElseThrow());
    assertEquals(new Value.Literal("package"), line.get("visibility").orElseThrow());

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
    assertTrue(
        output().contains("! PROPERTY Class Sales::Ordering::Line — properties.name"), output());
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
    assertTrue(output().contains("OWNERSHIP_CYCLE"), output());
  }

  @Test
  void reviewStatusConflictsAndResolveWorkWithARealRepository() throws Exception {
    var repo = GitRepo.init(temp.resolve("repo"));
    GitCommands.gitEnvironment = repo.environment();
    var model = UmlSamples.write(repo.dir().resolve("model"), UmlSamples.orders());
    repo.commitAll("base");
    repo.require("branch", "feature");
    save(model, rename(ORDER, "Ours"));
    repo.commitAll("ours");
    repo.require("checkout", "-q", "feature");
    save(model, m -> rename(ORDER, "Theirs").apply(rename(CUSTOMER, "Kunde").apply(m)));
    repo.commitAll("theirs");
    repo.require("checkout", "-q", "main");

    assertEquals(0, run("review", model.toString(), "HEAD", "feature"), output());
    assertTrue(output().contains("    properties.name: \"Ours\" -> \"Theirs\""), output());
    save(model, rename(CUSTOMER, "Client"));
    assertEquals(0, run("review", model.toString()));
    assertTrue(output().contains("    properties.name: \"顧客\" -> \"Client\""), output());
    assertEquals(0, run("git-status", model.toString()));
    assertTrue(output().contains("Branch: main"), output());
    assertTrue(output().contains("modified               model/elements/"), output());
    assertTrue(output().contains("Class Sales::Client"), output());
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
    assertFalse(GenericReader.load(model, UmlSamples.capabilities()).writable());

    var choices = temp.resolve("choices.json");
    var id = "elements/" + ORDER.toString().substring(0, 2) + "/" + ORDER + ".json#properties.name";
    Files.writeString(choices, "{\"" + id + "\": {\"value\": \"Agreed\"}}");
    assertEquals(0, run("resolve", model.toString(), "--choices", choices.toString()), output());
    assertTrue(output().contains("Finish the merge in progress"), output());
    var snapshot = read(model);
    assertEquals("Agreed", name(snapshot, ORDER));
    assertEquals("Kunde", name(snapshot, CUSTOMER));
    assertEquals(List.of(), repo.unmergedPaths());
    assertTrue(repo.run("commit", "--no-edit").ok());
    assertEquals(0, run("git-status", model.toString()));
    assertTrue(output().contains("Model files: 0 changed"), output());
  }

  static void save(Path model, UnaryOperator<Snapshot> edit) throws IOException {
    try (var store = GenericStore.open(model, UmlSamples.capabilities())) {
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

  @Test
  void projectStatusConflictsResolveAndSetupWorkOnTheWholeProject() throws Exception {
    var repo = GitRepo.init(temp.resolve("repo"));
    GitCommands.gitEnvironment = repo.environment();
    var root = repo.dir().resolve("design");
    var project = dev.architect.project.Project.create(root, "Design");
    project = project.importModel(model("src", m -> m), UmlSamples.capabilities()).project();
    var orders = project.folder(project.models().getFirst());
    Files.writeString(repo.dir().resolve("README.md"), "Repository\n");
    repo.commitAll("base");

    // Status groups by model, project and outside files.
    try (var store = GenericStore.open(orders, UmlSamples.capabilities())) {
      store.save(rename(ORDER, "Bestellung").apply(store.snapshot()));
    }
    Files.writeString(repo.dir().resolve("README.md"), "Changed\n");
    assertEquals(0, run("git-status", root.toString()), output());
    var text = output();
    assertTrue(text.contains("Project: Design (design/)"), text);
    assertTrue(text.contains("): 1 changed"), text);
    assertTrue(text.contains("Class Sales::Ordering::Bestellung"), text);
    assertTrue(text.contains("Outside the project: 1 changed"), text);
    repo.require("checkout", "--", ".");

    // The project file merges by model, through the merge driver and through resolve.
    assertEquals(0, run("git-setup", root.toString(), "--command", "architect"), output());
    assertTrue(output().contains("design/models/*/elements/** merge=architect"), output());
    assertTrue(output().contains("design/architect-project.json merge=architect"), output());
    assertEquals(0, run("git-setup", root.toString(), "--remove"), output());
    repo.require("branch", "feature");
    dev.architect.project.Project.open(root).createModel("Alpha", UmlSamples.environment());
    repo.commitAll("alpha");
    repo.require("checkout", "-q", "feature");
    dev.architect.project.Project.open(root).createModel("Beta", UmlSamples.environment());
    repo.commitAll("beta");
    repo.require("checkout", "-q", "main");
    assertFalse(repo.run("merge", "--no-edit", "feature").ok());
    assertEquals(1, run("conflicts", root.toString()), output());
    assertTrue(output().contains("architect-project.json: conflicted"), output());
    assertEquals(2, run("resolve", root.toString(), "--take", "ours"), output());
    assertEquals(0, run("resolve", root.toString()), output());
    assertTrue(output().contains("Merged architect-project.json (3 model(s))"), output());
    assertEquals(List.of(), repo.unmergedPaths());
    assertEquals(3, dev.architect.project.Project.open(root).models().size());
    assertEquals(0, run("conflicts", root.toString()), output());
  }

  @Test
  void mergeDriverMergesProjectFilesByModel() throws Exception {
    var base = dev.architect.project.ProjectManifest.create("P");
    var ours =
        base.with(
            new dev.architect.project.ProjectManifest.ModelEntry(UUID.randomUUID(), "models/a"));
    var theirs =
        base.with(
            new dev.architect.project.ProjectManifest.ModelEntry(UUID.randomUUID(), "models/b"));
    var o = temp.resolve("o");
    var b = temp.resolve("b");
    var t = temp.resolve("t");
    Files.write(b, base.bytes());
    Files.write(o, ours.bytes());
    Files.write(t, theirs.bytes());
    assertEquals(
        0,
        run(
            "merge-driver",
            b.toString(),
            o.toString(),
            t.toString(),
            "7",
            "p/architect-project.json"),
        output());
    assertEquals(
        2, dev.architect.project.ProjectManifest.read(Files.readAllBytes(o)).models().size());

    var renamed = new dev.architect.project.ProjectManifest(1, base.id(), "Q", List.of());
    Files.write(o, renamed.bytes());
    Files.write(t, new dev.architect.project.ProjectManifest(1, base.id(), "R", List.of()).bytes());
    assertEquals(
        1,
        run(
            "merge-driver",
            b.toString(),
            o.toString(),
            t.toString(),
            "7",
            "architect-project.json"),
        output());
    assertTrue(Files.readString(o).startsWith("<<<<<<< ours"), Files.readString(o));
    assertTrue(output().contains("renamed the project"), output());
  }
}
