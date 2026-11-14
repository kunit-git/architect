package dev.architect.profile.uml;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.profiles.PackageArchive;
import dev.architect.profiles.ProfileManifest;
import dev.architect.profiles.ProfilePackage;
import dev.architect.storage.GenericReader;
import dev.architect.storage.GenericStore;
import dev.architect.storage.ModelLayout;
import dev.architect.testkit.DirectoryContents;
import dev.architect.validation.SnapshotValidator;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The committed format-2 UML assets, the release sample {@code samples/shop} and the golden files
 * {@code golden-v2/orders} (first produced from the format-1 fixtures by a development converter in
 * milestone 4a), load offline through the bundled-package check without storage diagnostics or
 * blocking findings, and are exactly what the format-2 writer writes for their content.
 *
 * <p>Both pin a copy of the bundled package by digest, so every change to the package changes them.
 * Run with {@code -Darchitect.updateFixtures=true} to replace their package copy and digests with
 * the bundled package, give items the defaults of required properties the package added, and
 * rewrite them canonically; review the diff.
 */
class UmlSamplesTest {
  static Path sample() {
    return Path.of("..", "samples", "shop").toAbsolutePath().normalize();
  }

  static Path golden() {
    return Path.of("src", "test", "resources", "golden-v2", "orders").toAbsolutePath();
  }

  @Test
  void theShopSampleLoadsCleanlyAndIsCanonical(@TempDir Path temp) throws Exception {
    check(sample(), temp.resolve("shop"));
  }

  @Test
  void theOrdersGoldenFilesLoadCleanlyAndAreCanonical(@TempDir Path temp) throws Exception {
    check(golden(), temp.resolve("orders"));
  }

  @Test
  void theShippedArchiveIsThePackageFolderAndModelsCopyItAsIs(@TempDir Path temp) throws Exception {
    var bundled = UmlProfile.bundledPackage();
    byte[] shipped;
    try (var in = UmlProfile.class.getResourceAsStream("/dev/architect/profile/uml/package.zip")) {
      assertNotNull(in, "the build packs the package folder");
      shipped = in.readAllBytes();
    }
    assertEquals(
        ProfilePackage.of(UmlProfile.sourceFiles(), true, "folder").profilePackage().digest(),
        bundled.digest(),
        "the archive is packed from the current folder");
    var model = temp.resolve("model");
    try (var store =
        GenericStore.create(
            model, GenericReader.load(sample(), UmlSamples.capabilities()).snapshot())) {}
    var hex = bundled.digest().substring("sha256:".length());
    try (var copies = Files.list(model.resolve("profiles/packages"))) {
      assertEquals(
          List.of(hex + PackageArchive.EXTENSION),
          copies.map(p -> p.getFileName().toString()).toList());
    }
    assertArrayEquals(
        shipped, Files.readAllBytes(model.resolve("profiles/packages/" + hex + ".zip")));
  }

  @Test
  void aBundledPackageStoredAsAFolderStillLoadsAndIsArchivedOnRewrite(@TempDir Path temp)
      throws Exception {
    var model = temp.resolve("model");
    DirectoryContents.copy(sample(), model);
    var hex = UmlProfile.bundledPackage().digest().substring("sha256:".length());
    var packages = model.resolve("profiles/packages");
    Files.delete(packages.resolve(hex + PackageArchive.EXTENSION));
    for (var file : UmlProfile.sourceFiles().entrySet()) {
      var path = packages.resolve(hex).resolve(file.getKey());
      Files.createDirectories(path.getParent());
      Files.write(path, file.getValue());
    }
    var load = GenericReader.load(model, UmlSamples.capabilities());
    assertEquals(List.of(), load.diagnostics());
    GenericStore.replace(model, load.snapshot(), UmlSamples.capabilities());
    try (var copies = Files.list(packages)) {
      assertEquals(
          List.of(hex + PackageArchive.EXTENSION),
          copies.map(p -> p.getFileName().toString()).toList());
    }
    assertEquals(List.of(), GenericReader.load(model, UmlSamples.capabilities()).diagnostics());
  }

  private static void check(Path committed, Path rewritten) throws Exception {
    if (Boolean.getBoolean("architect.updateFixtures")) rebundle(committed);
    var load = GenericReader.load(committed, UmlSamples.capabilities());
    assertEquals(List.of(), load.diagnostics());
    var snapshot = load.snapshot();
    var findings = new SnapshotValidator(UmlSamples.capabilities().checks()).all(snapshot);
    assertEquals(List.of(), findings.stream().filter(f -> f.blocking()).toList());
    try (var store = GenericStore.create(rewritten, snapshot)) {}
    var actual = DirectoryContents.read(rewritten);
    actual.keySet().removeIf(p -> p.startsWith(ModelLayout.LOCAL));
    var expected = DirectoryContents.read(committed);
    assertEquals(expected.keySet(), actual.keySet());
    for (var path : expected.keySet())
      assertEquals(
          new String(expected.get(path), StandardCharsets.UTF_8),
          new String(actual.get(path), StandardCharsets.UTF_8),
          path);
  }

  /**
   * Replaces the model's copy of the UML package, and the digest pinning it, with the bundled one.
   */
  private static void rebundle(Path model) throws Exception {
    var bundled = UmlProfile.bundledPackage();
    var packages = model.resolve("profiles").resolve("packages");
    String old = null;
    try (var copies = Files.list(packages)) {
      for (var copy : copies.toList()) {
        old = "sha256:" + copy.getFileName().toString().replace(PackageArchive.EXTENSION, "");
        try (var walk = Files.walk(copy)) {
          for (var p : walk.sorted(java.util.Comparator.reverseOrder()).toList()) Files.delete(p);
        }
      }
    }
    Files.write(
        packages.resolve(bundled.digest().substring("sha256:".length()) + PackageArchive.EXTENSION),
        PackageArchive.write(bundled));
    for (var file :
        List.of(model.resolve("architect-model.json"), model.resolve("profiles/lock.json")))
      Files.writeString(
          file,
          Files.readString(file, StandardCharsets.UTF_8)
              .replace(old, bundled.digest())
              // The fixtures lock only the UML package, so every version is its version.
              .replaceAll("\"version\": \"[^\"]+\"", "\"version\": \"" + bundled.version() + "\""),
          StandardCharsets.UTF_8);
    // The lock lists the capabilities the package declares, by ID.
    var capabilities = new StringBuilder("\"capabilities\": [");
    var declared =
        bundled.manifest().capabilities().stream()
            .sorted(java.util.Comparator.comparing(ProfileManifest.CapabilityRef::id))
            .toList();
    for (int i = 0; i < declared.size(); i++)
      capabilities
          .append(i == 0 ? "\n" : ",\n")
          .append("    {\n      \"id\": \"")
          .append(declared.get(i).id())
          .append("\",\n      \"version\": ")
          .append(declared.get(i).version())
          .append("\n    }");
    capabilities.append("\n  ]");
    var lock = model.resolve("profiles/lock.json");
    Files.writeString(
        lock,
        Files.readString(lock, StandardCharsets.UTF_8)
            .replaceFirst("(?s)\"capabilities\": \\[.*?\\n  \\]", capabilities.toString()),
        StandardCharsets.UTF_8);
    var snapshot = GenericReader.load(model, UmlSamples.capabilities()).snapshot();
    var env = snapshot.environment();
    var edit = snapshot.edit();
    for (var item : snapshot.items()) {
      var filled = item;
      for (var p : env.properties(item.stereotype()))
        if (p.lower() > 0
            && !p.derived()
            && p.defaultValue() != null
            && item.get(p.key()).isEmpty()) filled = filled.with(p.key(), p.defaultValue());
      if (filled != item) edit.put(filled);
    }
    var rewritten = Files.createTempDirectory("architect-uml-fixture-").resolve("model");
    try (var store = GenericStore.create(rewritten, edit.build())) {}
    for (var top : List.of("elements", "diagrams", "profiles")) {
      try (var walk = Files.walk(model.resolve(top))) {
        for (var p : walk.sorted(java.util.Comparator.reverseOrder()).toList()) Files.delete(p);
      }
      try (var walk = Files.walk(rewritten.resolve(top))) {
        for (var p : walk.toList()) {
          var copy = model.resolve(rewritten.relativize(p).toString());
          if (Files.isDirectory(p)) Files.createDirectories(copy);
          else Files.copy(p, copy);
        }
      }
    }
  }
}
