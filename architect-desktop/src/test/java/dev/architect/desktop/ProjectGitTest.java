package dev.architect.desktop;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.profile.uml.UmlSamples;
import dev.architect.project.Project;
import dev.architect.project.ProjectManifest;
import dev.architect.storage.GenericStore;
import dev.architect.storage.ModelLayout;
import dev.architect.testkit.GitRepo;
import java.nio.file.*;
import java.util.*;
import java.util.function.Function;
import javax.swing.JComponent;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 * The Git view and actions of a project window: one repository for all the project's models, its
 * project file and library, whichever model is active or open; a conflicted project file merged by
 * model; a project folder without a repository; a model folder with a repository of its own.
 */
class ProjectGitTest {
  @TempDir Path temp;
  GitRepo repo;
  Path root;
  Project project;
  ScriptedDialogs dialogs;
  ProfileModelPanel panel;

  /** A project in {@code repo/design} with the models Shop and Orders, committed. */
  void project(boolean git) throws Exception {
    repo = GitRepo.init(temp.resolve("repo"));
    root = repo.dir().resolve("design");
    if (!git) {
      root = temp.resolve("plain");
    }
    project = Project.create(root, "Design");
    project =
        project
            .importModel(UmlWindows.shop(temp.resolve("src/shop")), UmlSamples.capabilities())
            .project();
    project = project.createModel("Orders", UmlSamples.environment()).project();
    for (var e : project.models()) entries.put(project.name(e, UmlSamples.capabilities()), e);
    if (git) {
      Files.writeString(repo.dir().resolve("README.md"), "Repository\n");
      repo.commitAll("base");
    }
    dialogs = new ScriptedDialogs();
    Edt.run(
        () -> {
          panel = UmlWindows.panel(dialogs);
          panel.projectsOnly = true;
          panel.gitActions().setEnvironment(repo.environment());
          assertTrue(panel.openProject(root), dialogs.asked.toString());
        });
  }

  @AfterEach
  void tearDown() throws Exception {
    if (panel != null) Edt.run(() -> panel.workspace().close());
  }

  /** The project's models by their name at creation. */
  final Map<String, ProjectManifest.ModelEntry> entries = new HashMap<>();

  ProjectManifest.ModelEntry entry(String name) {
    return Objects.requireNonNull(entries.get(name), name);
  }

  Path folder(String name) {
    return project.folder(entry(name));
  }

  /** Renames the model's root item on disk; its ID. */
  static UUID renameModel(Path model, String name) throws Exception {
    try (var store = GenericStore.open(model, UmlSamples.capabilities())) {
      var id = store.snapshot().modelId();
      store.save(GitWorkflowTest.renamed(id, name).apply(store.snapshot()));
      return id;
    }
  }

  List<List<Object>> rows() {
    var table = panel.git().table();
    var out = new ArrayList<List<Object>>();
    for (int r = 0; r < table.getRowCount(); r++) {
      var row = new ArrayList<>();
      for (int c = 0; c < table.getColumnCount(); c++) row.add(table.getValueAt(r, c));
      out.add(row);
    }
    return out;
  }

  @Test
  void oneRepositoryForAllModelsWhicheverIsActive() throws Exception {
    project(true);
    var shopId = renameModel(folder("Shop"), "Webshop");
    var ordersId = renameModel(folder("Orders"), "Ordering");
    Files.writeString(repo.dir().resolve("README.md"), "Changed\n");
    Edt.run(() -> assertTrue(panel.open(folder("Orders"))));
    var ordersElement = "design/" + entry("Orders").path() + "/" + ModelLayout.element(ordersId);
    var shopElement = "design/" + entry("Shop").path() + "/" + ModelLayout.element(shopId);
    Edt.run(
        () -> {
          var git = panel.git();
          git.refresh();
          assertTrue(
              git.branchText().contains("2 model file(s) in 2 model(s), 0 project file(s) and 1"),
              git.branchText());
          var rows = rows();
          assertEquals(3, rows.size(), rows.toString());
          var byPath = new HashMap<Object, List<Object>>();
          for (var r : rows) byPath.put(r.get(4), r);
          assertEquals(
              "Model Ordering", byPath.get(ordersElement).get(3), "an open model names items");
          assertEquals("element", byPath.get(shopElement).get(3), "a closed model's file");
          assertEquals("Outside the project", byPath.get("README.md").get(2));

          // Another active model does not change what the view is about.
          assertTrue(panel.open(folder("Shop")));
          assertEquals(2, panel.workspace().models().size());
          assertEquals(3, panel.git().table().getRowCount());

          assertEquals("Stage all", git.stageButton().getText());
          git.stageButton().doClick();
          assertEquals(
              List.of(ordersElement, shopElement), git.projectStatus().stagedPaths(), "not README");
        });
    dialogs.then(
        (Function<JComponent, Integer>)
            c -> {
              var commit = (CommitPanel) c;
              findTextArea(commit).setText("Rename both models");
              return 0;
            });
    Edt.run(() -> assertTrue(panel.gitActions().commit(), dialogs.asked.toString()));
    assertEquals(List.of(ordersElement, shopElement), repo.lastCommitPaths());
    Edt.run(
        () -> {
          panel.git().refresh();
          assertEquals(1, panel.git().table().getRowCount(), "README stays changed");
        });
  }

  @Test
  void selectedRowsAreStagedAndUnsavedEditsOfEveryModelAreOffered() throws Exception {
    project(true);
    renameModel(folder("Shop"), "Webshop");
    var ordersId = renameModel(folder("Orders"), "Ordering");
    Edt.run(
        () -> {
          assertTrue(panel.open(folder("Orders")));
          assertTrue(panel.open(folder("Shop")));
          panel
              .workspace()
              .model(entry("Orders").id())
              .orElseThrow()
              .execute(
                  dev.architect.commands.generic.SetValue.of(
                      ordersId, "name", new dev.architect.model.generic.Value.Text("Unsaved")));
          var git = panel.git();
          git.refresh();
          git.table().setRowSelectionInterval(0, 0);
          assertEquals("Stage selected", git.stageButton().getText());
          git.stage();
          assertEquals(1, git.projectStatus().stagedPaths().size());
        });
    dialogs.then(2); // Unsaved edits: cancel.
    Edt.run(() -> assertFalse(panel.gitActions().commit()));
    assertTrue(
        dialogs.asked.getLast().contains("1 open model(s) have unsaved edits"),
        dialogs.asked.getLast());
  }

  @Test
  void aConflictedProjectFileIsMergedByModelWhenTheProjectIsOpened() throws Exception {
    project(true);
    repo.require("branch", "feature");
    Project.open(root).createModel("Alpha", UmlSamples.environment());
    repo.commitAll("alpha");
    repo.require("checkout", "-q", "feature");
    Project.open(root).createModel("Beta", UmlSamples.environment());
    repo.commitAll("beta");
    repo.require("checkout", "-q", "main");
    assertFalse(repo.run("merge", "--no-edit", "feature").ok());
    assertEquals(List.of("design/" + ProjectManifest.FILE), repo.unmergedPaths());

    dialogs.then(0); // Merge the project file.
    Edt.run(() -> assertTrue(panel.openProject(root), dialogs.asked.toString()));
    assertTrue(dialogs.asked.getFirst().startsWith("choose: Unresolved Git conflicts"));
    assertEquals(List.of(), repo.unmergedPaths());
    assertEquals(4, panel.project().models().size());
    Edt.run(
        () -> {
          var git = panel.git();
          git.refresh();
          assertTrue(git.operationText().startsWith("Merge in progress."), git.operationText());
          assertFalse(git.resolveButton().isEnabled());
          assertTrue(git.commitButton().isEnabled());
        });
  }

  @Test
  void aProjectWithoutARepositoryCanBeInitialized() throws Exception {
    project(false);
    Edt.run(
        () -> {
          var git = panel.git();
          git.refresh();
          assertTrue(git.branchText().startsWith("The project folder is not in a Git repository"));
          assertTrue(git.initializeButton().isVisible());
          git.initializeButton().doClick();
          assertTrue(Files.isDirectory(root.resolve(".git")));
          assertTrue(git.branchText().startsWith("Branch "), git.branchText());
          assertFalse(git.initializeButton().isVisible());
          assertTrue(git.stageButton().isEnabled(), "the new repository has everything untracked");
        });
  }

  @Test
  void aModelFolderWithItsOwnRepositoryIsListedButNotStaged() throws Exception {
    project(true);
    var own = GitRepo.init(folder("Shop"));
    own.commitAll("own");
    renameModel(folder("Shop"), "Webshop");
    Edt.run(
        () -> {
          var git = panel.git();
          git.refresh();
          assertTrue(
              git.operationText()
                  .contains(entry("Shop").path() + " has a Git repository of its own"),
              git.operationText());
          var rows = rows();
          assertTrue(
              rows.stream().anyMatch(r -> r.get(2).toString().endsWith("(own repository)")),
              rows.toString());
          git.stageButton().doClick();
          assertTrue(
              git.projectStatus().stagedPaths().stream()
                  .noneMatch(p -> p.contains(entry("Shop").path())),
              git.projectStatus().stagedPaths().toString());
        });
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
