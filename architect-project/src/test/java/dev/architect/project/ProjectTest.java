package dev.architect.project;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.Diagnostic;
import dev.architect.profiles.Capabilities;
import dev.architect.profiles.model.Snapshot;
import dev.architect.storage.GenericReader;
import dev.architect.storage.GenericStore;
import dev.architect.testkit.DirectoryContents;
import dev.architect.testkit.ServicesModel;
import dev.architect.testkit.TestProfiles;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * A project keeps models and the profile library together (docs/projects.md): models are imported
 * or created into it, their custom profile versions join the library, and the project file is
 * checked against its folders.
 */
class ProjectTest {
  static final Capabilities NONE = Capabilities.none();
  @TempDir Path temp;

  Path model(String name, Snapshot snapshot) throws Exception {
    var dir = temp.resolve("outside").resolve(name);
    try (var store = GenericStore.create(dir, snapshot)) {}
    return dir;
  }

  @Test
  void aNewProjectIsAnEmptyFolderWithItsFile() throws Exception {
    var project = Project.create(temp.resolve("p"), "Payments");
    assertEquals("Payments", project.name());
    assertEquals(List.of(), project.models());
    assertEquals(List.of(), project.diagnostics());
    assertTrue(Files.isDirectory(project.root().resolve("models")));
    assertTrue(Files.isDirectory(project.root().resolve("profiles")));
    var reread = Project.open(project.root());
    assertEquals(project.manifest(), reread.manifest());
    assertArrayEquals(
        project.manifest().bytes(),
        Files.readAllBytes(project.root().resolve(ProjectManifest.FILE)));

    assertEquals(
        "NOT_EMPTY",
        assertThrows(ProjectException.class, () -> Project.create(project.root(), "Again")).code());
    assertEquals(
        "NOT_A_PROJECT",
        assertThrows(ProjectException.class, () -> Project.open(temp.resolve("outside"))).code());
  }

  @Test
  void importingCopiesTheModelAndAdoptsItsProfileVersion() throws Exception {
    var source = model("landscape", ServicesModel.build());
    var before = DirectoryContents.read(source);
    var project = Project.create(temp.resolve("p"), "P");

    var imported = project.importModel(source, NONE);
    project = imported.project();
    assertEquals("models/shop-landscape", imported.model().path());
    assertEquals(List.of("com.example.services@1.0.0"), imported.addedProfiles());
    assertTrue(
        Files.isRegularFile(
            project.root().resolve("profiles/com.example.services-1.0.0/profile.json")));
    assertEquals(
        Set.of(),
        DirectoryContents.changedPaths(before, DirectoryContents.read(source)),
        "the source is not changed");
    assertEquals(List.of(), project.profiles().problems(), "the library holds a readable package");
    assertEquals(1, project.profiles().repository().all().size());

    var load = GenericReader.load(project.folder(imported.model()), NONE);
    assertEquals(List.of(), load.diagnostics());
    assertEquals(imported.model().id(), load.snapshot().modelId());
    var check = ProjectValidation.validate(project, NONE);
    assertFalse(check.hasErrors(), check.toString());

    var again = project;
    assertEquals(
        "DUPLICATE_MODEL",
        assertThrows(ProjectException.class, () -> again.importModel(source, NONE)).code());
    assertEquals(
        imported.model(), project.find("Shop landscape").orElseThrow(), "found by model name");
    assertEquals(imported.model(), project.find("shop-landscape").orElseThrow());
    assertEquals(imported.model(), project.find(imported.model().id().toString()).orElseThrow());
  }

  @Test
  void aDifferentProfileUnderAnExistingVersionIsRefused() throws Exception {
    var project = Project.create(temp.resolve("p"), "P");
    project = project.importModel(model("a", ServicesModel.build()), NONE).project();
    var changed =
        TestProfiles.services(
            files -> {
              files.put(
                  "stereotypes/team.json",
                  files
                      .get("stereotypes/team.json")
                      .replace("\"label\": \"Team\"", "\"label\": \"Squad\""));
              return files;
            },
            NONE);
    var other = model("b", Snapshot.create(UUID.randomUUID(), "Other", changed));
    var target = project;
    var refused = assertThrows(ProjectException.class, () -> target.importModel(other, NONE));
    assertEquals("PROFILE_VERSION_CONFLICT", refused.code());
    assertEquals(1, Project.open(project.root()).models().size(), "nothing was registered");
    try (var children = Files.list(project.root().resolve("models"))) {
      assertEquals(1, children.count(), "nothing was copied");
    }
  }

  @Test
  void newModelsAreCreatedInsideTheProject() throws Exception {
    var project = Project.create(temp.resolve("p"), "P");
    var created = project.createModel("Billing Ä", TestProfiles.services());
    assertEquals("models/billing-a", created.model().path());
    assertEquals(List.of("com.example.services@1.0.0"), created.addedProfiles());
    var second = created.project().createModel("Billing Ä", TestProfiles.services());
    assertEquals("models/billing-a-2", second.model().path());
    assertEquals(List.of(), second.addedProfiles(), "the version is already in the library");
    assertEquals(2, second.project().models().size());
  }

  @Test
  void theProjectFileIsCheckedAgainstItsFolders() throws Exception {
    var project = Project.create(temp.resolve("p"), "P");
    project = project.createModel("Kept", TestProfiles.services()).project();
    var gone = project.createModel("Gone", TestProfiles.services()).project();
    // A model folder copied in by hand, not listed.
    var stray = gone.root().resolve("models/stray");
    try (var store =
        GenericStore.create(
            stray, Snapshot.create(UUID.randomUUID(), "Stray", TestProfiles.services()))) {}
    try (var walk = Files.walk(gone.root().resolve("models/gone"))) {
      for (var p : walk.sorted(Comparator.reverseOrder()).toList()) Files.delete(p);
    }

    var reopened = Project.open(gone.root());
    var codes = reopened.diagnostics().stream().map(Diagnostic::code).toList();
    assertEquals(
        List.of("MISSING_MODEL", "UNLISTED_MODEL"), codes, reopened.diagnostics().toString());
    var registered = reopened.register("models/stray");
    assertEquals(
        List.of("MISSING_MODEL"), registered.diagnostics().stream().map(Diagnostic::code).toList());
    assertTrue(ProjectValidation.validate(registered, NONE).hasErrors());
  }

  /** A project may come from someone else, and Git checks out symbolic links. */
  @Test
  void projectWritesNeverFollowALinkPlantedInTheProject() throws Exception {
    var victim = temp.resolve("home").resolve("rc");
    Files.createDirectories(victim.getParent());
    Files.writeString(victim, "precious");
    var project = Project.create(temp.resolve("p"), "P");
    Files.createSymbolicLink(project.root().resolve(ProjectManifest.FILE + ".tmp"), victim);
    project = project.createModel("Billing", TestProfiles.services()).project();
    assertEquals("precious", Files.readString(victim));
    assertEquals(1, Project.open(project.root()).models().size());

    // A linked models folder: nothing is created, moved or deleted outside the project.
    var outside = Files.createDirectories(temp.resolve("outside-models"));
    var models = project.root().resolve("models");
    var kept = Files.move(models, project.root().resolve("kept-models"));
    Files.createSymbolicLink(models, outside);
    var linked = project;
    assertThrows(
        java.io.IOException.class, () -> linked.createModel("Payments", TestProfiles.services()));
    var id = linked.models().getFirst().id();
    Files.move(kept.resolve("billing"), outside.resolve("billing"));
    assertThrows(java.io.IOException.class, () -> linked.removeModel(id, null));
    assertTrue(Files.isDirectory(outside.resolve("billing")));
    try (var names = Files.list(outside)) {
      assertEquals(List.of(outside.resolve("billing")), names.toList());
    }
  }
}
