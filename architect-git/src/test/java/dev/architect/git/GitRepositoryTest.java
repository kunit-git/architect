package dev.architect.git;

import static dev.architect.testkit.ServicesModel.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.git.RepositoryState.Operation;
import dev.architect.model.Bounds;
import dev.architect.model.generic.Value.Text;
import dev.architect.model.json.JsonValue.JsonString;
import dev.architect.profiles.Capabilities;
import dev.architect.profiles.model.Snapshot;
import dev.architect.storage.*;
import dev.architect.testkit.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 * The repository operations against the real installed Git, on a format-2 model in a mixed
 * repository (ported from the format-1 {@code GitIntegrationTest}): repository discovery, status by
 * record, explicit staging and commits, models read from commits, rebase labels, and the record
 * driver's refusal of anything but format-2 records. Merge resolution through Git is covered by
 * {@link GenericResolutionTest}.
 */
class GitRepositoryTest {
  @TempDir Path temp;
  GitRepo repo;
  Path model;
  Git git;
  final Snapshot base = ServicesModel.build();

  @BeforeEach
  void repository() throws Exception {
    repo = GitRepo.init(temp.resolve("repo"));
    model = repo.dir().resolve("model");
    try (var store = GenericStore.create(model, base)) {
      // Written with the base content.
    }
    Files.writeString(repo.dir().resolve("README.md"), "Project\n");
    repo.commitAll("base");
    repo.require("branch", "feature");
    git = Git.open(model, repo.environment());
  }

  void commitOn(String branch, UnaryOperator<Snapshot> edit) throws Exception {
    repo.require("checkout", "-q", branch);
    save(edit);
    repo.commitAll(branch + " edit");
  }

  void save(UnaryOperator<Snapshot> edit) throws Exception {
    try (var store = GenericStore.open(model, Capabilities.none())) {
      store.save(edit.apply(store.snapshot()));
    }
  }

  static UnaryOperator<Snapshot> rename(UUID id, String name) {
    return s -> s.edit().put(GenericMergeTest.with(s, id, "name", new Text(name))).build();
  }

  Snapshot current() {
    return GenericReader.load(model, Capabilities.none()).snapshot();
  }

  static String name(Snapshot s, UUID id) {
    return ((Text) s.item(id).orElseThrow().get("name").orElseThrow()).value();
  }

  @Test
  void opensTheRepositoryOfANestedModelDirectory() throws Exception {
    assertEquals("model/", git.modelPrefix());
    assertEquals(
        repo.dir().toRealPath(), git.workTree().toRealPath(), "the work tree is the repository");
    assertTrue(git.version().startsWith("git version"));
    var outside = Files.createDirectories(temp.resolve("plain"));
    var error = assertThrows(GitException.class, () -> Git.open(outside, repo.environment()));
    assertTrue(error.getMessage().contains("not inside a Git work tree"), error.getMessage());
    assertThrows(GitException.class, () -> Git.checkVersion("git version 2.29.1"));
    Git.checkVersion("git version 2.30.0.windows.1");
  }

  @Test
  void statusMapsModelFilesToRecordsAndKeepsOtherFilesApart() throws Exception {
    save(
        s ->
            s.edit()
                .removeItem(INVOICES)
                .put(GenericMergeTest.with(s, BILLING, "name", new Text("Invoicing")))
                .put(s.nodes().get(BILLING_NODE).withBounds(Bounds.of(9, 9, 160, 80)))
                .build());
    Files.writeString(repo.dir().resolve("README.md"), "Changed\n");
    var status = git.status();
    assertEquals("main", status.state().branch());
    assertEquals(Operation.NONE, status.state().operation());
    var records = status.modelFiles().stream().map(RepositoryStatus.FileStatus::record).toList();
    assertTrue(records.contains(RecordRef.element(BILLING)), records.toString());
    assertTrue(records.contains(RecordRef.node(MAP, BILLING_NODE)), records.toString());
    var deleted =
        status.modelFiles().stream()
            .filter(f -> RecordRef.element(INVOICES).equals(f.record()))
            .findFirst()
            .orElseThrow();
    assertEquals("deleted", deleted.description());
    assertEquals(List.of("README.md"), status.otherFiles().stream().map(f -> f.path()).toList());
    assertEquals("modified", status.otherFiles().getFirst().description());
  }

  @Test
  void commitsExactlyTheStagedModelFilesAndPreservesOtherChanges() throws Exception {
    save(rename(BILLING, "Invoicing"));
    Files.writeString(repo.dir().resolve("README.md"), "Unrelated work\n");
    var modelPaths = git.status().unstagedModelFiles().stream().map(f -> f.path()).toList();
    assertEquals(List.of("model/" + ModelLayout.element(BILLING)), modelPaths);
    git.stage(modelPaths);
    var staged = git.status().stagedPaths();
    assertEquals(modelPaths, staged);
    var stale = assertThrows(GitException.class, () -> git.commit("Rename", List.of("README.md")));
    assertTrue(stale.getMessage().contains("staged files changed"), stale.getMessage());
    assertThrows(GitException.class, () -> git.commit("  ", staged));
    var commit = git.commit("Rename Billing", staged);
    assertEquals(commit, git.state().head());
    assertEquals(modelPaths, repo.lastCommitPaths());
    assertEquals("Unrelated work\n", Files.readString(repo.dir().resolve("README.md")));
    var after = git.status();
    assertTrue(after.modelFiles().isEmpty());
    assertEquals(List.of("README.md"), after.otherFiles().stream().map(f -> f.path()).toList());
    git.stage(List.of("README.md"));
    git.unstage(List.of("README.md"));
    assertEquals(List.of(), git.status().stagedPaths());
  }

  @Test
  void stagesAndUnstagesMorePathsThanFitOnACommandLine() throws Exception {
    // More paths than a command line holds: about 1.5 MB, over macOS' 1 MB ARG_MAX; on Windows,
    // where creating and staging files is far slower, about 160 KB, well over its 32 KB.
    // Names stay short enough that the full path fits Windows' 260-character MAX_PATH.
    boolean windows = System.getProperty("os.name").startsWith("Windows");
    var dir = Files.createDirectories(repo.dir().resolve("many"));
    var paths = new ArrayList<String>();
    for (int i = 0; i < (windows ? 1_500 : 14_000); i++) {
      var name = String.format("%05d-%s.txt", i, "x".repeat(90));
      Files.writeString(dir.resolve(name), "file " + i + "\n");
      paths.add("many/" + name);
    }
    git.stage(paths);
    assertEquals(paths.size(), git.status().stagedPaths().size());
    git.unstage(paths);
    assertEquals(List.of(), git.status().stagedPaths());
  }

  @Test
  void readsTheModelOfAnyCommitWithoutTouchingTheWorkTree() throws Exception {
    commitOn("feature", rename(BILLING, "Theirs"));
    repo.require("checkout", "-q", "main");
    save(rename(BILLING, "Unsaved in Git"));
    var feature = git.loadGeneric("feature", Capabilities.none());
    assertEquals(List.of(), feature.diagnostics());
    assertEquals("Theirs", name(feature.snapshot(), BILLING));
    assertTrue(
        GenericDiff.between(base, git.loadGeneric("main", Capabilities.none()).snapshot())
            .changes()
            .isEmpty());
    assertEquals("Unsaved in Git", name(current(), BILLING));
    assertThrows(GitException.class, () -> git.loadGeneric("no-such-branch", Capabilities.none()));
    var review =
        GenericDiff.between(git.loadGeneric("HEAD", Capabilities.none()).snapshot(), current());
    assertEquals(List.of(BILLING), review.changes().stream().map(c -> c.id()).toList());
  }

  @Test
  void rebaseConflictNamesTheReplayedCommitTheirsAndContinuesInGit() throws Exception {
    commitOn("main", rename(BILLING, "Upstream"));
    commitOn("feature", rename(BILLING, "Mine"));
    assertFalse(repo.run("rebase", "main").ok());
    var state = git.state();
    assertEquals(Operation.REBASE, state.operation());
    assertTrue(state.inputs().theirsLabel().contains("your commit being replayed from feature"));
    assertTrue(state.inputs().oursLabel().contains("branch main"), state.inputs().oursLabel());
    var session = GenericConflictSession.start(git, Capabilities.none());
    var c = session.result().decisions().getFirst();
    assertEquals(new JsonString("Upstream"), c.ours());
    assertEquals(new JsonString("Mine"), c.theirs());
    session.apply(Map.of(c.key(), Resolution.theirs()), false);
    var refused =
        assertThrows(GitException.class, () -> git.commit("x", git.status().stagedPaths()));
    assertTrue(refused.getMessage().contains("rebase --continue"), refused.getMessage());
    assertTrue(repo.run("rebase", "--continue").ok());
    assertEquals(Operation.NONE, git.state().operation());
    assertEquals("Mine", name(current(), BILLING));
    assertEquals(
        "Upstream",
        name(git.loadGeneric("HEAD~1", Capabilities.none()).snapshot(), BILLING),
        "history kept");
  }

  @Test
  void theRecordDriverOnlyMergesFormatTwoRecords() throws Exception {
    var path = "model/" + ModelLayout.element(BILLING);
    var bytes = Files.readAllBytes(model.resolve(ModelLayout.element(BILLING)));
    assertTrue(RecordMergeDriver.merge(path, bytes, bytes, bytes, 7).clean());
    var formatOne =
        """
        {"id":"%s","type":"class","name":"Order"}
        """
            .formatted(BILLING)
            .getBytes(StandardCharsets.UTF_8);
    var refused = RecordMergeDriver.merge(path, formatOne, formatOne, formatOne, 7);
    assertFalse(refused.clean());
    assertEquals(List.of("not a format-2 model record"), refused.conflicts());
    assertTrue(new String(refused.bytes(), StandardCharsets.UTF_8).startsWith("<<<<<<< ours\n"));
    var broken =
        RecordMergeDriver.merge(path, bytes, bytes, "{".getBytes(StandardCharsets.UTF_8), 7);
    assertFalse(broken.clean());
    assertEquals(
        List.of("not a model record"),
        RecordMergeDriver.merge("README.md", bytes, bytes, bytes, 7).conflicts());
    assertEquals(
        Optional.of(RecordRef.node(MAP, BILLING_NODE)),
        RecordRef.ofPath(ModelLayout.node(MAP, BILLING_NODE), null));
  }

  @Test
  void initCreatesARepositoryOnlyOutsideAWorkTree() throws Exception {
    assertFalse(Git.init(model, repo.environment()), "a model inside a repository keeps it");
    var standalone = Files.createDirectories(temp.resolve("standalone"));
    assertTrue(Git.init(standalone, repo.environment()));
    var opened = Git.open(standalone, repo.environment());
    assertEquals(standalone.toRealPath(), opened.workTree().toRealPath());
    assertEquals("", opened.modelPrefix());
    assertFalse(Git.init(standalone, repo.environment()), "a second init changes nothing");
    var missing = Map.of("ARCHITECT_GIT", temp.resolve("no-such-git").toString());
    assertThrows(GitException.class, () -> Git.init(temp.resolve("standalone"), missing));
  }
}
