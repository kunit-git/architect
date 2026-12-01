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
 * Models of one project open side by side (docs/projects.md): each sees the others as saved, from
 * one shared {@link SavedModels}, and a save of one refreshes the models that depend on it.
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
  void twoModelsOpenSideBySideAndASaveRefreshesTheModelsThatDependOnIt() throws Exception {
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
      // Landscape references nothing in Search: its state, cached findings included, is kept.
      assertEquals(List.of("opened", "opened"), events);

      // Search references Landscape's Payments: a save of Landscape refreshes Search.
      var service =
          search
              .execute(
                  new CreateItem(
                      new StereotypeId(TestProfiles.SERVICES, "Service"),
                      team,
                      Map.of("name", new Text("Indexer"))))
              .created()
              .getFirst();
      search.execute(
          dev.architect.commands.generic.SetValue.of(
              service,
              "onCall",
              new dev.architect.model.generic.Value.Ref(ServicesModel.PAYMENTS)));
      var before = search.state();
      addTeam(landscape, "Platform");
      landscape.save();
      assertEquals(List.of("opened", "opened", "refreshed"), events);
      assertNotSame(before, search.state(), "findings are computed again");
      assertEquals(before.snapshot(), search.state().snapshot());
      // Nothing of either model was read from disk: both are open.
      assertEquals(0, models.saved().readFromDisk());

      models.close(searchId);
      assertFalse(models.isOpen(searchId));
      assertEquals(List.of("opened", "opened", "refreshed", "closed"), events);
    }
  }

  @Test
  void findUsagesSeesTheOtherOpenModelsUnsavedEdits() throws Exception {
    try (var models = new OpenModels(project(), new ModelSessions(RUNTIME))) {
      var landscapeId = models.project().models().getFirst().id();
      var landscape = models.open(landscapeId);
      var search = models.create("Search", TestProfiles.services());
      var team = addTeam(search, "Search team");
      var service =
          search
              .execute(
                  new CreateItem(
                      new StereotypeId(TestProfiles.SERVICES, "Service"),
                      team,
                      Map.of("name", new Text("Indexer"))))
              .created()
              .getFirst();
      search.execute(
          dev.architect.commands.generic.SetValue.of(
              service,
              "onCall",
              new dev.architect.model.generic.Value.Ref(ServicesModel.PAYMENTS)));
      var targets = Set.of(ServicesModel.PAYMENTS);

      // Not saved yet: validation's view does not have it, Find Usages' does.
      assertEquals(
          List.of(),
          dev.architect.project.ProjectReferences.usages(models.saved(), landscapeId, targets)
              .incoming());
      var now =
          dev.architect.project.ProjectReferences.usages(
              models.saved().current(), landscapeId, targets);
      assertEquals(
          List.of("Search › Indexer (onCall)"),
          now.incoming().stream().map(Object::toString).toList());
      assertEquals(service, now.incoming().getFirst().item());
      // From Search, Landscape's element includes Landscape's own unsaved usages.
      var platform = addTeam(landscape, "Platform");
      var billing =
          landscape
              .execute(
                  new CreateItem(
                      new StereotypeId(TestProfiles.SERVICES, "Service"),
                      platform,
                      Map.of("name", new Text("Gateway"))))
              .created()
              .getFirst();
      landscape.execute(
          dev.architect.commands.generic.SetValue.of(
              billing,
              "onCall",
              new dev.architect.model.generic.Value.Ref(ServicesModel.PAYMENTS)));
      var searchId = search.state().snapshot().modelId();
      assertTrue(
          dev.architect.project.ProjectReferences.usagesOfForeign(
                  models.saved().current(), searchId, landscapeId, targets)
              .incoming()
              .stream()
              .anyMatch(u -> u.item().equals(billing)));
      assertFalse(
          dev.architect.project.ProjectReferences.usagesOfForeign(
                  models.saved(), searchId, landscapeId, targets)
              .incoming()
              .stream()
              .anyMatch(u -> u.item().equals(billing)));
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
