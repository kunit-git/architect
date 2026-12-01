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
        Session.open(project.folder(m), NONE, UUID::randomUUID, Editor.DEFAULT_HISTORY_LIMIT);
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

    var check = ProjectValidation.validate(project, NONE);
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
    var after = ProjectValidation.validate(project, NONE);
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

  /** A model referencing {@link ServicesModel#PAYMENTS} from a new service {@code name}. */
  UUID referencePayments(Project project, ProjectManifest.ModelEntry m, String name)
      throws Exception {
    try (var session = open(project, m)) {
      var team =
          session
              .execute(
                  new CreateItem(
                      new StereotypeId(TestProfiles.SERVICES, "Team"),
                      session.state().snapshot().modelId(),
                      Map.of("name", new Text(name + " team"))))
              .created()
              .getFirst();
      var service =
          session
              .execute(
                  new CreateItem(
                      new StereotypeId(TestProfiles.SERVICES, "Service"),
                      team,
                      Map.of("name", new Text(name))))
              .created()
              .getFirst();
      session.execute(SetValue.of(service, "onCall", new Ref(ServicesModel.PAYMENTS)));
      session.save();
      return service;
    }
  }

  @Test
  void usagesOfAnotherModelsElementIncludeItsOwnModelsUsages() throws Exception {
    var source = temp.resolve("outside/landscape");
    try (var store = GenericStore.create(source, ServicesModel.build())) {}
    var project = Project.create(temp.resolve("p"), "P");
    var landscape = project.importModel(source, NONE);
    project = landscape.project();
    var search = project.createModel("Search", TestProfiles.services());
    project = search.project();
    var catalog = project.createModel("Catalog", TestProfiles.services());
    project = catalog.project();
    var indexer = referencePayments(project, search.model(), "Indexer");
    var listing = referencePayments(project, catalog.model(), "Listing");
    var models = new ProjectModels.FromDisk(project, NONE);
    var home = landscape.model().id();

    // From Search, which shows and references the landscape's team.
    var usages =
        ProjectReferences.usagesOfForeign(
            models, search.model().id(), home, Set.of(ServicesModel.PAYMENTS));
    assertEquals(
        List.of("Catalog › Listing (onCall)", "Shop landscape › Billing (onCall)"),
        usages.incoming().stream().map(Object::toString).toList(),
        "the sibling model's reference and the home model's own; not Search's");
    assertEquals(listing, usages.incoming().getFirst().item());
    assertEquals(ServicesModel.BILLING, usages.incoming().get(1).item());
    assertEquals(
        List.of("Shop landscape › Service map"),
        usages.shown().stream().map(Object::toString).toList());
    assertEquals(ServicesModel.MAP, usages.shown().getFirst().diagram());
    assertFalse(
        usages.incoming().stream().anyMatch(u -> u.item().equals(indexer)),
        "the current model's own usages come from its live index");

    // From the home model itself, the lookup is the ordinary one.
    var fromHome =
        ProjectReferences.usagesOfForeign(models, home, home, Set.of(ServicesModel.PAYMENTS));
    assertEquals(
        List.of("Catalog › Listing (onCall)", "Search › Indexer (onCall)"),
        fromHome.incoming().stream().map(Object::toString).toList());
  }

  @Test
  void anotherModelsDiagramShowingAnElementThatRefersToItIsAUsage() throws Exception {
    var source = temp.resolve("outside/landscape");
    try (var store = GenericStore.create(source, ServicesModel.build())) {}
    var project = Project.create(temp.resolve("p"), "P");
    var landscape = project.importModel(source, NONE);
    project = landscape.project();
    var search = project.createModel("Search", TestProfiles.services());
    project = search.project();
    var indexer = referencePayments(project, search.model(), "Indexer");
    UUID map;
    try (var session = open(project, search.model())) {
      // Search's map shows Indexer, whose on-call team is the landscape's Payments, not Payments.
      map =
          session
              .execute(
                  new CreateDiagram(
                      new dev.architect.model.generic.DiagramTypeId(
                          TestProfiles.SERVICES, "ServiceMap"),
                      session.state().snapshot().modelId(),
                      "Search map"))
              .created()
              .getFirst();
      session.execute(new AddNode(map, indexer, dev.architect.model.Bounds.of(10, 10, 120, 60)));
      session.save();
    }
    var usages =
        ProjectReferences.usages(
            new ProjectModels.FromDisk(project, NONE),
            landscape.model().id(),
            Set.of(ServicesModel.PAYMENTS));
    var shown = usages.shown();
    assertEquals(1, shown.size(), shown.toString());
    assertEquals("Search › Search map", shown.getFirst().toString());
    assertEquals(map, shown.getFirst().diagram());
    assertEquals(0, shown.getFirst().views(), "Payments itself is not on it");
    assertEquals("shows it as the on-call team of service 'Indexer'", shown.getFirst().detail());
  }

  @Test
  void aDiagramInAThirdModelCanShowTheReferrerInsteadOfTheTarget() throws Exception {
    var source = temp.resolve("outside/landscape");
    try (var store = GenericStore.create(source, ServicesModel.build())) {}
    var landscape = Project.create(temp.resolve("p"), "P").importModel(source, NONE);
    var search = landscape.project().createModel("Search", TestProfiles.services());
    var maps = search.project().createModel("Maps", TestProfiles.services());
    var project = maps.project();
    var indexer = referencePayments(project, search.model(), "Indexer");
    var targets = Set.of(ServicesModel.PAYMENTS);
    try (var session = open(project, maps.model())) {
      var diagram =
          session
              .execute(
                  new CreateDiagram(
                      new dev.architect.model.generic.DiagramTypeId(
                          TestProfiles.SERVICES, "ServiceMap"),
                      maps.model().id(),
                      "Indexing"))
              .created()
              .getFirst();
      session.execute(new AddNode(diagram, indexer, dev.architect.model.Bounds.of(0, 0, 120, 60)));
      session.save();
      var found = ProjectReferences.usages(project, landscape.model().id(), targets, NONE);
      assertEquals(
          List.of("Maps › Indexing"), found.shown().stream().map(Object::toString).toList());
      assertEquals(indexer, found.shown().getFirst().ways().getFirst().source());
      assertEquals(0, found.shown().getFirst().views());
      assertEquals(
          List.of(indexer),
          found.incoming().stream().map(ProjectReferences.Incoming::item).toList());

      session.execute(
          new AddNode(
              diagram, ServicesModel.PAYMENTS, dev.architect.model.Bounds.of(200, 0, 120, 60)));
      session.save();
      var both = ProjectReferences.shown(project, landscape.model().id(), targets, NONE);
      assertEquals(1, both.size());
      assertEquals(1, both.getFirst().views());
      assertEquals(2, both.getFirst().ways().size());
    }
    // Retyping the referrer in its open model removes the indirect way, even before a save.
    try (var session = open(project, search.model())) {
      var team = session.state().snapshot().item(indexer).orElseThrow().ownerId();
      session.execute(SetValue.of(indexer, "onCall", new Ref(team)));
      var usages =
          ProjectReferences.usages(
              new ProjectModels.FromDisk(project, NONE),
              session.state().snapshot(),
              landscape.model().id(),
              targets);
      var map =
          usages.shown().stream()
              .filter(d -> d.model().equals(maps.model()))
              .findFirst()
              .orElseThrow();
      assertEquals(1, map.ways().size());
      assertEquals(1, map.views());
    }
  }
}
