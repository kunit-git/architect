package dev.architect.desktop;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.generic.SetValue;
import dev.architect.model.generic.Value;
import dev.architect.storage.Trace;
import java.nio.file.Path;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 * How many full model loads ({@code GenericReader.load}) each project action causes, by reason
 * (PERFORMANCE_PLAN.md phase 0). Counts, unlike timings, are deterministic, so they belong in the
 * standard suite: a change that reads more models from disk fails here.
 *
 * <p>The expected counts pin <b>today's</b> behaviour, and the comment on each states the plan's
 * target. Each improvement lowers the expected count in the same change.
 *
 * <p>The project has three models, A1 (the hub), A2 and A3; A2 and A3 reference and show classes of
 * A1, and A3 references A2. All three are open in the window.
 */
class ProjectLoadCountTest {
  static final int[] SIZES = {150, 150, 150};
  @TempDir Path temp;
  ProjectFixture fixture;
  ScriptedDialogs dialogs;
  ProfileModelPanel panel;

  @BeforeEach
  void setUp() throws Exception {
    fixture = ProjectFixture.create(temp, SIZES, 20261122L, 6, 2, true);
    dialogs = new ScriptedDialogs();
    Edt.run(
        () -> {
          panel = UmlWindows.panel(dialogs);
          panel.projectsOnly = true;
          panel.gitActions().setEnvironment(fixture.repo().environment());
        });
  }

  @AfterEach
  void tearDown() throws Exception {
    if (panel != null) Edt.run(() -> panel.workspace().close());
  }

  /** Runs {@code action} on the EDT and waits for the validation it starts; the loads it caused. */
  SortedMap<String, Long> loads(Edt.Task action) throws Exception {
    var mark = Trace.Loads.mark();
    Edt.run(action);
    settle();
    return mark.since();
  }

  void settle() throws Exception {
    Edt.run(() -> panel.problemsPanel().awaitFindings());
    ProblemsPanel.awaitBackground();
    Edt.run(() -> {});
  }

  void openAll() throws Exception {
    Edt.run(() -> assertTrue(panel.openProject(fixture.root()), dialogs.asked.toString()));
    for (int i = 0; i < SIZES.length; i++) {
      int index = i;
      Edt.run(() -> assertTrue(panel.open(fixture.folder(index)), dialogs.asked.toString()));
    }
    settle();
  }

  static SortedMap<String, Long> counts(Object... reasonsAndCounts) {
    var out = new TreeMap<String, Long>();
    for (int i = 0; i < reasonsAndCounts.length; i += 2)
      out.put((String) reasonsAndCounts[i], ((Number) reasonsAndCounts[i + 1]).longValue());
    return out;
  }

  @Test
  void findUsagesReadsTheOtherModelsFromDisk() throws Exception {
    openAll();
    var hub = fixture.hubClass();
    Edt.run(() -> panel.navigate(hub));
    settle();
    var loads = loads(() -> panel.showUsages(hub));
    // One pass reads both other models for references and diagrams (phase 1.2); labelling the
    // results resolves A1's foreign items, which reads them again. Target (phase 2): nothing,
    // every model is open.
    assertEquals(counts("ProjectModels.index", 2, "ProjectReferences.usages", 2), loads, "loads");
    Edt.run(
        () -> {
          var shown = panel.usages().usageList().getModel();
          var labels = new ArrayList<String>();
          for (int i = 0; i < shown.getSize(); i++) labels.add(shown.getElementAt(i).label());
          assertTrue(labels.stream().anyMatch(l -> l.startsWith("A2 › ")), labels.toString());
          assertTrue(labels.stream().anyMatch(l -> l.startsWith("A3 › ")), labels.toString());
        });
  }

  @Test
  void theGitViewLoadsNoModel() throws Exception {
    openAll();
    long processes = dev.architect.git.Git.processes();
    var loads = loads(() -> panel.git().refresh());
    // Names come from the sessions or GenericReader.summary (phase 1.1).
    assertEquals(counts(), loads, "loads");
    // git version and rev-parse to open the repository, one status for branch and files (1.4).
    assertEquals(3, dev.architect.git.Git.processes() - processes, "git processes");
    // An open model is named by its session: no summary read either.
    Edt.run(
        () ->
            assertEquals(
                List.of("A1", "A2", "A3"),
                panel.gitActions().folders(panel.project()).stream().map(m -> m.name()).toList()));
  }

  @Test
  void savingOneModelMakesTheOthersReloadTheirNeighbours() throws Exception {
    openAll();
    var loads = saveTheHubThenEditA3();
    // A2 and A3 get a fresh, empty view of the other models; their open diagrams show A1's
    // classes, so the canvas refresh reads both of their neighbours again, on the event dispatch
    // thread. Target (phase 2): nothing; only A1's entry changes, from memory.
    assertEquals(counts("ProjectModels.index", 4), loads.get(0), "save");
    // Already read by the canvas refresh during the save.
    assertEquals(counts(), loads.get(1), "activate and edit after another save");
  }

  @Test
  void withoutForeignViewsTheReloadMovesToTheFirstEditAfterAnotherModelsSave() throws Exception {
    fixture = ProjectFixture.create(temp.resolve("no-views"), SIZES, 20261122L, 6, 0, true);
    openAll();
    var loads = saveTheHubThenEditA3();
    // No canvas shows another model's element, so the save itself reads nothing.
    assertEquals(counts(), loads.get(0), "save");
    // A3's first edit (and its validation) after A1's save reads both of A3's neighbours again,
    // although only A1 changed. Target (phase 2): nothing.
    assertEquals(
        counts("ProjectModels.index", 2), loads.get(1), "activate and edit after another save");
  }

  /**
   * Renames the hub class in A1 and saves; then, in A3, sets an attribute's type to the hub. The
   * loads of the save and of the edit (with the activation of A3).
   */
  List<SortedMap<String, Long>> saveTheHubThenEditA3() throws Exception {
    var hub = fixture.hubClass();
    Edt.run(() -> panel.navigate(hub));
    settle();
    var save =
        loads(
            () -> {
              assertEquals(
                  Optional.empty(),
                  panel.tryExecute(
                      "Rename", List.of(SetValue.of(hub, "name", new Value.Text("Hub")))));
              assertTrue(panel.save());
            });
    var a3 = Edt.call(() -> panel.workspace().models().get(2));
    var attribute =
        a3.state().snapshot().items().stream()
            .filter(i -> i.stereotype().name().equals("Property"))
            .map(i -> i.id())
            .sorted()
            .toList()
            .getLast();
    var edit =
        loads(
            () -> {
              panel.navigate(attribute);
              assertEquals(
                  Optional.empty(),
                  panel.tryExecute(
                      "Type", List.of(SetValue.of(attribute, "type", new Value.Ref(hub)))));
            });
    return List.of(save, edit);
  }

  /** The workspace events {@code action} sends: "workspace" and "model" per event, in order. */
  List<String> events(Edt.Task action) throws Exception {
    var out = new ArrayList<String>();
    var listener =
        new ProfileModelWorkspace.Listener() {
          @Override
          public void modelChanged(dev.architect.commands.generic.Event event) {
            out.add("model");
          }

          @Override
          public void workspaceChanged() {
            out.add("workspace");
          }
        };
    Edt.run(() -> panel.workspace().addListener(listener));
    try {
      Edt.run(action);
    } finally {
      Edt.run(() -> panel.workspace().removeListener(listener));
    }
    return out;
  }

  @Test
  void aSaveRefreshesTheWindowOnce() throws Exception {
    openAll();
    var hub = fixture.hubClass();
    Edt.run(() -> panel.navigate(hub));
    Edt.run(
        () ->
            assertEquals(
                Optional.empty(),
                panel.tryExecute(
                    "Rename", List.of(SetValue.of(hub, "name", new Value.Text("Hub"))))));
    // The save's own event and each other model's renewed view arrive as one (phase 1.3).
    assertEquals(List.of("workspace"), events(() -> assertTrue(panel.save())));
  }

  @Test
  void saveAllRefreshesOnceAndKeepsTheActiveModel() throws Exception {
    openAll();
    var models = Edt.call(() -> panel.workspace().models());
    for (var model : models) {
      var root = Edt.call(() -> model.state().snapshot().modelId());
      Edt.run(
          () -> {
            panel.workspace().activate(root);
            assertEquals(
                Optional.empty(),
                panel.tryExecute(
                    "Rename",
                    List.of(SetValue.of(root, "name", new Value.Text(model.name() + "x")))));
          });
    }
    var active = Edt.call(() -> panel.workspace().active());
    assertEquals(models.getLast(), active);
    Edt.run(() -> panel.workspace().activate(models.getFirst().modelId()));
    assertEquals(List.of("workspace"), events(() -> assertTrue(panel.saveAll())));
    Edt.run(
        () -> {
          assertSame(models.getFirst(), panel.workspace().active());
          for (var model : models) assertFalse(model.session().isDirty(), model.name());
        });
  }

  @Test
  void reviewReadsTheRevisionAsAModel() throws Exception {
    openAll();
    var loads =
        loads(
            () -> {
              panel.review().compare();
              assertTrue(
                  panel.review().summary().startsWith("Since HEAD: "), panel.review().summary());
            });
    // Target (phase 4): the one revision read stays, from memory instead of a temp folder.
    assertEquals(counts("Git.loadGeneric", 1), loads, "loads");
  }

  @Test
  void openingTheProjectsModels() throws Exception {
    var loads = loads(this::openAllOnEdt);
    // Each model's first diagram and its validation resolve the other models: A2 and A3 read
    // both of theirs (A1 references nothing). Target (phase 2.8): one load per model (3), seeding
    // the shared saved models.
    assertEquals(counts("GenericStore.open", 3, "ProjectModels.index", 4), loads, "loads");
  }

  private void openAllOnEdt() {
    assertTrue(panel.openProject(fixture.root()), dialogs.asked.toString());
    for (int i = 0; i < SIZES.length; i++)
      assertTrue(panel.open(fixture.folder(i)), dialogs.asked.toString());
  }
}
