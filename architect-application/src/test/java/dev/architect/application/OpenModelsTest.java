package dev.architect.application;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.generic.CreateItem;
import dev.architect.commands.generic.Session;
import dev.architect.model.generic.StereotypeId;
import dev.architect.model.generic.Value.Text;
import dev.architect.profiles.Capabilities;
import dev.architect.project.Project;
import dev.architect.project.ProjectException;
import dev.architect.storage.GenericStore;
import dev.architect.storage.ModelLockedException;
import dev.architect.testkit.ServicesModel;
import dev.architect.testkit.TestProfiles;
import java.nio.file.Path;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Models of one project open side by side (docs/projects.md): each sees the others as saved, and a
 * save of one renews the view of the others.
 */
class OpenModelsTest {
  static final ApplicationRuntime RUNTIME = ApplicationRuntime.standard();

  @TempDir Path temp;

  Project project() throws Exception {
    var source = temp.resolve("outside/landscape");
    try (var store = GenericStore.create(source, ServicesModel.build())) {}
    var project = Project.create(temp.resolve("p"), "P");
    return project.importModel(source, Capabilities.none()).project();
  }

  static UUID addTeam(Session session, String name) {
    return session
        .execute(
            new CreateItem(
                new StereotypeId(TestProfiles.SERVICES, "Team"),
                session.state().snapshot().modelId(),
                Map.of("name", new Text(name))))
        .created()
        .getFirst();
  }

  @Test
  void twoModelsOpenSideBySideAndASaveRenewsTheOthersView() throws Exception {
    var events = new ArrayList<String>();
    try (var models = new OpenModels(project(), new ModelSessions(RUNTIME))) {
      models.addListener(
          new OpenModels.Listener() {
            public void opened(UUID model, Session session) {
              events.add("opened");
            }

            public void closed(UUID model) {
              events.add("closed");
            }

            public void refreshed(UUID model) {
              events.add("refreshed");
            }
          });
      var landscapeId = models.project().models().getFirst().id();
      var landscape = models.open(landscapeId);
      assertSame(landscape, models.open(landscapeId), "opening twice returns the open model");

      var search = models.create("Search", TestProfiles.services());
      var searchId = search.state().snapshot().modelId();
      assertEquals(List.of(landscapeId, searchId), List.copyOf(models.all().keySet()));
      assertEquals(
          "Search",
          landscape.state().foreign().find(searchId).orElseThrow().modelName(),
          "a created model is seen by the models already open");

      // An unsaved element of Search is not seen by Landscape; a save shows it.
      var team = addTeam(search, "Search team");
      assertTrue(landscape.state().foreign().find(team).isEmpty());
      search.save();
      assertEquals("Search", landscape.state().foreign().find(team).orElseThrow().modelName());
      assertTrue(search.state().foreign().find(ServicesModel.PAYMENTS).isPresent());

      models.close(searchId);
      assertFalse(models.isOpen(searchId));
      assertEquals(List.of("opened", "opened", "refreshed", "refreshed", "closed"), events);
    }
  }

  @Test
  void closingReleasesTheLockAndAnUnknownModelIsRefused() throws Exception {
    var project = project();
    var id = project.models().getFirst().id();
    var sessions = new ModelSessions(RUNTIME);
    try (var models = new OpenModels(project, sessions)) {
      models.open(id);
      assertThrows(
          ModelLockedException.class,
          () -> sessions.open(project.folder(project.models().getFirst())));
      models.close(id);
      try (var again = sessions.open(project.folder(project.models().getFirst()))) {
        assertNotNull(again.state());
      }
      var missing = assertThrows(ProjectException.class, () -> models.open(UUID.randomUUID()));
      assertEquals("NOT_FOUND", missing.code());
    }
  }
}
