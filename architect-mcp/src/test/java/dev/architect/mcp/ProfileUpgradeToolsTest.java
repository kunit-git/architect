package dev.architect.mcp;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.generic.Editor;
import dev.architect.commands.generic.ProfileRuntime;
import dev.architect.commands.generic.Session;
import dev.architect.diagrams.profile.Layouts;
import dev.architect.profile.uml.UmlProfile;
import dev.architect.profiles.*;
import dev.architect.profiles.model.Snapshot;
import dev.architect.storage.GenericStore;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * An agent upgrades a model pinned to an earlier bundled release: it plans (read-only) and applies
 * the upgrade as one undoable, unsaved transaction guarded like a change set.
 */
class ProfileUpgradeToolsTest {
  @TempDir Path temp;
  final AgentClient reader = new AgentClient("r", "Reader", AccessMode.READ_ONLY);
  final AgentClient writer = new AgentClient("w", "Writer", AccessMode.READ_WRITE);

  static Map<String, Object> args(Object... pairs) {
    var out = new LinkedHashMap<String, Object>();
    for (int i = 0; i < pairs.length; i += 2) out.put((String) pairs[i], pairs[i + 1]);
    return out;
  }

  /** The current UML package relabelled as an earlier release, 1.0.9. */
  static ProfilePackage older() {
    var current = UmlProfile.bundledPackage();
    var files = new TreeMap<String, byte[]>();
    for (var path : current.paths()) files.put(path, current.bytes(path).orElseThrow());
    files.put(
        ProfileManifest.FILE,
        new String(files.get(ProfileManifest.FILE), StandardCharsets.UTF_8)
            .replace(
                "\"packageVersion\": \"" + current.version() + "\"",
                "\"packageVersion\": \"1.0.9\"")
            .getBytes(StandardCharsets.UTF_8));
    return ProfilePackage.of(files, true, "older").profilePackage();
  }

  @Test
  @SuppressWarnings("unchecked")
  void anAgentPlansAndAppliesAnUpgradeToTheNewestBundledRelease() throws Exception {
    var older = older();
    var capabilities =
        BundledReleases.withReleased(
            UmlProfile.install(Capabilities.none()), UmlProfile.bundledPackage(), List.of(older));
    var runtime =
        new ProfileRuntime(capabilities, Map.of(), UmlProfile.install(Layouts.standard()));
    var env = Profiles.compile(older, Repository.empty(), capabilities).environment();
    var dir = temp.resolve("m");
    try (var store = GenericStore.create(dir, Snapshot.create(UUID.randomUUID(), "M", env))) {}

    try (var session =
        Session.open(dir, capabilities, Map.of(), UUID::randomUUID, Editor.DEFAULT_HISTORY_LIMIT)) {
      var tools =
          new ProfileTools(
              ProfileSource.live(session, "desktop-session"),
              AccessMode.READ_WRITE,
              new ActivityLog(),
              runtime);
      assertTrue(
          tools.specs(AccessMode.READ_ONLY).stream()
              .anyMatch(s -> s.id().equals("plan_profile_upgrade")));
      assertTrue(
          tools.specs(AccessMode.READ_ONLY).stream()
              .noneMatch(s -> s.id().equals("apply_profile_upgrade")));

      var plan = tools.call(reader, "plan_profile_upgrade", Map.of());
      assertEquals("1.0.9", ((Map<String, Object>) plan.get("from")).get("version"));
      assertEquals(
          UmlProfile.VERSION.toString(), ((Map<String, Object>) plan.get("to")).get("version"));
      assertEquals(true, plan.get("ok"));
      assertEquals("presentation", plan.get("impact"));
      assertEquals(0L, session.state().revision(), "planning changes nothing");

      var bad =
          assertThrows(
              ToolError.class,
              () ->
                  tools.call(
                      reader, "plan_profile_upgrade", args("mapping", Map.of("x", Map.of()))));
      assertEquals("INVALID_ARGUMENT", bad.code());
      var denied =
          assertThrows(
              ToolError.class, () -> tools.call(reader, "apply_profile_upgrade", Map.of()));
      assertEquals("ACCESS_DENIED", denied.code());

      var request =
          args(
              "expectedSessionId",
              session.state().sessionId().toString(),
              "expectedRevision",
              0L,
              "idempotencyKey",
              "up-1");
      var stale = new LinkedHashMap<>(request);
      stale.put("expectedRevision", 5L);
      stale.put("idempotencyKey", "up-0");
      assertEquals(
          "STALE_REVISION",
          assertThrows(ToolError.class, () -> tools.call(writer, "apply_profile_upgrade", stale))
              .code());

      var applied = tools.call(writer, "apply_profile_upgrade", request);
      assertEquals("applied", applied.get("outcome"));
      assertEquals(true, applied.get("dirty"));
      assertEquals(
          UmlProfile.bundledPackage().digest(), session.state().snapshot().manifest().digest());
      assertEquals(
          applied,
          tools.call(writer, "apply_profile_upgrade", request).entrySet().stream()
              .filter(e -> !e.getKey().equals("replayed") && !e.getKey().equals("operationStatus"))
              .collect(LinkedHashMap::new, (m, e) -> m.put(e.getKey(), e.getValue()), Map::putAll),
          "a retry with the same key replays the result");

      var current =
          assertThrows(ToolError.class, () -> tools.call(reader, "plan_profile_upgrade", Map.of()));
      assertEquals("UP_TO_DATE", current.code(), current.getMessage());
    }
  }

  @Test
  @SuppressWarnings("unchecked")
  void aModelOfAProjectUpgradesToTheProjectLibrary() throws Exception {
    var source = temp.resolve("outside/landscape");
    try (var store = GenericStore.create(source, dev.architect.testkit.ServicesModel.build())) {}
    var project = dev.architect.project.Project.create(temp.resolve("p"), "P");
    var imported = project.importModel(source, Capabilities.none());
    var library =
        dev.architect.testkit.TestProfiles.services(
            files -> {
              files.put(
                  ProfileManifest.FILE,
                  files
                      .get(ProfileManifest.FILE)
                      .replace("\"packageVersion\": \"1.0.0\"", "\"packageVersion\": \"1.2.0\""));
              return files;
            },
            Capabilities.none());
    imported.project().addProfile(library.packages().getFirst());
    var folder = imported.project().folder(imported.model());
    try (var session = Session.open(folder)) {
      var tools =
          new ProfileTools(
              ProfileSource.live(session, "standalone-session"),
              AccessMode.READ_WRITE,
              new ActivityLog(),
              ProfileRuntime.standard());
      var plan = tools.call(reader, "plan_profile_upgrade", Map.of());
      assertEquals("1.2.0", ((Map<String, Object>) plan.get("to")).get("version"));
      assertEquals(true, plan.get("ok"));
    }
  }

  /** A model of an extension of UML drops it by naming UML (PX1 of FIX_ARCH.md). */
  @Test
  @SuppressWarnings("unchecked")
  void anAgentChangesAModelToTheProfileItsProfileExtends() throws Exception {
    var capabilities = UmlProfile.install(Capabilities.none());
    var runtime =
        new ProfileRuntime(capabilities, Map.of(), UmlProfile.install(Layouts.standard()));
    var extension = temp.resolve("uml-services");
    dev.architect.testkit.DirectoryContents.copy(
        Path.of("..", "samples", "profiles", "uml-services").toAbsolutePath().normalize(),
        extension);
    var manifest = extension.resolve(ProfileManifest.FILE);
    java.nio.file.Files.writeString(
        manifest,
        java.nio.file.Files.readString(manifest)
            .replaceFirst(
                "(\"id\": \"org.architect.uml\",\\s*\"version\": )\"[0-9.]+\"",
                "$1\"" + UmlProfile.VERSION + "\""));
    var loaded = Profiles.load(extension, List.of(), capabilities);
    assertTrue(loaded.ok(), loaded.problems().toString());
    var dir = temp.resolve("model");
    try (var store =
        GenericStore.create(dir, Snapshot.create(UUID.randomUUID(), "M", loaded.environment()))) {}
    try (var session =
        Session.open(dir, capabilities, Map.of(), UUID::randomUUID, Editor.DEFAULT_HISTORY_LIMIT)) {
      var tools =
          new ProfileTools(
              ProfileSource.live(session, "desktop-session"),
              AccessMode.READ_WRITE,
              new ActivityLog(),
              runtime);
      var plan = tools.call(reader, "plan_profile_upgrade", Map.of("profile", "org.architect.uml"));
      assertEquals(true, plan.get("ok"), plan.toString());
      var applied =
          tools.call(
              writer,
              "apply_profile_upgrade",
              args(
                  "profile",
                  "org.architect.uml",
                  "expectedSessionId",
                  session.state().sessionId().toString(),
                  "expectedRevision",
                  0L,
                  "idempotencyKey",
                  "drop-1"));
      assertEquals("applied", applied.get("outcome"));
      assertEquals(UmlProfile.ID, session.state().snapshot().manifest().profile());
      var invalid =
          assertThrows(
              ToolError.class,
              () -> tools.call(reader, "plan_profile_upgrade", Map.of("profile", "../x")));
      assertEquals("INVALID_ARGUMENT", invalid.code());
    }
  }
}
