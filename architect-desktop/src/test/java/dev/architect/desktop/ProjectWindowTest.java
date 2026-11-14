package dev.architect.desktop;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.profile.uml.UmlSamples;
import dev.architect.project.Project;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The window works on projects (docs/projects.md): a new project, models created in it or imported
 * into it, a model folder outside any project offered for import, and models opened from the
 * project.
 */
class ProjectWindowTest {
  @TempDir Path temp;
  ScriptedDialogs dialogs;
  UserSettings settings;
  ProfileModelPanel panel;
  final List<String> titles = new ArrayList<>();

  @BeforeEach
  void setUp() throws Exception {
    dialogs = new ScriptedDialogs();
    settings = UserSettings.load(temp.resolve("config"));
    Edt.run(
        () -> {
          panel = UmlWindows.panel(dialogs, settings);
          panel.projectsOnly = true;
          panel.setTitleListener(titles::add);
        });
  }

  @AfterEach
  void tearDown() throws Exception {
    Edt.run(() -> panel.workspace().close());
  }

  static Path real(Path p) throws java.io.IOException {
    return p.toRealPath();
  }

  String modelName() {
    var s = panel.workspace().state().snapshot();
    return UmlWindows.name(s, s.modelId());
  }

  @Test
  void aProjectCollectsNewAndImportedModels() throws Exception {
    var dir = temp.resolve("demo");
    dialogs.then(dir, "Demo");
    Edt.run(() -> assertTrue(panel.newProject(), dialogs.asked.toString()));
    assertEquals("Demo", panel.project().name());
    assertFalse(panel.workspace().isOpen(), "a new project has no model yet");
    assertEquals(dir.toAbsolutePath().normalize(), settings.recentProjects().getFirst());

    // New model: the bundled UML (first option), then a name.
    dialogs.then(0, "Orders");
    Edt.run(() -> assertTrue(panel.newModel(), dialogs.asked.toString()));
    assertEquals("Orders", modelName());
    assertFalse(panel.workspace().session().isDirty(), "the new model is saved");
    assertTrue(titles.getLast().endsWith("— Demo — Architect"), titles.getLast());
    assertTrue(real(panel.workspace().session().root()).startsWith(real(dir.resolve("models"))));

    // A model folder outside the project is offered for import, never opened in place.
    var outside = UmlWindows.shop(temp.resolve("outside/shop"));
    dialogs.then(-1);
    Edt.run(() -> assertFalse(panel.open(outside)));
    assertTrue(dialogs.last().startsWith("choose: Model outside a project"), dialogs.last());
    dialogs.then(0);
    Edt.run(() -> assertTrue(panel.open(outside), dialogs.asked.toString()));
    assertEquals("Shop", modelName());
    assertEquals(real(dir.resolve("models/shop")), real(panel.workspace().session().root()));
    assertEquals(2, Project.open(dir).models().size());

    Edt.run(
        () -> {
          var rows = panel.projectPanel().rowsText();
          assertTrue(rows.contains("Models (2)"), rows.toString());
          assertTrue(rows.stream().anyMatch(r -> r.startsWith("Orders  —  UML")), rows.toString());
        });

    // Open Model lists the project's models (by name).
    dialogs.then(0);
    Edt.run(() -> assertTrue(panel.openModel()));
    assertTrue(dialogs.last().startsWith("choose: Open model"), dialogs.last());
    assertEquals("Orders", modelName());
  }

  @Test
  void openingAProjectOrAModelInsideItSetsTheProject() throws Exception {
    var project = Project.create(temp.resolve("p"), "Shop project");
    var imported =
        project.importModel(UmlWindows.shop(temp.resolve("src/shop")), UmlSamples.capabilities());
    var model = imported.project().folder(imported.model());

    Edt.run(() -> assertTrue(panel.open(project.root())));
    assertEquals("Shop project", panel.project().name());
    assertFalse(panel.workspace().isOpen());
    Edt.run(() -> assertTrue(panel.projectPanel().rowsText().contains("Models (1)")));

    Edt.run(() -> assertTrue(panel.workspace().isOpen() || panel.open(model)));
    assertEquals("Shop", modelName());
    assertEquals(project.root(), panel.project().root());

    // From a fresh window, opening the model folder opens it within its project.
    Edt.run(() -> panel.workspace().close());
    Edt.run(
        () -> {
          panel = UmlWindows.panel(dialogs, settings);
          panel.projectsOnly = true;
          assertTrue(panel.open(model));
          assertEquals("Shop project", panel.project().name());
        });

    assertEquals(project.root(), settings.recentProjects().getFirst(), "the project is remembered");
  }

  @Test
  void importingIntoANewProjectFromAStandaloneFolder() throws Exception {
    var outside = UmlWindows.orders(temp.resolve("orders"));
    var dir = temp.resolve("new");
    // "Import into a new project…", then the new project's folder and name.
    dialogs.then(0, dir, "Fresh");
    Edt.run(() -> assertTrue(panel.open(outside), dialogs.asked.toString()));
    assertEquals("Fresh", panel.project().name());
    assertTrue(real(panel.workspace().session().root()).startsWith(real(dir)));
    assertTrue(Files.exists(outside.resolve("architect-model.json")), "the source stays");
  }
}
