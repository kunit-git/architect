package dev.architect.profile.uml;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.generic.Editor;
import dev.architect.commands.generic.MigrateRecords;
import dev.architect.commands.generic.ProfileMigration;
import dev.architect.model.Diagnostic;
import dev.architect.profiles.BundledReleases;
import dev.architect.profiles.Capabilities;
import dev.architect.profiles.ProfileManifest;
import dev.architect.profiles.ProfilePackage;
import dev.architect.profiles.Profiles;
import dev.architect.profiles.Repository;
import dev.architect.profiles.model.Snapshot;
import dev.architect.storage.GenericReader;
import dev.architect.storage.GenericStore;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The bundled package is frozen under its version, and every released version stays installed so
 * models pinned to it open. After changing the package, raise its version and run {@code ./mvnw
 * test -pl architect-profile-uml -Dtest=UmlReleasesTest -Darchitect.freezeBundled=true}.
 */
class UmlReleasesTest {
  private static final Path RELEASED =
      Path.of("src/main/resources/dev/architect/profile/uml/released");

  @Test
  void theCurrentPackageIsFrozenUnderItsOwnVersion() throws IOException {
    var current = UmlProfile.bundledPackage();
    if (Boolean.getBoolean("architect.freezeBundled")) BundledReleases.freeze(current, RELEASED);
    assertEquals(List.of(), BundledReleases.check(current, RELEASED));
    assertEquals(
        UmlProfile.VERSION, current.version(), "UmlProfile.VERSION must match packageVersion");
  }

  @Test
  void everyReleasedVersionIsInstalled() {
    var installed = UmlProfile.install(Capabilities.none());
    for (var p : UmlProfile.releasedPackages())
      assertTrue(installed.isBundled(p.digest()), p.key() + " " + p.digest());
  }

  @Test
  void aModelPinnedToAnOlderReleaseOpensOnlyWhileThatReleaseIsRetained(@TempDir Path temp)
      throws Exception {
    var current = UmlProfile.bundledPackage();
    var files = UmlProfile.sourceFiles();
    var manifest = new String(files.get(ProfileManifest.FILE), StandardCharsets.UTF_8);
    files.put(
        ProfileManifest.FILE,
        manifest
            .replace(
                "\"packageVersion\": \"" + current.version() + "\"",
                "\"packageVersion\": \"1.0.9\"")
            .getBytes(StandardCharsets.UTF_8));
    var older = ProfilePackage.of(files, true, "older").profilePackage();
    assertNotEquals(current.digest(), older.digest());
    var base = UmlProfile.install(Capabilities.none());
    var retaining = BundledReleases.withReleased(base, current, List.of(older));

    var env = Profiles.compile(older, Repository.empty(), retaining).environment();
    var model = temp.resolve("model");
    try (var store = GenericStore.create(model, Snapshot.create(UUID.randomUUID(), "Old", env))) {}

    var opened = GenericReader.load(model, retaining);
    assertEquals(List.of(), opened.diagnostics());
    assertEquals(older.digest(), opened.snapshot().binding().manifest().digest());
    assertEquals(current, Profiles.newestBundled(UmlProfile.ID, retaining).orElseThrow());

    var refused = GenericReader.load(model, base);
    assertNull(refused.snapshot());
    assertTrue(
        refused.diagnostics().stream()
            .map(Diagnostic::code)
            .anyMatch("UNKNOWN_BUNDLED_PACKAGE"::equals),
        refused.diagnostics().toString());
  }

  @Test
  void aModelPinnedToAnUnreleasedDevelopmentPackageIsMigratedToTheBundledRelease(@TempDir Path temp)
      throws Exception {
    var current = UmlProfile.bundledPackage();
    var files = UmlProfile.sourceFiles();
    var manifest = new String(files.get(ProfileManifest.FILE), StandardCharsets.UTF_8);
    files.put(
        ProfileManifest.FILE,
        manifest
            .replace(
                "\"packageVersion\": \"" + current.version() + "\"",
                "\"packageVersion\": \"1.0.0\"")
            .getBytes(StandardCharsets.UTF_8));
    var unreleased = ProfilePackage.of(files, true, "dev").profilePackage();
    var installed = UmlProfile.install(Capabilities.none());
    var devBuild = installed.withBundled(unreleased);
    var env = Profiles.compile(unreleased, Repository.empty(), devBuild).environment();
    var model = temp.resolve("model");
    try (var store = GenericStore.create(model, Snapshot.create(UUID.randomUUID(), "Dev", env))) {}

    var refused = GenericReader.load(model, installed);
    assertNull(refused.snapshot());
    assertTrue(
        refused.diagnostics().stream()
            .anyMatch(
                d ->
                    d.code().equals("UNKNOWN_BUNDLED_PACKAGE")
                        && d.message().contains("org.architect.uml@1.0.0")
                        && d.message().contains("migrate")),
        refused.diagnostics().toString());

    var legacy = GenericReader.loadLegacy(model, installed);
    assertNotNull(legacy.snapshot(), legacy.diagnostics().toString());
    assertEquals(
        List.of("LEGACY_BUNDLED_PACKAGE"),
        legacy.diagnostics().stream().map(Diagnostic::code).toList());
    var editor = new Editor(legacy.snapshot());
    var target = ProfileMigration.newerBundled(legacy.snapshot(), installed).orElseThrow();
    assertTrue(target.ok(), target.problems().toString());
    var plan =
        ProfileMigration.plan(editor, target.environment(), MigrateRecords.Mapping.NONE, installed);
    assertTrue(plan.ok(), plan.blocking().toString());
    ProfileMigration.apply(editor, plan);
    GenericStore.replace(model, editor.state().snapshot(), installed);

    var opened = GenericReader.load(model, installed);
    assertEquals(List.of(), opened.diagnostics());
    assertEquals(current.digest(), opened.snapshot().manifest().digest());
  }
}
