package dev.architect.desktop;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.generic.ProfileRuntime;
import dev.architect.diagrams.profile.Layouts;
import dev.architect.profile.uml.UmlProfile;
import dev.architect.profile.uml.UmlSamples;
import dev.architect.profiles.*;
import dev.architect.profiles.model.Snapshot;
import dev.architect.storage.GenericReader;
import dev.architect.storage.GenericStore;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Opening a model of an earlier profile version: a banner offers the newest bundled version and the
 * reviewed upgrade is one undoable edit; a model of an unreleased development version is migrated
 * (after review) before it opens.
 */
class ProfileUpgradeWindowTest {
  @TempDir Path temp;
  final ScriptedDialogs dialogs = new ScriptedDialogs();
  ProfileModelPanel panel;

  @AfterEach
  void tearDown() throws Exception {
    if (panel != null) Edt.run(() -> panel.workspace().close());
  }

  /** The current UML package relabelled as {@code version}. */
  static ProfilePackage relabelled(String version) {
    var current = UmlProfile.bundledPackage();
    var files = new TreeMap<String, byte[]>();
    for (var path : current.paths()) files.put(path, current.bytes(path).orElseThrow());
    files.put(
        ProfileManifest.FILE,
        new String(files.get(ProfileManifest.FILE), StandardCharsets.UTF_8)
            .replace(
                "\"packageVersion\": \"" + current.version() + "\"",
                "\"packageVersion\": \"" + version + "\"")
            .getBytes(StandardCharsets.UTF_8));
    return ProfilePackage.of(files, true, version).profilePackage();
  }

  /** A model pinned to {@code pinned}, written with capabilities that include it. */
  Path model(ProfilePackage pinned) throws Exception {
    var capabilities = UmlSamples.capabilities().withBundled(pinned);
    var env = Profiles.compile(pinned, Repository.empty(), capabilities).environment();
    var dir = temp.resolve("m");
    try (var store = GenericStore.create(dir, Snapshot.create(UUID.randomUUID(), "M", env))) {}
    return dir;
  }

  void window(Capabilities capabilities) throws Exception {
    var runtime =
        new ProfileRuntime(capabilities, Map.of(), UmlProfile.install(Layouts.standard()));
    Edt.run(
        () -> {
          panel =
              new ProfileModelPanel(
                  new ProfileModelWorkspace(runtime, -1), dialogs, UserSettings.inMemory());
          panel.projectsOnly = false;
        });
  }

  String pinned() {
    return panel.workspace().state().snapshot().manifest().digest();
  }

  @Test
  void aBannerOffersTheNewestBundledVersionAndTheUpgradeIsUndoable() throws Exception {
    var older = relabelled("1.0.9");
    var dir = model(older);
    window(
        BundledReleases.withReleased(
            UmlSamples.capabilities(), UmlProfile.bundledPackage(), List.of(older)));
    Edt.run(() -> assertTrue(panel.open(dir)));
    Edt.run(
        () ->
            assertTrue(
                panel
                    .bannerText()
                    .contains("1.0.9; version " + UmlProfile.VERSION + " is available"),
                panel.bannerText()));
    assertEquals(older.digest(), pinned());

    dialogs.then(1);
    Edt.run(() -> panel.reviewUpgrade());
    assertEquals("panel: Upgrade profile [Upgrade, Cancel]", dialogs.last());
    assertEquals(older.digest(), pinned(), "cancel changes nothing");

    dialogs.then(0);
    Edt.run(() -> panel.reviewUpgrade());
    assertEquals(UmlProfile.bundledPackage().digest(), pinned());
    Edt.run(() -> assertEquals("", panel.bannerText()));
    assertTrue(panel.workspace().session().isDirty(), "saved only when the user saves");
    Edt.run(() -> panel.workspace().session().undo());
    assertEquals(older.digest(), pinned(), "Undo reverts the upgrade");
  }

  @Test
  void aModelOfAnUnreleasedDevelopmentVersionIsMigratedBeforeItOpens() throws Exception {
    var dir = model(relabelled("1.0.0"));
    window(UmlSamples.capabilities());

    dialogs.then(1);
    Edt.run(() -> assertFalse(panel.open(dir)));
    assertEquals("panel: Migrate model [Migrate and open, Cancel]", dialogs.last());
    assertNull(
        GenericReader.load(dir, UmlSamples.capabilities()).snapshot(), "cancel leaves the folder");

    dialogs.then(0);
    Edt.run(() -> assertTrue(panel.open(dir)));
    assertEquals(UmlProfile.bundledPackage().digest(), pinned());
    assertFalse(panel.workspace().session().isDirty(), "the migration was saved");
    assertEquals(List.of(), GenericReader.load(dir, UmlSamples.capabilities()).diagnostics());
  }
}
