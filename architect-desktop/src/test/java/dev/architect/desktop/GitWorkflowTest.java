package dev.architect.desktop;

import static dev.architect.testkit.SampleModels.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.*;
import dev.architect.git.Resolution.Side;
import dev.architect.model.*;
import dev.architect.storage.*;
import dev.architect.testkit.*;
import java.nio.file.*;
import java.util.*;
import java.util.function.*;
import javax.swing.JComponent;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 * The desktop's semantic review, repository status, explicit commits and conflict resolver against
 * a real Git repository (P6-12 … P6-14).
 */
class GitWorkflowTest {
  @TempDir Path temp;
  GitRepo repo;
  Path model;
  Workspace workspace;
  ScriptedDialogs dialogs;
  ArchitectPanel panel;

  @BeforeEach
  void setUp() throws Exception {
    repo = GitRepo.init(temp.resolve("repo"));
    model = Fixtures.orders(repo.dir().resolve("model"));
    Files.writeString(repo.dir().resolve("README.md"), "Project\n");
    repo.commitAll("base");
    workspace = new Workspace(-1);
    dialogs = new ScriptedDialogs();
    Edt.run(
        () -> {
          panel = new ArchitectPanel(workspace, UserSettings.load(temp.resolve("config")), dialogs);
          panel.gitActions().setEnvironment(repo.environment());
        });
  }

  @AfterEach
  void tearDown() throws Exception {
    Edt.run(workspace::close);
  }

  void open() throws Exception {
    Edt.run(() -> assertTrue(panel.actions().openPath(model)));
  }

  void edit(Command command) throws Exception {
    Edt.run(() -> assertTrue(workspace.execute(command).changed()));
  }

  static void commitOn(GitRepo repo, Path model, String branch, UnaryOperator<ModelSnapshot> edit)
      throws Exception {
    repo.require("checkout", "-q", branch);
    try (var store = ModelStore.open(model)) {
      store.save(edit.apply(store.snapshot()));
    }
    repo.commitAll(branch + " edit");
  }

  static UnaryOperator<ModelSnapshot> rename(UUID id, String name) {
    return m -> m.edit().put(ElementEdits.renamed(m.elements().get(id), name)).build();
  }

  @Test
  void reviewShowsUnsavedEditsAgainstHeadAndNavigates() throws Exception {
    open();
    edit(new Rename(ORDER, "Bestellung"));
    Edt.run(
        () -> {
          var review = panel.review();
          assertEquals(
              "Since HEAD: 0 added, 0 deleted, 1 modified (1 model, 0 presentation)",
              review.summary());
          assertEquals("Changed", review.table().getValueAt(0, 0));
          assertEquals("Sales::Ordering::Bestellung", review.table().getValueAt(0, 2));
          review.table().setRowSelectionInterval(0, 0);
          assertTrue(review.detailsText().contains("name: \"Order\" → \"Bestellung\""));
          panel.navigate(MODEL);
          review.openSelected();
          assertEquals(List.of(TreeRef.element(ORDER)), panel.treePanel().selection());
          workspace.undo();
          assertTrue(review.diff().isEmpty(), "the review follows every edit");
          review.revisionField().setText("no-such-revision");
          review.compare();
          assertTrue(review.summary().contains("Unknown revision"), review.summary());
        });
  }

  @Test
  void gitViewListsChangedElementsAndCommitsExactlyWhatWasShown() throws Exception {
    open();
    edit(new Rename(ORDER, "Bestellung"));
    Files.writeString(repo.dir().resolve("README.md"), "Unrelated\n");
    dialogs.then(1); // Unsaved edits: commit without them → nothing staged yet.
    Edt.run(
        () -> {
          assertFalse(panel.gitActions().commit());
          assertTrue(dialogs.last().startsWith("error: Nothing to commit"), dialogs.last());
          assertTrue(panel.actions().save());
          var git = panel.git();
          assertTrue(git.branchText().startsWith("Branch main ("), git.branchText());
          assertEquals(2, git.table().getRowCount());
          assertEquals("modified", git.table().getValueAt(0, 0));
          assertTrue(
              git.table().getValueAt(0, 2).toString().contains("Bestellung"),
              git.table().getValueAt(0, 2).toString());
          assertEquals("(outside the model)", git.table().getValueAt(1, 2));
          git.table().setRowSelectionInterval(0, 0);
          panel.navigate(MODEL);
          git.openSelected();
          assertEquals(List.of(TreeRef.element(ORDER)), panel.treePanel().selection());
          assertFalse(git.commitButton().isEnabled());
          panel.action("Stage model changes").actionPerformed(null);
          assertTrue(git.commitButton().isEnabled());
          assertEquals("staged", git.table().getValueAt(0, 1));
          assertEquals("", git.table().getValueAt(1, 1), "other files are never staged");
        });
    dialogs.then("Rename Order");
    Edt.run(
        () -> {
          panel.action("Commit…").actionPerformed(null);
          var prompt = dialogs.asked.getLast();
          assertTrue(prompt.startsWith("text: Commit"), prompt);
          assertEquals(
              List.of("model/" + ModelLayout.element(ORDER)),
              repo.lastCommitPaths(),
              "exactly the shown file");
          assertTrue(panel.status().startsWith("Committed 1 file(s)"), panel.status());
          assertEquals(1, panel.git().table().getRowCount(), "README stays changed");
        });
    assertEquals("Unrelated\n", Files.readString(repo.dir().resolve("README.md")));
  }

  @Test
  void openingAConflictedModelOffersTheResolverAndOpensTheResult() throws Exception {
    repo.require("branch", "feature");
    commitOn(repo, model, "main", rename(ORDER, "Ours"));
    commitOn(
        repo,
        model,
        "feature",
        m -> rename(ORDER, "Theirs").apply(rename(CUSTOMER, "Kunde").apply(m)));
    repo.require("checkout", "-q", "main");
    assertFalse(repo.run("merge", "--no-edit", "feature").ok());

    // First attempt: decide, save a draft, close. Nothing changes on disk or in Git.
    var before = DirectoryContents.read(model).keySet();
    dialogs.then(
        0,
        (Function<JComponent, Integer>)
            c -> {
              var resolver = (ConflictPanel) c;
              assertEquals(1, resolver.table().getRowCount());
              assertEquals("name", resolver.table().getValueAt(0, 1));
              assertEquals("\"Ours\"", resolver.table().getValueAt(0, 4));
              assertEquals("\"Theirs\"", resolver.table().getValueAt(0, 5));
              assertTrue(resolver.detailsText().contains("Affected: Class Sales::Ordering::Ours"));
              assertEquals("1 of 1 conflict(s) undecided", resolver.validationSummary());
              resolver.decide(Side.THEIRS);
              assertEquals("theirs", resolver.table().getValueAt(0, 6));
              assertTrue(resolver.validationSummary().startsWith("The merged model is valid"));
              return 1; // Save draft.
            });
    Edt.run(() -> assertFalse(panel.actions().openPath(model)));
    assertTrue(dialogs.asked.get(0).startsWith("choose: Unresolved Git conflicts"));
    assertEquals(before, DirectoryContents.read(model).keySet());
    assertFalse(ModelReader.load(model).writable());
    assertFalse(workspace.isOpen());

    // Second attempt: the draft is restored; a new value is entered and applied.
    dialogs.then(
        0,
        (Function<JComponent, Integer>)
            c -> {
              var resolver = (ConflictPanel) c;
              assertEquals("theirs", resolver.table().getValueAt(0, 6), "draft restored");
              return 0;
            });
    Edt.run(() -> assertTrue(panel.actions().openPath(model)));
    assertTrue(workspace.isOpen());
    assertEquals("Theirs", workspace.state().snapshot().elements().get(ORDER).label());
    assertEquals("Kunde", workspace.state().snapshot().elements().get(CUSTOMER).label());
    assertEquals(List.of(), repo.unmergedPaths());
    Edt.run(
        () -> {
          assertTrue(panel.status().contains("Commit to finish the merge"), panel.status());
          assertTrue(panel.git().operationText().startsWith("Merge in progress."));
          assertFalse(panel.git().resolveButton().isEnabled(), "no conflicts remain");
        });
    dialogs.then("Merge feature");
    Edt.run(() -> assertTrue(panel.gitActions().commit()));
    assertEquals("Merge feature", repo.require("log", "-1", "--format=%s").trim());
    assertTrue(repo.require("rev-parse", "-q", "--verify", "HEAD^2").length() > 0);
  }

  @Test
  void cancellingOrUndecidedResolutionChangesNothingAndInvalidResultsNeedConsent()
      throws Exception {
    repo.require("branch", "feature");
    commitOn(
        repo,
        model,
        "main",
        m ->
            m.edit()
                .put(ElementEdits.moved(m.elements().get(SALES), PAYMENTS))
                .put(ElementEdits.renamed(m.elements().get(ORDER), "Ours"))
                .build());
    commitOn(
        repo,
        model,
        "feature",
        m ->
            m.edit()
                .put(ElementEdits.moved(m.elements().get(PAYMENTS), ORDERING))
                .put(ElementEdits.renamed(m.elements().get(ORDER), "Theirs"))
                .build());
    repo.require("checkout", "-q", "main");
    assertFalse(repo.run("merge", "--no-edit", "feature").ok());
    var before = DirectoryContents.read(model);

    dialogs.then(2); // Cancel.
    Edt.run(() -> assertNull(panel.gitActions().resolve(model)));
    assertTrue(panel.status().contains("cancelled"), panel.status());

    dialogs.then(
        0, // Apply with nothing decided → error, dialog again.
        (Function<JComponent, Integer>)
            c -> {
              var resolver = (ConflictPanel) c;
              resolver.decideRemaining(Side.OURS);
              assertTrue(
                  resolver.findings().stream()
                      .anyMatch(f -> f.startsWith("[merge] error OWNERSHIP_CYCLE")),
                  resolver.findings().toString());
              return 0;
            },
        false, // Do not apply an invalid model.
        2); // Cancel.
    Edt.run(() -> assertNull(panel.gitActions().resolve(model)));
    assertTrue(
        dialogs.asked.stream()
            .anyMatch(a -> a.startsWith("error: Resolve Git conflicts: 1 conflict(s) still need")));
    assertTrue(
        dialogs.asked.stream().anyMatch(a -> a.startsWith("confirm: Merged model has errors")));
    var after = DirectoryContents.read(model);
    assertEquals(before.keySet(), after.keySet());
    for (var path : before.keySet())
      assertArrayEquals(before.get(path), after.get(path), path + " must be unchanged");
    assertEquals(List.of("model/" + ModelLayout.element(ORDER)), repo.unmergedPaths());
  }

  @Test
  void conflictsArrivingWhileTheModelIsOpenAreResolvedAfterKeepingUnsavedEdits() throws Exception {
    repo.require("branch", "feature");
    commitOn(repo, model, "feature", rename(ORDER, "Theirs"));
    repo.require("checkout", "-q", "main");
    commitOn(repo, model, "main", rename(ORDER, "Ours"));
    open();
    edit(new Rename(CUSTOMER, "Unsaved"));
    assertFalse(repo.run("merge", "--no-edit", "feature").ok());
    var copy = temp.resolve("copy");
    dialogs.then(
        0, // Save a copy, then resolve.
        copy,
        (Function<JComponent, Integer>)
            c -> {
              ((ConflictPanel) c).decide(Side.OURS);
              return 0;
            });
    Edt.run(() -> assertTrue(panel.gitActions().resolveOpenModel()));
    assertEquals("Unsaved", ModelReader.load(copy).snapshot().elements().get(CUSTOMER).label());
    assertTrue(workspace.isOpen());
    assertEquals("Ours", workspace.state().snapshot().elements().get(ORDER).label());
    assertNotEquals("Unsaved", workspace.state().snapshot().elements().get(CUSTOMER).label());
  }
}
