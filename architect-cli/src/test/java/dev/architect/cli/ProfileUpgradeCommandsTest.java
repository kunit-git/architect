package dev.architect.cli;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.json.JsonValue.JsonObject;
import dev.architect.model.json.StrictJson;
import dev.architect.profile.uml.UmlProfile;
import dev.architect.profiles.ProfileManifest;
import dev.architect.profiles.ProfilePackage;
import dev.architect.profiles.Profiles;
import dev.architect.profiles.Repository;
import dev.architect.profiles.model.Snapshot;
import dev.architect.storage.GenericReader;
import dev.architect.storage.GenericStore;
import dev.architect.testkit.DirectoryContents;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.TreeMap;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * {@code profile upgrade}: a model moves to a newer version of its profile from a profile library
 * folder or the bundled set, blocked (with nothing written) while records would become invalid and
 * applied with a mapping; a model of an unreleased bundled version is migrated to the release.
 */
class ProfileUpgradeCommandsTest {
  static final Path SERVICES =
      Path.of("..", "samples", "profiles", "services").toAbsolutePath().normalize();
  static final Path SAMPLE =
      Path.of("..", "samples", "services-landscape").toAbsolutePath().normalize();

  @TempDir Path temp;
  final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
  final PrintStream out = new PrintStream(bytes, true, StandardCharsets.UTF_8);

  int run(String... args) {
    bytes.reset();
    return Architect.run(args, out, out);
  }

  String output() {
    return bytes.toString(StandardCharsets.UTF_8);
  }

  Path model() throws IOException {
    var dir = temp.resolve("landscape");
    DirectoryContents.copy(SAMPLE, dir);
    return dir;
  }

  /** A library holding services {@code version} with {@code from} replaced by {@code to}. */
  Path library(String version, String path, String from, String to) throws IOException {
    var lib = temp.resolve("lib-" + version);
    var dir = lib.resolve("services");
    DirectoryContents.copy(SERVICES, dir);
    edit(
        dir.resolve(ProfileManifest.FILE),
        "\"packageVersion\": \"1.0.0\"",
        "\"packageVersion\": \"" + version + "\"");
    edit(dir.resolve(path), from, to);
    return lib;
  }

  static void edit(Path file, String from, String to) throws IOException {
    var text = Files.readString(file);
    assertTrue(text.contains(from), file + " has no " + from);
    Files.writeString(file, text.replace(from, to));
  }

  static String pinned(Path model) {
    return GenericReader.load(model, Installation.RUNTIME.capabilities())
        .snapshot()
        .manifest()
        .version()
        .toString();
  }

  @Test
  void anAdditiveVersionFromAProfileLibraryIsAdoptedWithoutANewModel() throws Exception {
    var model = model();
    var lib =
        library(
            "1.1.0",
            "stereotypes/service.json",
            "\"properties\": [\n",
            "\"properties\": [\n"
                + "    {\n"
                + "      \"key\": \"owner\",\n"
                + "      \"label\": \"Owner\",\n"
                + "      \"type\": \"text\"\n"
                + "    },\n");
    assertEquals(
        0,
        run("profile", "upgrade", model.toString(), "--repository", lib.toString(), "--dry-run"),
        output());
    assertTrue(
        output().contains("Upgrade com.example.services 1.0.0 → 1.1.0 (additive changes)"),
        output());
    assertTrue(
        output().contains("additive: added property com.example.services:Service.owner"), output());
    assertTrue(output().contains("Dry run: nothing was changed."), output());
    assertEquals("1.0.0", pinned(model));

    assertEquals(
        0, run("profile", "upgrade", model.toString(), "--repository", lib.toString()), output());
    assertTrue(output().contains("Saved:"), output());
    assertEquals("1.1.0", pinned(model));
    assertEquals(0, run("validate", model.toString()), output());
    assertEquals(0, run("check", model.toString()), output());

    assertEquals(
        0, run("profile", "upgrade", model.toString(), "--repository", lib.toString()), output());
    assertTrue(output().contains("already uses the newest"), output());
  }

  @Test
  void aBreakingVersionIsBlockedUntilAMappingAdaptsTheRecords() throws Exception {
    var model = model();
    // Version 2.0.0 renames the tier to layer everywhere: Service and ExternalService (which
    // redefines it), the rule and the notation that use it.
    var lib =
        library("2.0.0", "stereotypes/service.json", "\"key\": \"tier\"", "\"key\": \"layer\"");
    try (var files = Files.walk(lib)) {
      for (var f : files.filter(Files::isRegularFile).toList()) {
        var text = Files.readString(f);
        if (text.contains("tier")) Files.writeString(f, text.replace("tier", "layer"));
      }
    }
    assertEquals(
        1, run("profile", "upgrade", model.toString(), "--repository", lib.toString()), output());
    assertTrue(output().contains("Blocked:"), output());
    assertTrue(output().contains("UNKNOWN_PROPERTY"), output());
    assertTrue(output().contains("Nothing was changed."), output());
    assertEquals("1.0.0", pinned(model));

    var mapping = temp.resolve("mapping.json");
    Files.writeString(mapping, "{\"rename\": {}}");
    assertEquals(
        1,
        run(
            "profile",
            "upgrade",
            model.toString(),
            "--repository",
            lib.toString(),
            "--mapping",
            mapping.toString()));
    assertTrue(output().contains("Invalid mapping: mapping.rename is not one of"), output());
    assertEquals("1.0.0", pinned(model));

    Files.writeString(
        mapping,
        "{\"renameProperties\": {\"com.example.services:Service\": {\"tier\": \"layer\"}}}");
    assertEquals(
        0,
        run(
            "profile",
            "upgrade",
            model.toString(),
            "--repository",
            lib.toString(),
            "--mapping",
            mapping.toString(),
            "--json"),
        output());
    var report = (JsonObject) StrictJson.parse(output().getBytes(StandardCharsets.UTF_8));
    assertEquals(
        "breaking",
        ((dev.architect.model.json.JsonValue.JsonString) report.members().get("impact")).value());
    assertEquals(
        new dev.architect.model.json.JsonValue.JsonBoolean(true), report.members().get("applied"));
    assertEquals("2.0.0", pinned(model));
    assertEquals(0, run("validate", model.toString()), output());

    assertEquals(
        0,
        run(
            "profile",
            "upgrade",
            model.toString(),
            "--to",
            "2.0.0",
            "--repository",
            lib.toString()));
    assertTrue(output().contains("already uses"), output());
  }

  @Test
  void aModelOfAnUnreleasedBundledVersionIsMigratedToTheRelease() throws Exception {
    var current = UmlProfile.bundledPackage();
    var files = new TreeMap<String, byte[]>();
    for (var path : current.paths()) files.put(path, current.bytes(path).orElseThrow());
    files.put(
        ProfileManifest.FILE,
        new String(files.get(ProfileManifest.FILE), StandardCharsets.UTF_8)
            .replace(
                "\"packageVersion\": \"" + current.version() + "\"",
                "\"packageVersion\": \"1.0.0\"")
            .getBytes(StandardCharsets.UTF_8));
    var unreleased = ProfilePackage.of(files, true, "dev").profilePackage();
    var devBuild = Installation.RUNTIME.capabilities().withBundled(unreleased);
    var env = Profiles.compile(unreleased, Repository.empty(), devBuild).environment();
    var model = temp.resolve("dev");
    try (var store = GenericStore.create(model, Snapshot.create(UUID.randomUUID(), "Dev", env))) {}

    assertEquals(1, run("validate", model.toString()));
    assertTrue(output().contains("migrate the model"), output());

    assertEquals(0, run("profile", "upgrade", model.toString()), output());
    assertTrue(output().contains("read only to migrate"), output());
    assertTrue(output().contains("→ " + current.version()), output());
    assertEquals(0, run("validate", model.toString()), output());
    assertEquals(current.version().toString(), pinned(model));
  }

  @Test
  void aSysml13ModelIsMigratedToTheKermlBased200WithoutAMapping() throws Exception {
    var caps = Installation.RUNTIME.capabilities();
    var p130 =
        dev.architect.profile.sysml2.Sysml2Profile.releasedPackages().stream()
            .filter(p -> p.version().toString().equals("1.3.0"))
            .findFirst()
            .orElseThrow();
    var env = Profiles.compile(p130, Repository.empty(), caps).environment();
    var ids = dev.architect.testkit.Ids.seeded(9);
    var editor =
        new dev.architect.commands.generic.Editor(
            Snapshot.create(ids.get(), "Vehicle", env), ids, 100, java.util.Map.of());
    var root = editor.state().snapshot().modelId();
    var ns = dev.architect.profile.sysml2.Sysml2Profile.NS;
    editor.execute(
        new dev.architect.commands.generic.CreateItem(
            null,
            new dev.architect.model.generic.StereotypeId(ns, "PartDefinition"),
            root,
            null,
            java.util.Map.of(
                "name", new dev.architect.model.generic.Value.Text("Vehicle"),
                "documentation", new dev.architect.model.generic.Value.Text("A vehicle."))));
    var model = temp.resolve("vehicle");
    try (var store = GenericStore.create(model, editor.state().snapshot())) {}
    assertEquals("1.3.0", pinned(model));

    assertEquals(0, run("profile", "upgrade", model.toString()), output());
    assertTrue(
        output().contains("installed migration org.architect.sysml2 [1.0.0, 2.0.0)"), output());
    assertEquals(0, run("validate", model.toString()), output());
    assertEquals(dev.architect.profile.sysml2.Sysml2Profile.VERSION.toString(), pinned(model));
    var snapshot = GenericReader.load(model, caps).snapshot();
    assertEquals(
        "org.architect.kerml:RootNamespace",
        snapshot.item(snapshot.modelId()).orElseThrow().stereotype().toString());
    assertEquals(0, run("profile", "upgrade", model.toString()), output());
    assertTrue(output().contains("already"), output());
  }

  @Test
  void usageErrors() {
    assertEquals(2, run("profile", "upgrade"));
    assertEquals(2, run("profile", "upgrade", "a", "b"));
    assertEquals(2, run("profile", "upgrade", "a", "--to"));
    assertEquals(2, run("profile", "upgrade", "a", "--bogus"));
  }

  /**
   * A UML model adopts an extension of UML from its folder and drops it again by ID (PX1 of
   * FIX_ARCH.md).
   */
  @Test
  void aModelAdoptsAnExtensionOfItsProfileAndDropsIt() throws IOException {
    var model = temp.resolve("uml");
    assertEquals(0, run("init", model.toString(), "--name", "Shop"), output());
    var extension =
        Path.of("..", "samples", "profiles", "uml-services").toAbsolutePath().normalize();

    assertEquals(0, run("profile", "upgrade", model.toString(), "--to", extension.toString()));
    assertTrue(
        output().contains("Change profile org.architect.uml " + UmlProfile.VERSION), output());
    assertEquals(
        "com.example.umlservices",
        GenericReader.load(model, ModelCommands.RUNTIME.capabilities())
            .snapshot()
            .manifest()
            .profile()
            .value());

    assertEquals(
        0, run("profile", "upgrade", model.toString(), "--to", "org.architect.uml"), output());
    assertEquals(
        "org.architect.uml",
        GenericReader.load(model, ModelCommands.RUNTIME.capabilities())
            .snapshot()
            .manifest()
            .profile()
            .value());

    assertEquals(
        1, run("profile", "upgrade", model.toString(), "--to", SERVICES.toString()), output());
    assertTrue(output().contains("neither extends"), output());
  }

  /** An extension moves to a newer base, or is told what breaks (PX4 of FIX_ARCH.md). */
  @Test
  void rebaseMovesAnExtensionToANewBaseOrListsWhatBreaks() throws IOException {
    var umlServices =
        Path.of("..", "samples", "profiles", "uml-services").toAbsolutePath().normalize();
    assertEquals(
        0,
        run("profile", "rebase", umlServices.toString(), "--base", "org.architect.uml@1.2.0"),
        output());
    assertTrue(output().contains("already depends on org.architect.uml@1.2.0"), output());

    var plus = temp.resolve("plus");
    Files.createDirectories(plus.resolve("rules"));
    Files.writeString(
        plus.resolve(ProfileManifest.FILE),
        """
        {"id": "com.example.servicesplus", "label": "Services plus", "packageVersion": "1.0.0",
         "schemaVersion": 1, "license": "CC0-1.0", "description": "An extension of services.",
         "dependencies": [{"id": "com.example.services", "version": "1.0.0"}],
         "rootStereotype": "com.example.services:Landscape",
         "files": {"stereotypes": [], "diagrams": [], "rules": ["rules/email.json"],
                   "notation": [], "assets": [], "examples": []}}
        """);
    Files.writeString(
        plus.resolve("rules/email.json"),
        """
        {"code": "TEAM_EMAIL", "category": "semantic", "severity": "warning",
         "targets": ["com.example.services:Team"], "rule": {"present": {"prop": "email"}},
         "message": "the team has no e-mail"}
        """);
    var additive =
        library("1.1.0", "stereotypes/team.json", "\"label\": \"Team\"", "\"label\": \"Squad\"");
    var moved = temp.resolve("plus-1.1.0");
    assertEquals(
        0,
        run(
            "profile",
            "rebase",
            plus.toString(),
            "--base",
            "com.example.services@1.1.0",
            "--repository",
            additive.toString(),
            "--repository",
            SERVICES.getParent().toString(),
            "--output",
            moved.toString()),
        output());
    var manifest = Files.readString(moved.resolve(ProfileManifest.FILE));
    assertTrue(manifest.contains("\"packageVersion\": \"1.1.0\""), manifest);
    assertTrue(manifest.contains("\"version\": \"1.1.0\""), manifest);

    var lib = library("1.2.0", "stereotypes/team.json", "\"key\": \"email\"", "\"key\": \"mail\"");
    var output = temp.resolve("plus-rebased");
    assertEquals(
        1,
        run(
            "profile",
            "rebase",
            plus.toString(),
            "--base",
            "com.example.services@1.2.0",
            "--repository",
            lib.toString(),
            "--repository",
            SERVICES.getParent().toString(),
            "--output",
            output.toString()),
        output());
    assertTrue(output().contains("rules/email.json"), output());
    assertTrue(output().contains("com.example.services:Team.email"), output());
    assertFalse(Files.exists(output), "nothing is written");
  }
}
