package dev.architect.application;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.application.ProjectUpgrade.Status;
import dev.architect.commands.generic.Session;
import dev.architect.model.generic.ProfileId;
import dev.architect.profiles.Capabilities;
import dev.architect.profiles.ProfileEnvironment;
import dev.architect.profiles.ProfileManifest;
import dev.architect.project.Project;
import dev.architect.storage.GenericReader;
import dev.architect.storage.GenericStore;
import dev.architect.testkit.ServicesModel;
import dev.architect.testkit.TestProfiles;
import java.nio.file.Path;
import java.util.*;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Every model of a profile is moved to a new library version at once; each model is planned and
 * saved on its own, and a model whose records would become invalid is reported and left unchanged.
 */
class ProjectUpgradeTest {
  static final Capabilities NONE = Capabilities.none();
  static final ApplicationRuntime RUNTIME = ApplicationRuntime.standard();
  static final ProfileId SERVICES = new ProfileId(TestProfiles.SERVICES);
  @TempDir Path temp;

  static ProfileEnvironment version(String version, UnaryOperator<Map<String, String>> edit) {
    return TestProfiles.services(
        files -> {
          files.put(
              ProfileManifest.FILE,
              files
                  .get(ProfileManifest.FILE)
                  .replace(
                      "\"packageVersion\": \"1.0.0\"", "\"packageVersion\": \"" + version + "\""));
          return edit.apply(files);
        },
        NONE);
  }

  /** A project with the services sample (which has tiers) and an empty services model. */
  Project project() throws Exception {
    var source = temp.resolve("outside/landscape");
    try (var store = GenericStore.create(source, ServicesModel.build())) {}
    var project = Project.create(temp.resolve("p"), "P");
    project = project.importModel(source, NONE).project();
    return project.createModel("Empty", TestProfiles.services()).project();
  }

  String pinned(Project project, String path) {
    var entry =
        project.models().stream().filter(m -> m.path().equals(path)).findFirst().orElseThrow();
    return GenericReader.load(project.folder(entry), NONE)
        .snapshot()
        .manifest()
        .version()
        .toString();
  }

  static Map<String, Status> statuses(List<ProjectUpgrade.ModelResult> results) {
    var out = new TreeMap<String, Status>();
    for (var r : results) out.put(r.model().path(), r.status());
    return out;
  }

  @Test
  void anAdditiveVersionIsAdoptedByEveryModel() throws Exception {
    var project = project();
    var v11 =
        version(
            "1.1.0",
            files -> {
              files.put(
                  "stereotypes/service.json",
                  files
                      .get("stereotypes/service.json")
                      .replace(
                          "\"properties\": [\n",
                          "\"properties\": [\n    {\"key\": \"owner\", \"label\": \"Owner\", \"type\": \"text\"},\n"));
              return files;
            });
    assertTrue(project.addProfile(v11.packages().getFirst()));

    var dry = ProjectUpgrade.run(project, SERVICES, null, null, false, RUNTIME);
    assertEquals(
        Map.of("models/empty", Status.READY, "models/shop-landscape", Status.READY), statuses(dry));
    assertEquals("1.0.0", pinned(project, "models/shop-landscape"), "a dry run changes nothing");

    var done = ProjectUpgrade.run(project, SERVICES, null, null, true, RUNTIME);
    assertEquals(
        Map.of("models/empty", Status.UPGRADED, "models/shop-landscape", Status.UPGRADED),
        statuses(done));
    assertEquals("1.1.0", pinned(project, "models/shop-landscape"));
    assertEquals("1.1.0", pinned(project, "models/empty"));
    assertFalse(dev.architect.project.ProjectValidation.validate(project, NONE).hasErrors());

    var again = ProjectUpgrade.run(project, SERVICES, null, null, true, RUNTIME);
    assertEquals(Status.UP_TO_DATE, again.getFirst().status());
  }

  @Test
  void aBlockedModelIsLeftUnchangedAndAMappingUnblocksIt() throws Exception {
    var project = project();
    // 2.0.0 renames the tier to layer everywhere.
    var v2 =
        version(
            "2.0.0",
            files -> {
              files.replaceAll((path, text) -> text.replace("tier", "layer"));
              return files;
            });
    project.addProfile(v2.packages().getFirst());

    var mixed = ProjectUpgrade.run(project, SERVICES, null, null, true, RUNTIME);
    assertEquals(
        Map.of("models/empty", Status.UPGRADED, "models/shop-landscape", Status.BLOCKED),
        statuses(mixed));
    assertEquals("1.0.0", pinned(project, "models/shop-landscape"));
    assertTrue(
        ProjectUpgrade.text(mixed).stream().anyMatch(l -> l.contains("UNKNOWN_PROPERTY")),
        ProjectUpgrade.text(mixed).toString());

    var mapping =
        Map.<String, Object>of(
            "renameProperties",
            Map.of(TestProfiles.SERVICES + ":Service", Map.of("tier", "layer")));
    var mapped = ProjectUpgrade.run(project, SERVICES, "2.0.0", mapping, true, RUNTIME);
    assertEquals(
        Map.of("models/empty", Status.UP_TO_DATE, "models/shop-landscape", Status.UPGRADED),
        statuses(mapped));
    var landscape =
        project.models().stream()
            .filter(m -> m.path().equals("models/shop-landscape"))
            .findFirst()
            .orElseThrow();
    var snapshot = GenericReader.load(project.folder(landscape), NONE).snapshot();
    assertTrue(
        snapshot.item(ServicesModel.BILLING).orElseThrow().get("layer").isPresent(),
        "the value moved");
  }

  @Test
  void aModelInUseIsReportedNotChanged() throws Exception {
    var project = project();
    project.addProfile(version("1.0.1", files -> files).packages().getFirst());
    var landscape =
        project.models().stream()
            .filter(m -> m.path().equals("models/shop-landscape"))
            .findFirst()
            .orElseThrow();
    try (var open = Session.open(project.folder(landscape))) {
      var results = ProjectUpgrade.run(project, SERVICES, null, null, true, RUNTIME);
      assertEquals(
          Map.of("models/empty", Status.UPGRADED, "models/shop-landscape", Status.FAILED),
          statuses(results));
      assertTrue(
          results.stream()
              .anyMatch(r -> r.status() == Status.FAILED && r.message().startsWith("in use")),
          ProjectUpgrade.text(results).toString());
    }
    assertEquals("1.0.0", pinned(project, "models/shop-landscape"));
    assertEquals(Map.of(SERVICES, 2), ProjectUpgrade.rootProfiles(project, RUNTIME));
  }
}
