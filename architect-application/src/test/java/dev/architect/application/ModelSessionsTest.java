package dev.architect.application;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.generic.CreateItem;
import dev.architect.commands.generic.SetValue;
import dev.architect.diagrams.profile.Layouts;
import dev.architect.interchange.Export;
import dev.architect.interchange.FormatCatalog;
import dev.architect.interchange.ImportPlan;
import dev.architect.interchange.ModelFormat;
import dev.architect.model.generic.StereotypeId;
import dev.architect.model.generic.Value.Ref;
import dev.architect.model.generic.Value.Text;
import dev.architect.profiles.Capabilities;
import dev.architect.profiles.ProfileEnvironment;
import dev.architect.profiles.model.Snapshot;
import dev.architect.project.Project;
import dev.architect.storage.GenericStore;
import dev.architect.storage.ModelLockedException;
import dev.architect.testkit.ServicesModel;
import dev.architect.testkit.TestProfiles;
import dev.architect.validation.SnapshotValidator;
import java.nio.file.Path;
import java.util.*;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Opening models (FIX_ARCH.md C1, C3, P2): every front end opens through {@link ModelSessions},
 * which attaches the model's project before anyone sees the session, so a reference to another
 * model of the project resolves the same way everywhere; runtimes are values, so two of them work
 * side by side in one JVM.
 */
class ModelSessionsTest {
  static final ApplicationRuntime RUNTIME = ApplicationRuntime.standard();

  @TempDir Path temp;

  /** A project of two services models; the second references a team of the first. */
  Path project() throws Exception {
    var source = temp.resolve("outside/landscape");
    try (var store = GenericStore.create(source, ServicesModel.build())) {}
    var project = Project.create(temp.resolve("p"), "P");
    project = project.importModel(source, Capabilities.none()).project();
    var search = project.createModel("Search", TestProfiles.services());
    project = search.project();
    var folder = project.folder(search.model());
    try (var session = new ModelSessions(RUNTIME).open(folder)) {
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
      var service =
          session
              .execute(
                  new CreateItem(
                      new StereotypeId(TestProfiles.SERVICES, "Service"),
                      team,
                      Map.of("name", new Text("Indexer"))))
              .created()
              .getFirst();
      // Accepted because the project's other model resolves the reference.
      session.execute(SetValue.of(service, "onCall", new Ref(ServicesModel.PAYMENTS)));
      session.save();
    }
    return folder;
  }

  static List<String> codes(Snapshot snapshot, SnapshotValidator validator) {
    return validator.all(snapshot).stream().map(f -> f.diagnostic().code()).sorted().toList();
  }

  @Test
  void aSessionResolvesReferencesToItsProjectsOtherModels() throws Exception {
    var folder = project();
    var sessions = new ModelSessions(RUNTIME);
    List<String> opened;
    try (var session = sessions.open(folder)) {
      opened = session.state().findings().stream().map(f -> f.diagnostic().code()).toList();
      assertFalse(opened.contains("UNRESOLVED_MODEL_REFERENCE"), opened.toString());
    }
    // Without the project the same reference is unresolved: the attachment is what differs.
    var alone = sessions.inspect(folder).snapshot();
    assertTrue(codes(alone, new SnapshotValidator()).contains("UNRESOLVED_MODEL_REFERENCE"));
  }

  @Test
  void aFailedOpenReleasesNothingAndALockedModelIsRefused() throws Exception {
    var folder = project();
    var sessions = new ModelSessions(RUNTIME);
    try (var first = sessions.open(folder)) {
      assertThrows(ModelLockedException.class, () -> sessions.open(folder));
    }
    try (var again = sessions.open(folder)) {
      assertNotNull(again.state());
    }
  }

  /** A format that names itself, for telling catalogs apart. */
  record Named(String id) implements ModelFormat {
    public String label() {
      return id;
    }

    public String extension() {
      return id;
    }

    public boolean supports(ProfileEnvironment environment) {
      return true;
    }

    public boolean acceptsImport(Snapshot model, UUID target) {
      return false;
    }

    public Export export(Snapshot model) {
      return new Export(id, List.of());
    }

    public ImportPlan plan(
        Snapshot model, UUID targetId, byte[] bytes, String source, Supplier<UUID> ids) {
      throw new UnsupportedOperationException();
    }
  }

  @Test
  void twoRuntimesWithDifferentFormatsAndCapabilitiesWorkInOneJvm() throws Exception {
    var a =
        new ApplicationRuntime(
            Capabilities.none(), Layouts.standard(), FormatCatalog.of(new Named("a")));
    var b =
        new ApplicationRuntime(
            TestProfiles.services().capabilities(),
            Layouts.standard(),
            FormatCatalog.of(new Named("b"), new Named("c")));
    var env = TestProfiles.services();
    assertEquals(List.of("a"), a.formats().forModel(env).stream().map(ModelFormat::id).toList());
    assertEquals(
        List.of("b", "c"), b.formats().forModel(env).stream().map(ModelFormat::id).toList());
    var folder = project();
    try (var session = new ModelSessions(a).open(folder)) {
      assertNotNull(session.state());
    }
    try (var session = new ModelSessions(b).open(folder)) {
      assertNotNull(session.state());
    }
    assertThrows(
        IllegalArgumentException.class,
        () -> FormatCatalog.of(new Named("a"), new Named("a")),
        "format IDs are unique within a catalog");
  }
}
