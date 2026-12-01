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
 * How many full model loads ({@code GenericReader.load}) each project action causes, by reason.
 * Counts, unlike timings, are deterministic, so they belong in the standard suite: a change that
 * reads more models from disk fails here.
 *
 * <p>The expected counts pin today's behaviour; a change that lowers one updates it in the same
 * change, and one that raises it has to justify the new reads.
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
  void findUsagesReadsNothingWhenEveryModelIsOpen() throws Exception {
    openAll();
    var hub = fixture.hubClass();
    Edt.run(() -> panel.navigate(hub));
    settle();
    var loads = loads(() -> panel.showUsages(hub));
    // Every model is open: the saved models and their reference tables are in memory (phase 2).
    assertEquals(counts(), loads, "loads");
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
  void savingOneModelReadsNothing() throws Exception {
    openAll();
    var loads = saveTheHubThenEditA3();
    // A2 and A3 see A1's new saved state from memory; their canvases redraw A1's classes without
    // reading a file (phase 2).
    assertEquals(counts(), loads.get(0), "save");
    // Setting a reference to A1 resolves it from memory (phase 2.6).
    assertEquals(counts(), loads.get(1), "activate and edit after another save");
  }

  @Test
  void withoutForeignViewsTheFirstEditAfterAnotherModelsSaveReadsNothing() throws Exception {
    fixture = ProjectFixture.create(temp.resolve("no-views"), SIZES, 20261122L, 6, 0, true);
    openAll();
    var loads = saveTheHubThenEditA3();
    // No canvas shows another model's element, so the save itself reads nothing.
    assertEquals(counts(), loads.get(0), "save");
    // A3's view was never emptied: its edit and validation resolve A1 and A2 from memory.
    assertEquals(counts(), loads.get(1), "activate and edit after another save");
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
    // The save's own event and each dependent model's refresh arrive as one (phase 1.3).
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
    // One load per model: each model's references resolve into the models opened before it, from
    // memory (phase 2.8).
    assertEquals(counts("GenericStore.open", 3), loads, "loads");
  }

  /** What the Usages panel lists for {@code id}, found from the active model. */
  List<Dialogs.Choice> usagesOf(UUID id) throws Exception {
    return Edt.call(
        () -> {
          panel.showUsages(id);
          var shown = panel.usages().usageList().getModel();
          var out = new ArrayList<Dialogs.Choice>();
          for (int i = 0; i < shown.getSize(); i++) out.add(shown.getElementAt(i));
          return out;
        });
  }

  static List<UUID> ids(List<Dialogs.Choice> choices) {
    return choices.stream().map(Dialogs.Choice::id).toList();
  }

  @Test
  void aModelThatIsNotOpenIsReadOnceUntilItsFilesChange() throws Exception {
    // A1 and A3 open, A2 not: A3 references A2, so its validation reads A2 once.
    var opened =
        loads(
            () -> {
              assertTrue(panel.openProject(fixture.root()), dialogs.asked.toString());
              assertTrue(panel.open(fixture.folder(0)), dialogs.asked.toString());
              assertTrue(panel.open(fixture.folder(2)), dialogs.asked.toString());
            });
    assertEquals(counts("GenericStore.open", 2, "SavedModels.load", 1), opened, "open");
    var hub = fixture.hubClass();
    Edt.run(() -> panel.navigate(hub));
    settle();
    var mark = Trace.Loads.mark();
    var first = usagesOf(hub);
    assertEquals(counts(), mark.since(), "A2 is already read, and unchanged");
    assertTrue(
        first.stream().anyMatch(c -> c.label().startsWith("A2 › ")),
        first.stream().map(Dialogs.Choice::label).toList().toString());
    // Changed outside Architect: the next lookup reads A2 again.
    var record = fixture.folder(1).resolve(dev.architect.storage.ModelLayout.MANIFEST);
    java.nio.file.Files.setLastModifiedTime(
        record,
        java.nio.file.attribute.FileTime.fromMillis(
            java.nio.file.Files.getLastModifiedTime(record).toMillis() + 5_000));
    mark = Trace.Loads.mark();
    assertEquals(ids(first), ids(usagesOf(hub)));
    assertEquals(counts("SavedModels.load", 1), mark.since(), "A2 changed on disk");
  }

  @Test
  void otherModelsAreSeenAsSavedButFindUsagesSeesTheOpenOnesNow() throws Exception {
    openAll();
    var hub = fixture.hubClass();
    var a1 = Edt.call(() -> panel.workspace().models().get(0));
    var a3 = Edt.call(() -> panel.workspace().models().get(2));
    var attribute =
        a3.state().snapshot().items().stream()
            .filter(i -> i.stereotype().name().equals("Property"))
            .map(i -> i.id())
            .sorted()
            .toList()
            .getLast();
    Edt.run(
        () -> {
          panel.navigate(attribute);
          assertEquals(
              Optional.empty(),
              panel.tryExecute(
                  "Type", List.of(SetValue.of(attribute, "type", new Value.Ref(hub)))));
          panel.navigate(hub);
          assertEquals(
              Optional.empty(),
              panel.tryExecute(
                  "Rename", List.of(SetValue.of(hub, "name", new Value.Text("Renamed hub")))));
        });
    // Unsaved: A3 sees A1's saved name, while Find Usages in A1 lists A3's usage as it is now.
    assertTrue(ids(usagesOf(hub)).contains(attribute));
    assertNotEquals(
        new Value.Text("Renamed hub"),
        Edt.call(() -> a3.state().foreign().find(hub).orElseThrow().item().values().get("name")));
    // Undone before any save: the usage is gone from Find Usages at once.
    Edt.run(() -> panel.workspace().activate(a3.modelId()));
    Edt.run(() -> panel.workspace().undo());
    Edt.run(() -> panel.workspace().activate(a1.modelId()));
    assertFalse(ids(usagesOf(hub)).contains(attribute));
    Edt.run(() -> assertTrue(panel.save()));
    assertEquals(
        new Value.Text("Renamed hub"),
        Edt.call(() -> a3.state().foreign().find(hub).orElseThrow().item().values().get("name")));
  }

  @Test
  void aSaveRefreshesOnlyTheModelsThatDependOnIt() throws Exception {
    openAll();
    settle();
    var models = Edt.call(() -> panel.workspace().models());
    var a1 = models.get(0);
    var a2 = models.get(1);
    var a3 = models.get(2);
    var a1Before = Edt.call(() -> a1.state());
    var a3Before = Edt.call(() -> a3.state());
    Edt.run(
        () -> {
          panel.workspace().activate(a2.modelId());
          var root = a2.state().snapshot().modelId();
          assertEquals(
              Optional.empty(),
              panel.tryExecute("Rename", List.of(SetValue.of(root, "name", new Value.Text("B")))));
          assertTrue(panel.save());
        });
    // A1 references nothing: it keeps its state and cached findings. A3 references A2.
    assertSame(a1Before, Edt.call(() -> a1.state()));
    assertNotSame(a3Before, Edt.call(() -> a3.state()));
  }

  private void openAllOnEdt() {
    assertTrue(panel.openProject(fixture.root()), dialogs.asked.toString());
    for (int i = 0; i < SIZES.length; i++)
      assertTrue(panel.open(fixture.folder(i)), dialogs.asked.toString());
  }
}
