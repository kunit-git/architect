package dev.architect.profiles;

import static dev.architect.profiles.Fixtures.*;
import static org.junit.jupiter.api.Assertions.*;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Profile packages are data (docs/profile-definition.md): enumerated files with safe paths and
 * bounded sizes, static assets only, and a content digest over a canonical index that does not
 * depend on where the files were read from.
 */
class PackageTest {
  @TempDir Path dir;

  @Test
  void packagesOwnTheirBytesAndKeepTheirLockedContent() {
    var files = new Pkg("com.example.test").model().bytes();
    var loaded = ProfilePackage.of(files, false, "test");
    assertTrue(loaded.ok());
    var pkg = loaded.profilePackage();
    var original = new TreeMap<String, byte[]>();
    files.forEach((path, bytes) -> original.put(path, bytes.clone()));
    var index = pkg.index();
    var lock = Resolver.resolve(pkg, Repository.empty()).lock();
    files.values().forEach(bytes -> Arrays.fill(bytes, (byte) 'x'));
    files.clear();
    for (var path : pkg.paths()) {
      assertArrayEquals(original.get(path), pkg.bytes(path).orElseThrow());
      Arrays.fill(pkg.bytes(path).orElseThrow(), (byte) 'y');
      assertArrayEquals(original.get(path), pkg.bytes(path).orElseThrow());
    }
    assertEquals(index, pkg.index());
    assertTrue(Resolver.verify(lock, Repository.of(List.of(pkg))).ok());
    assertTrue(compile(pkg).ok());
  }

  private void write(Path root, Map<String, byte[]> files) throws Exception {
    for (var e : files.entrySet()) {
      var target = root.resolve(e.getKey());
      Files.createDirectories(target.getParent());
      Files.write(target, e.getValue());
    }
  }

  @Test
  void theDigestCoversTheListedFilesWhereverTheyAreReadFrom() throws Exception {
    var files = new Pkg("com.example.test").model().bytes();
    write(dir, files);
    Files.writeString(dir.resolve(".DS_Store"), "ignored");
    Files.createDirectories(dir.resolve(".git"));
    Files.writeString(dir.resolve(".git/HEAD"), "ignored");
    var fromDisk = ProfilePackage.read(dir);
    assertEquals(List.of(), fromDisk.problems());
    var inMemory = ProfilePackage.of(files, false, "test");
    assertEquals(inMemory.profilePackage().digest(), fromDisk.profilePackage().digest());
    assertEquals(
        Set.of("profile.json", "stereotypes/model.json"), fromDisk.profilePackage().paths());

    Files.writeString(dir.resolve("stereotypes/stray.json"), "{}\n");
    var withStray = ProfilePackage.read(dir);
    assertEquals(
        List.of("UNLISTED_FILE com.example.test@1.0.0/stereotypes/stray.json"),
        codes(withStray.problems()));
    assertEquals(
        fromDisk.profilePackage().digest(),
        withStray.profilePackage().digest(),
        "unlisted files are not content");
  }

  @Test
  void manifestPathsAreSafeAndListedFilesExist() {
    var files = new TreeMap<>(new Pkg("com.example.test").model().bytes());
    var manifest = new String(files.get("profile.json"), StandardCharsets.UTF_8);
    files.put(
        "profile.json",
        manifest
            .replace(
                "\"stereotypes/model.json\"",
                "\"stereotypes/model.json\", \"../outside.json\", \"/abs.json\", \"stereotypes/MODEL.json\", \"stereotypes/gone.json\"")
            .getBytes(StandardCharsets.UTF_8));
    files.put("stereotypes/MODEL.json", "{}".getBytes(StandardCharsets.UTF_8));
    var loaded = ProfilePackage.of(files, false, "test");
    assertNull(loaded.profilePackage());
    assertEquals(
        List.of(
            "MISSING_FILE com.example.test@1.0.0/stereotypes/gone.json",
            "PATH_CASE_COLLISION com.example.test@1.0.0/profile.json#/files",
            "UNSAFE_PATH com.example.test@1.0.0/profile.json#/files",
            "UNSAFE_PATH com.example.test@1.0.0/profile.json#/files"),
        errors(loaded.problems()).stream().sorted().toList());
  }

  @Test
  void symbolicLinksAreRefusedNotFollowed() throws Exception {
    write(dir, new Pkg("com.example.test").model().bytes());
    var outside =
        Files.writeString(dir.getParent().resolve("secret-" + UUID.randomUUID() + ".json"), "{}");
    try {
      Files.createSymbolicLink(dir.resolve("stereotypes/link.json"), outside);
      assertEquals(
          List.of(
              "UNSAFE_PATH test/stereotypes/link.json"
                  .replace("test", dir.getFileName().toString())),
          errors(ProfilePackage.read(dir).problems()));
    } finally {
      Files.deleteIfExists(outside);
    }
  }

  @Test
  void assetsAreStaticImages() {
    var svg = "<svg xmlns=\"http://www.w3.org/2000/svg\"><rect width=\"4\" height=\"4\"/></svg>\n";
    assertTrue(
        ProfilePackage.of(
                new Pkg("com.example.test")
                    .model()
                    .asset("assets/ok.svg", svg.getBytes(StandardCharsets.UTF_8))
                    .bytes(),
                false,
                "t")
            .ok());
    for (var bad :
        List.of(
            "<svg><script>alert(1)</script></svg>",
            "<svg onload=\"x()\"></svg>",
            "<svg><image href=\"https://example.com/x.png\"/></svg>",
            "<svg><rect style=\"fill:url(http://x/y)\"/></svg>",
            "<!DOCTYPE svg [<!ENTITY x \"y\">]><svg></svg>",
            "<svg><foreignObject/></svg>")) {
      var loaded =
          ProfilePackage.of(
              new Pkg("com.example.test")
                  .model()
                  .asset("assets/bad.svg", bad.getBytes(StandardCharsets.UTF_8))
                  .bytes(),
              false,
              "t");
      assertEquals(
          List.of("UNSAFE_ASSET com.example.test@1.0.0/assets/bad.svg"),
          errors(loaded.problems()),
          bad);
    }
    var notPng =
        ProfilePackage.of(
            new Pkg("com.example.test").model().asset("assets/x.png", new byte[] {1, 2, 3}).bytes(),
            false,
            "t");
    assertEquals(
        List.of("INVALID_ASSET com.example.test@1.0.0/assets/x.png"), errors(notPng.problems()));
    var script =
        ProfilePackage.of(
            new Pkg("com.example.test").model().asset("assets/x.js", new byte[] {1}).bytes(),
            false,
            "t");
    assertEquals(
        List.of("INVALID_ASSET com.example.test@1.0.0/assets/x.js"), errors(script.problems()));
  }

  @Test
  void malformedAndNonCanonicalDefinitionsAreReported() {
    var files = new TreeMap<>(new Pkg("com.example.test").model().bytes());
    files.put(
        "stereotypes/model.json",
        "{\"id\": \"Model\", \"label\": \"Model\"}".getBytes(StandardCharsets.UTF_8));
    var loaded = ProfilePackage.of(files, false, "t");
    assertTrue(loaded.ok());
    assertEquals(
        List.of("NON_CANONICAL com.example.test@1.0.0/stereotypes/model.json"),
        codes(loaded.problems()));

    files.put("stereotypes/model.json", "{\"id\": \"Model\",, }".getBytes(StandardCharsets.UTF_8));
    var broken = ProfilePackage.of(files, false, "t");
    assertEquals(
        List.of("INVALID_JSON com.example.test@1.0.0/stereotypes/model.json"),
        errors(broken.problems()));
    assertTrue(broken.problems().getFirst().message().contains("line 1"));

    var manifest =
        new String(files.get("profile.json"), StandardCharsets.UTF_8)
            .replace("\"schemaVersion\": 1", "\"schemaVersion\": 2");
    files.put("profile.json", manifest.getBytes(StandardCharsets.UTF_8));
    assertEquals(
        List.of("UNSUPPORTED_SCHEMA_VERSION com.example.test@1.0.0/profile.json#/schemaVersion"),
        errors(ProfilePackage.of(files, false, "t").problems()).stream()
            .filter(c -> c.startsWith("UNSUPPORTED"))
            .toList());
    assertEquals(
        List.of("MISSING_FILE t/profile.json"),
        errors(ProfilePackage.of(Map.of(), false, "t").problems()));
  }

  @Test
  void aRepositoryScanRefusesTwoDifferentPackagesWithOneVersion() throws Exception {
    write(dir.resolve("a"), new Pkg("com.example.test").model().bytes());
    write(
        dir.resolve("b"),
        new Pkg("com.example.test")
            .model()
            .file("stereotypes/x.json", "{'id': 'X', 'label': 'X'}")
            .bytes());
    write(dir.resolve("c"), new Pkg("com.example.other").model().bytes());
    var scan = Repository.scan(List.of(dir));
    assertEquals(List.of("DUPLICATE_PACKAGE com.example.test@1.0.0"), errors(scan.problems()));
    assertEquals(2, scan.repository().all().size());
    assertEquals(
        List.of("MISSING_PACKAGE " + dir.resolve("none")),
        errors(Repository.scan(List.of(dir.resolve("none"))).problems()));
  }
}
