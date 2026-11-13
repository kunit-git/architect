package dev.architect.desktop;

import static dev.architect.profile.uml.UmlSamples.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.generic.SetValue;
import dev.architect.git.Resolution.Side;
import dev.architect.model.generic.Value;
import dev.architect.profile.uml.UmlSamples;
import dev.architect.profiles.model.Snapshot;
import dev.architect.storage.GenericReader;
import dev.architect.storage.GenericStore;
import dev.architect.storage.ModelLayout;
import dev.architect.testkit.DirectoryContents;
import dev.architect.testkit.GitRepo;
import java.nio.file.*;
import java.util.*;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import javax.swing.JComponent;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 * The desktop's semantic review, repository status, explicit commits and conflict resolver against
 * a real Git repository, on a UML-profile model (P6-12 … P6-14).
 */
class GitWorkflowTest {
  @TempDir Path temp;
  GitRepo repo;
  Path model;
  ScriptedDialogs dialogs;
  ProfileModelPanel panel;

  @BeforeEach
  void setUp() throws Exception {
    repo = GitRepo.init(temp.resolve("repo"));
    model = UmlWindows.orders(repo.dir().resolve("model"));
    Files.writeString(repo.dir().resolve("README.md"), "Project\n");
    repo.commitAll("base");
    dialogs = new ScriptedDialogs();
    Edt.run(
        () -> {
          panel = UmlWindows.panel(dialogs);
          panel.gitActions().setEnvironment(repo.environment());
        });
  }

  @AfterEach
  void tearDown() throws Exception {
    Edt.run(() -> panel.workspace().close());
  }

  void open() throws Exception {
    Edt.run(() -> assertTrue(panel.open(model)));
  }

  void rename(UUID id, String name) throws Exception {
    Edt.run(
        () ->
            assertTrue(
                panel
                    .workspace()
                    .execute(SetValue.of(id, "name", new Value.Text(name)))
                    .changed()));
  }

  static void commitOn(GitRepo repo, Path model, String branch, UnaryOperator<Snapshot> edit)
      throws Exception {
    repo.require("checkout", "-q", branch);
    try (var store = GenericStore.open(model, UmlSamples.capabilities())) {
      store.save(edit.apply(store.snapshot()));
    }
    repo.commitAll(branch + " edit");
  }

  static UnaryOperator<Snapshot> renamed(UUID id, String name) {
    return m -> m.edit().put(m.item(id).orElseThrow().with("name", new Value.Text(name))).build();
  }

  static UnaryOperator<Snapshot> moved(UUID id, UUID owner) {
    return m -> m.edit().put(m.item(id).orElseThrow().withOwner(owner, null)).build();
  }

  Snapshot current() {
    return panel.workspace().state().snapshot();
  }

  @Test
  void reviewShowsUnsavedEditsAgainstHeadAndNavigates() throws Exception {
    open();
    rename(ORDER, "Bestellung");
    Edt.run(
        () -> {
          var review = panel.review();
          assertEquals(
              "Since HEAD: 0 added, 0 deleted, 1 modified (1 model, 0 presentation)",
              review.summary());
          assertEquals("Changed", review.table().getValueAt(0, 0));
          assertEquals("Sales::Ordering::Bestellung", review.table().getValueAt(0, 2));
          review.table().setRowSelectionInterval(0, 0);
          assertTrue(
              review.detailsText().contains("properties.name: \"Order\" → \"Bestellung\""),
              review.detailsText());
          panel.navigate(MODEL);
          review.openSelected();
          assertEquals(ORDER, UmlWindows.selected(panel));
          panel.workspace().undo();
          assertTrue(review.diff().isEmpty(), "the review follows every edit");
          review.revisionField().setText("no-such-revision");
          review.compare();
          assertTrue(review.summary().contains("Unknown revision"), review.summary());
        });
  }

  @Test
  void gitViewListsChangedItemsAndCommitsExactlyWhatWasShown() throws Exception {
    open();
    rename(ORDER, "Bestellung");
    Files.writeString(repo.dir().resolve("README.md"), "Unrelated\n");
    dialogs.then(1); // Unsaved edits: commit without them → nothing staged yet.
    Edt.run(
        () -> {
          assertFalse(panel.gitActions().commit());
          assertTrue(dialogs.last().startsWith("error: Nothing to commit"), dialogs.last());
          assertTrue(panel.save());
          var git = panel.git();
          git.refresh();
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
          assertEquals(ORDER, UmlWindows.selected(panel));
          assertFalse(git.commitButton().isEnabled());
          panel.action("stage").actionPerformed(null);
          git.refresh();
          assertTrue(git.commitButton().isEnabled());
          assertEquals("staged", git.table().getValueAt(0, 1));
          assertEquals("", git.table().getValueAt(1, 1), "other files are never staged");
        });
    dialogs.then(
        (Function<JComponent, Integer>)
            c -> {
              findTextArea(c).setText("Rename Order");
              return 0;
            });
    Edt.run(
        () -> {
          panel.action("commit").actionPerformed(null);
          var prompt = dialogs.asked.getLast();
          assertTrue(prompt.startsWith("panel: Commit"), prompt);
          assertEquals(
              List.of("model/" + ModelLayout.element(ORDER)),
              repo.lastCommitPaths(),
              "exactly the shown file");
          assertTrue(panel.status().startsWith("Committed 1 file(s)"), panel.status());
          panel.git().refresh();
          assertEquals(1, panel.git().table().getRowCount(), "README stays changed");
        });
    assertEquals("Unrelated\n", Files.readString(repo.dir().resolve("README.md")));
  }

  @Test
  void openingAConflictedModelOffersTheResolverAndOpensTheResult() throws Exception {
    repo.require("branch", "feature");
    commitOn(repo, model, "main", renamed(ORDER, "Ours"));
    commitOn(
        repo,
        model,
        "feature",
        m -> renamed(ORDER, "Theirs").apply(renamed(CUSTOMER, "Kunde").apply(m)));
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
              assertEquals("properties.name", resolver.table().getValueAt(0, 1));
              assertEquals("\"Ours\"", resolver.table().getValueAt(0, 4));
              assertEquals("\"Theirs\"", resolver.table().getValueAt(0, 5));
              assertTrue(
                  resolver.detailsText().startsWith("Class Sales::Ordering::Ours"),
                  resolver.detailsText());
              assertEquals("1 of 1 conflict(s) undecided", resolver.validationSummary());
              resolver.decide(Side.THEIRS);
              assertEquals("theirs", resolver.table().getValueAt(0, 6));
              assertTrue(
                  resolver.validationSummary().startsWith("The merged model can be applied"),
                  resolver.validationSummary());
              return 1; // Save draft.
            });
    Edt.run(() -> assertFalse(panel.open(model)));
    assertTrue(dialogs.asked.get(0).startsWith("choose: Unresolved Git conflicts"));
    assertEquals(before, DirectoryContents.read(model).keySet());
    assertFalse(GenericReader.load(model, UmlSamples.capabilities()).writable());
    assertFalse(panel.workspace().isOpen());

    // Second attempt: the draft is restored and applied.
    dialogs.then(
        0,
        (Function<JComponent, Integer>)
            c -> {
              var resolver = (ConflictPanel) c;
              assertEquals("theirs", resolver.table().getValueAt(0, 6), "draft restored");
              return 0;
            });
    Edt.run(() -> assertTrue(panel.open(model)));
    assertTrue(panel.workspace().isOpen());
    assertEquals("Theirs", UmlWindows.name(current(), ORDER));
    assertEquals("Kunde", UmlWindows.name(current(), CUSTOMER));
    assertEquals(List.of(), repo.unmergedPaths());
    Edt.run(
        () -> {
          assertTrue(panel.status().contains("Commit to finish the merge"), panel.status());
          assertTrue(panel.git().operationText().startsWith("Merge in progress."));
          assertFalse(panel.git().resolveButton().isEnabled(), "no conflicts remain");
        });
    dialogs.then(
        (Function<JComponent, Integer>)
            c -> {
              var editor = findTextArea(c);
              editor.setText("Merge feature\n\nDetailed description");
              return 0;
            });
    Edt.run(() -> assertTrue(panel.gitActions().commit()));
    assertEquals(
        "Merge feature\n\nDetailed description", repo.require("log", "-1", "--format=%B").trim());
    assertTrue(repo.require("rev-parse", "-q", "--verify", "HEAD^2").length() > 0);
  }

  @Test
  void openingAConflictedManifestOffersResolutionAndReopensTheModel() throws Exception {
    repo.require("branch", "feature");
    // Both revisions are readable, but competing formatting edits conflict textually.
    var manifest = model.resolve(ModelLayout.MANIFEST);
    var content = Files.readString(manifest);
    Files.writeString(manifest, content.replace("\"formatVersion\": 2", "\"formatVersion\":  2"));
    repo.commitAll("main manifest formatting");
    repo.require("checkout", "-q", "feature");
    Files.writeString(manifest, content.replace("\"formatVersion\": 2", "\"formatVersion\":   2"));
    repo.commitAll("feature manifest formatting");
    repo.require("checkout", "-q", "main");
    assertFalse(repo.run("merge", "--no-edit", "feature").ok());
    assertEquals(List.of("model/" + ModelLayout.MANIFEST), repo.unmergedPaths());
    assertTrue(GenericReader.formatVersion(model).isEmpty());
    dialogs.then(
        0, // Resolve conflicts.
        (Function<JComponent, Integer>)
            c -> {
              var resolver = (ConflictPanel) c;
              resolver.decideRemaining(Side.OURS);
              assertTrue(resolver.preview().orElseThrow().valid());
              return 0;
            });
    Edt.run(() -> assertTrue(panel.open(model)));
    assertTrue(dialogs.asked.getFirst().startsWith("choose: Unresolved Git conflicts"));
    assertTrue(dialogs.errors.isEmpty(), dialogs.errors.toString());
    assertEquals(List.of(), repo.unmergedPaths());
    assertTrue(GenericReader.load(model, UmlSamples.capabilities()).writable());
    assertEquals(content, Files.readString(manifest));
  }

  @Test
  void cancellingOrUndecidedResolutionChangesNothingAndInvalidResultsNeedConsent()
      throws Exception {
    repo.require("branch", "feature");
    commitOn(
        repo, model, "main", m -> moved(SALES, PAYMENTS).apply(renamed(ORDER, "Ours").apply(m)));
    commitOn(
        repo,
        model,
        "feature",
        m -> moved(PAYMENTS, ORDERING).apply(renamed(ORDER, "Theirs").apply(m)));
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
                      .anyMatch(f -> f.startsWith("[merge]") && f.contains("OWNERSHIP_CYCLE")),
                  resolver.findings().toString());
              return 0;
            },
        false, // Do not apply an invalid model.
        2); // Cancel.
    Edt.run(() -> assertNull(panel.gitActions().resolve(model)));
    assertTrue(
        dialogs.asked.stream()
            .anyMatch(a -> a.startsWith("error: Resolve Git conflicts: 1 conflict(s) still need")),
        dialogs.asked.toString());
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
    commitOn(repo, model, "feature", renamed(ORDER, "Theirs"));
    repo.require("checkout", "-q", "main");
    commitOn(repo, model, "main", renamed(ORDER, "Ours"));
    open();
    rename(CUSTOMER, "Unsaved");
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
    assertEquals(
        "Unsaved",
        UmlWindows.name(GenericReader.load(copy, UmlSamples.capabilities()).snapshot(), CUSTOMER));
    assertTrue(panel.workspace().isOpen());
    assertEquals("Ours", UmlWindows.name(current(), ORDER));
    assertNotEquals("Unsaved", UmlWindows.name(current(), CUSTOMER));
  }

  private static javax.swing.JTextArea findTextArea(java.awt.Container container) {
    for (var component : container.getComponents()) {
      if (component instanceof javax.swing.JTextArea area) return area;
      if (component instanceof java.awt.Container child) {
        var found = findTextArea(child);
        if (found != null) return found;
      }
    }
    return null;
  }
}
