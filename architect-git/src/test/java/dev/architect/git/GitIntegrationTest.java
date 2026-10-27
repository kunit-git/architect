package dev.architect.git;

import static dev.architect.testkit.SampleModels.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.git.RepositoryState.Operation;
import dev.architect.model.*;
import dev.architect.model.json.StrictJson;
import dev.architect.storage.*;
import dev.architect.testkit.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 * The Phase 6 branch scenario suite against the real installed Git: repository status by record,
 * models read from commits, explicit staging and commits in a mixed repository, and semantic
 * conflict resolution of merges and rebases (P6-04 … P6-08).
 */
class GitIntegrationTest {
  @TempDir Path temp;
  GitRepo repo;
  Path model;
  Git git;

  @BeforeEach
  void base() throws Exception {
    repo = GitRepo.init(temp.resolve("repo"));
    model = repo.dir().resolve("model");
    try (var store = ModelStore.create(model, MODEL, "Orders")) {
      store.save(SampleModels.orders());
    }
    Files.writeString(repo.dir().resolve("README.md"), "Project\n");
    repo.commitAll("base");
    repo.require("branch", "feature");
    git = Git.open(model, repo.environment());
  }

  void commitOn(String branch, UnaryOperator<ModelSnapshot> edit) throws Exception {
    repo.require("checkout", "-q", branch);
    save(edit);
    repo.commitAll(branch + " edit");
  }

  void save(UnaryOperator<ModelSnapshot> edit) throws Exception {
    try (var store = ModelStore.open(model)) {
      store.save(edit.apply(store.snapshot()));
    }
  }

  static UnaryOperator<ModelSnapshot> rename(UUID id, String name) {
    return m -> m.edit().put(ElementEdits.renamed(m.elements().get(id), name)).build();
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
    var invoice = Ids.of("class:Invoice");
    save(
        m ->
            m.edit()
                .put(
                    new UmlClass(
                        invoice, SALES, "Invoice", Visibility.PUBLIC, false, "", Extensions.NONE))
                .put(ElementEdits.renamed(m.elements().get(ORDER), "Bestellung"))
                .put(m.nodes().get(ORDER_NODE).movedTo(9, 9))
                .build());
    Files.writeString(repo.dir().resolve("README.md"), "Changed\n");
    var status = git.status();
    assertEquals("main", status.state().branch());
    assertEquals(Operation.NONE, status.state().operation());
    var records = status.modelFiles().stream().map(RepositoryStatus.FileStatus::record).toList();
    assertTrue(records.contains(RecordRef.element(invoice)));
    assertTrue(records.contains(RecordRef.element(ORDER)));
    assertTrue(records.contains(RecordRef.node(OVERVIEW, ORDER_NODE)));
    var added =
        status.modelFiles().stream()
            .filter(f -> RecordRef.element(invoice).equals(f.record()))
            .findFirst()
            .orElseThrow();
    assertEquals("untracked", added.description());
    assertEquals(List.of("README.md"), status.otherFiles().stream().map(f -> f.path()).toList());
    assertEquals("modified", status.otherFiles().getFirst().description());
  }

  @Test
  void commitsExactlyTheStagedModelFilesAndPreservesOtherChanges() throws Exception {
    save(rename(ORDER, "Bestellung"));
    Files.writeString(repo.dir().resolve("README.md"), "Unrelated work\n");
    var status = git.status();
    var modelPaths = status.unstagedModelFiles().stream().map(f -> f.path()).toList();
    assertEquals(List.of("model/" + ModelLayout.element(ORDER)), modelPaths);
    git.stage(modelPaths);
    var staged = git.status().stagedPaths();
    assertEquals(modelPaths, staged);
    var stale = assertThrows(GitException.class, () -> git.commit("Rename", List.of("README.md")));
    assertTrue(stale.getMessage().contains("staged files changed"), stale.getMessage());
    assertThrows(GitException.class, () -> git.commit("  ", staged));
    var commit = git.commit("Rename Order", staged);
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
  void readsTheModelOfAnyCommitWithoutTouchingTheWorkTree() throws Exception {
    commitOn("feature", rename(ORDER, "Theirs"));
    repo.require("checkout", "-q", "main");
    save(rename(ORDER, "Unsaved in Git"));
    var feature = git.load("feature");
    assertEquals(List.of(), feature.diagnostics());
    assertEquals("Theirs", feature.snapshot().elements().get(ORDER).label());
    assertTrue(SemanticDiff.between(SampleModels.orders(), git.load("main").snapshot()).isEmpty());
    assertEquals(
        "Unsaved in Git", ModelReader.load(model).snapshot().elements().get(ORDER).label());
    assertThrows(GitException.class, () -> git.load("no-such-branch"));
    var review =
        SemanticDiff.between(git.load("HEAD").snapshot(), ModelReader.load(model).snapshot());
    assertEquals(1, review.changes().size());
    assertTrue(review.changes().getFirst().renamed());
  }

  @Test
  void conflictingMergeIsResolvedSemanticallyFromTheThreeCommits() throws Exception {
    commitOn("main", rename(ORDER, "Ours"));
    commitOn(
        "feature",
        m ->
            m.edit()
                .put(ElementEdits.renamed(m.elements().get(ORDER), "Theirs"))
                .put(
                    new UmlClass(
                        LINE_ITEM,
                        ORDERING,
                        "LineItem",
                        Visibility.PACKAGE,
                        false,
                        "",
                        Extensions.NONE))
                .build());
    repo.require("checkout", "-q", "main");
    assertFalse(repo.run("merge", "--no-edit", "feature").ok());
    var state = git.state();
    assertEquals(Operation.MERGE, state.operation());
    var inputs = state.inputs();
    assertEquals(repo.require("rev-parse", "main").trim(), inputs.ours());
    assertEquals(repo.require("rev-parse", "feature").trim(), inputs.theirs());
    assertTrue(
        inputs.explanation().get(2).contains("your branch main"), inputs.explanation().toString());
    assertTrue(
        inputs.explanation().get(3).contains("branch feature"), inputs.explanation().toString());

    var session = ConflictSession.start(git);
    var conflicts = session.result().conflicts();
    assertEquals(1, conflicts.size(), conflicts.toString());
    assertEquals("name", conflicts.getFirst().field());
    var before = contents(model);

    // Cancelling, or an invalid attempt, changes nothing and keeps all inputs.
    session.saveDraft(Map.of(conflicts.getFirst().id(), Resolution.theirs()));
    assertThrows(MergeResult.ResolutionException.class, () -> session.apply(Map.of(), false));
    assertEquals(before, contents(model));
    assertEquals(Operation.MERGE, git.state().operation());
    assertEquals(List.of("model/" + ModelLayout.element(ORDER)), repo.unmergedPaths());

    var resumed = ConflictSession.start(git);
    var draft = resumed.loadDraft();
    assertEquals(Map.of(conflicts.getFirst().id(), Resolution.theirs()), draft);
    var applied = resumed.apply(draft, false);
    assertTrue(applied.resolved().valid());
    assertEquals(List.of(ModelLayout.element(ORDER)), applied.written());
    assertTrue(Files.isRegularFile(applied.backup().resolve(ModelLayout.element(ORDER))));
    assertTrue(
        new String(
                Files.readAllBytes(applied.backup().resolve(ModelLayout.element(ORDER))),
                StandardCharsets.UTF_8)
            .contains("<<<<<<<"),
        "the conflicted work tree file is backed up");
    assertEquals(Map.of(), resumed.loadDraft(), "the draft is discarded once applied");
    var load = ModelReader.load(model);
    assertEquals(List.of(), load.diagnostics());
    var order = (UmlClass) load.snapshot().elements().get(ORDER);
    assertEquals("Theirs", order.name());
    assertEquals(
        Visibility.PACKAGE,
        ((UmlClass) load.snapshot().elements().get(LINE_ITEM)).visibility(),
        "Git merged the other file already; the semantic result agrees");
    assertEquals(List.of(), repo.unmergedPaths());
    var status = git.status();
    git.commit("Merge feature", status.stagedPaths());
    assertEquals(Operation.NONE, git.state().operation());
    assertEquals(
        2, repo.require("rev-list", "--parents", "-n", "1", "HEAD").trim().split(" ").length - 1);
  }

  @Test
  void deleteEditConflictFromGitIsResolvedByKeepingTheEdit() throws Exception {
    commitOn(
        "main",
        m ->
            m.edit()
                .removeElement(CUSTOMER)
                .removeElement(Ids.of("dependency:Order->Customer"))
                .removeView(Ids.of("node:customer/Customer"))
                .removeView(Ids.of("edge:customer/dependency"))
                .build());
    commitOn("feature", rename(CUSTOMER, "Kunde"));
    repo.require("checkout", "-q", "main");
    assertFalse(repo.run("merge", "--no-edit", "feature").ok());
    var session = ConflictSession.start(git);
    var c = session.result().conflicts().getFirst();
    assertEquals(Conflict.Kind.DELETE_EDIT, c.kind());
    assertEquals("(deleted)", c.oursText());
    var applied = session.apply(Map.of(c.id(), Resolution.theirs()), false);
    assertEquals("Kunde", ModelReader.load(model).snapshot().elements().get(CUSTOMER).label());
    assertTrue(applied.staged().contains("model/" + ModelLayout.element(CUSTOMER)));
    assertEquals(List.of(), repo.unmergedPaths());
  }

  @Test
  void invalidResolutionsNeedExplicitConsentAndLocalChangesBlockApplying() throws Exception {
    commitOn(
        "main",
        m ->
            m.edit()
                .put(ElementEdits.moved(m.elements().get(SALES), PAYMENTS))
                .put(ElementEdits.renamed(m.elements().get(ORDER), "Ours"))
                .build());
    commitOn(
        "feature",
        m ->
            m.edit()
                .put(ElementEdits.moved(m.elements().get(PAYMENTS), ORDERING))
                .put(ElementEdits.renamed(m.elements().get(ORDER), "Theirs"))
                .build());
    repo.require("checkout", "-q", "main");
    assertFalse(repo.run("merge", "--no-edit", "feature").ok());
    var session = ConflictSession.start(git);
    var choice = Map.of(session.result().conflicts().getFirst().id(), Resolution.ours());
    var invalid =
        assertThrows(
            ConflictSession.InvalidResultException.class, () -> session.apply(choice, false));
    assertEquals(
        List.of("OWNERSHIP_CYCLE"),
        invalid.resolved().introduced().stream().map(Diagnostic::code).toList());
    var untracked = model.resolve(ModelLayout.element(Ids.of("class:Stray")));
    Files.createDirectories(untracked.getParent());
    Files.writeString(untracked, "{}\n");
    var blocked = assertThrows(GitException.class, () -> session.apply(choice, true));
    assertTrue(blocked.getMessage().contains("would be lost"), blocked.getMessage());
    Files.delete(untracked);
    session.apply(choice, true);
    assertEquals(
        List.of("OWNERSHIP_CYCLE"),
        dev.architect.validation.ModelValidator.validate(ModelReader.load(model).snapshot())
            .stream()
            .filter(Diagnostic::isError)
            .map(Diagnostic::code)
            .toList(),
        "the user chose to keep an invalid result and repairs it by editing");
  }

  @Test
  void rebaseConflictNamesTheReplayedCommitTheirsAndContinuesInGit() throws Exception {
    commitOn("main", rename(ORDER, "Upstream"));
    commitOn("feature", rename(ORDER, "Mine"));
    assertFalse(repo.run("rebase", "main").ok());
    var state = git.state();
    assertEquals(Operation.REBASE, state.operation());
    assertTrue(state.inputs().theirsLabel().contains("your commit being replayed from feature"));
    assertTrue(state.inputs().oursLabel().contains("branch main"), state.inputs().oursLabel());
    var session = ConflictSession.start(git);
    var c = session.result().conflicts().getFirst();
    assertEquals("\"Upstream\"", c.oursText());
    assertEquals("\"Mine\"", c.theirsText());
    session.apply(Map.of(c.id(), Resolution.theirs()), false);
    var refused =
        assertThrows(GitException.class, () -> git.commit("x", git.status().stagedPaths()));
    assertTrue(refused.getMessage().contains("rebase --continue"), refused.getMessage());
    assertTrue(repo.run("rebase", "--continue").ok());
    assertEquals(Operation.NONE, git.state().operation());
    assertEquals("Mine", ModelReader.load(model).snapshot().elements().get(ORDER).label());
    assertEquals(
        "Upstream", git.load("HEAD~1").snapshot().elements().get(ORDER).label(), "history kept");
  }

  @Test
  void noOperationMeansNothingToResolve() throws Exception {
    var error = assertThrows(GitException.class, () -> ConflictSession.start(git));
    assertTrue(error.getMessage().contains("No merge"), error.getMessage());
  }

  @Test
  void recordDriverMergesAdjacentFieldsThatGitCannot() throws Exception {
    var base = Files.readAllBytes(model.resolve(ModelLayout.element(LINE_ITEM)));
    commitOn("main", rename(LINE_ITEM, "Line"));
    var ours = Files.readAllBytes(model.resolve(ModelLayout.element(LINE_ITEM)));
    commitOn(
        "feature",
        m ->
            m.edit()
                .put(
                    ElementProperties.with(
                        m.elements().get(LINE_ITEM), "visibility", Visibility.PACKAGE))
                .build());
    var theirs = Files.readAllBytes(model.resolve(ModelLayout.element(LINE_ITEM)));
    var path = "model/" + ModelLayout.element(LINE_ITEM);
    var result = RecordMergeDriver.merge(path, base, ours, theirs, 7);
    assertTrue(result.clean(), result.conflicts().toString());
    var merged = (UmlClass) RecordCodec.decodeElement(StrictJson.parse(result.bytes()));
    assertEquals("Line", merged.name());
    assertEquals(Visibility.PACKAGE, merged.visibility());
    assertArrayEquals(StrictJson.write(RecordCodec.encode(merged)), result.bytes(), "canonical");

    var conflicting =
        RecordMergeDriver.merge(path, base, ours, ours.length > 0 ? rename(theirs) : theirs, 7);
    assertFalse(conflicting.clean());
    assertEquals(List.of("name"), conflicting.conflicts());
    assertTrue(
        new String(conflicting.bytes(), StandardCharsets.UTF_8).startsWith("<<<<<<< ours\n"));
    var broken = RecordMergeDriver.merge(path, base, ours, "{".getBytes(StandardCharsets.UTF_8), 7);
    assertFalse(broken.clean());
    assertFalse(RecordMergeDriver.merge("README.md", base, ours, theirs, 7).clean());
    assertEquals(
        RecordRef.node(OVERVIEW, ORDER_NODE),
        RecordMergeDriver.refOf("x/model/" + ModelLayout.node(OVERVIEW, ORDER_NODE)));
  }

  /** Model files as text by path, for equality checks. */
  static Map<String, String> contents(Path dir) throws Exception {
    var out = new TreeMap<String, String>();
    DirectoryContents.read(dir)
        .forEach((k, v) -> out.put(k, new String(v, StandardCharsets.UTF_8)));
    return out;
  }

  /** The record with another name, as bytes. */
  static byte[] rename(byte[] record) throws Exception {
    var e = RecordCodec.decodeElement(StrictJson.parse(record));
    return StrictJson.write(RecordCodec.encode(ElementEdits.renamed(e, "Other")));
  }
}
