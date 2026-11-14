package dev.architect.project;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.generic.*;
import dev.architect.model.generic.StereotypeId;
import dev.architect.model.generic.Value.*;
import dev.architect.profiles.Capabilities;
import dev.architect.profiles.model.ForeignRefs;
import dev.architect.storage.GenericStore;
import dev.architect.testkit.ServicesModel;
import dev.architect.testkit.TestProfiles;
import java.nio.file.Path;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * A model of a project references another's element: it is saved with the model, validated against
 * the other model, found by impact analysis from the owning model, and becomes a warning (never an
 * error) once the owner deletes it.
 */
class CrossModelProjectTest {
  static final Capabilities NONE = Capabilities.none();
  @TempDir Path temp;

  Session open(Project project, ProjectManifest.ModelEntry m) throws Exception {
    var session =
        Session.open(
            project.folder(m), NONE, Map.of(), UUID::randomUUID, Editor.DEFAULT_HISTORY_LIMIT);
    session.setForeignModels(new ProjectModels(project, m.id(), NONE));
    return session;
  }

  @Test
  void referencesAcrossModelsAreValidatedAndTheirImpactShown() throws Exception {
    var source = temp.resolve("outside/landscape");
    try (var store = GenericStore.create(source, ServicesModel.build())) {}
    var project = Project.create(temp.resolve("p"), "P");
    var a = project.importModel(source, NONE);
    project = a.project();
    var b = project.createModel("Search", TestProfiles.services());
    project = b.project();

    UUID service;
    try (var session = open(project, b.model())) {
      var root = session.state().snapshot().modelId();
      var team =
          session
              .execute(
                  new CreateItem(
                      new StereotypeId(TestProfiles.SERVICES, "Team"),
                      root,
                      Map.of("name", new Text("Search"))))
              .created()
              .getFirst();
      service =
          session
              .execute(
                  new CreateItem(
                      new StereotypeId(TestProfiles.SERVICES, "Service"),
                      team,
                      Map.of("name", new Text("Indexer"))))
              .created()
              .getFirst();
      session.execute(SetValue.of(service, "onCall", new Ref(ServicesModel.PAYMENTS)));
      assertEquals(List.of(), session.state().structuralFindings());
      session.save();
    }

    var check = ProjectValidation.validate(project, NONE, Map.of());
    assertFalse(check.hasErrors(), check.toString());
    assertFalse(
        check.models().get(b.model().path()).stream()
            .anyMatch(d -> d.code().equals("UNRESOLVED_MODEL_REFERENCE")),
        "resolved within the project");

    var incoming =
        ProjectReferences.incoming(project, a.model().id(), Set.of(ServicesModel.PAYMENTS), NONE);
    assertEquals(1, incoming.size());
    assertEquals("Search › Indexer (onCall)", incoming.getFirst().toString());
    assertEquals(service, incoming.getFirst().item());

    // The owner deletes the team; the other model keeps a warning and stays editable.
    try (var session = open(project, a.model())) {
      session.execute(new DeleteItems(Set.of(ServicesModel.PAYMENTS)));
      session.save();
    }
    var after = ProjectValidation.validate(project, NONE, Map.of());
    assertFalse(after.hasErrors(), after.toString());
    assertTrue(
        after.models().get(b.model().path()).stream()
            .anyMatch(d -> d.code().equals("UNRESOLVED_MODEL_REFERENCE")),
        after.toString());
    try (var session = open(project, b.model())) {
      assertEquals(
          "Payments",
          ForeignRefs.of(session.state().snapshot()).get(ServicesModel.PAYMENTS).name(),
          "the last known name is kept");
    }
  }
}
