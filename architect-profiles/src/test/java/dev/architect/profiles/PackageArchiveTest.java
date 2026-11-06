package dev.architect.profiles;

import static dev.architect.profiles.Fixtures.*;
import static org.junit.jupiter.api.Assertions.*;

import java.io.ByteArrayOutputStream;
import java.nio.file.*;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * A bundled package travels as one canonical archive (docs/format-v2.md §1): the same package
 * always packs to the same bytes, reads back to the same digest, and an archive is held to the
 * limits of a package folder.
 */
class PackageArchiveTest {
  @TempDir Path dir;

  private static ProfilePackage pkg() {
    return ProfilePackage.of(new Pkg("com.example.test").model().bytes(), false, "test")
        .profilePackage();
  }

  private static byte[] zip(Map<String, byte[]> entries) throws Exception {
    var out = new ByteArrayOutputStream();
    try (var zip = new ZipOutputStream(out)) {
      for (var e : entries.entrySet()) {
        zip.putNextEntry(new ZipEntry(e.getKey()));
        zip.write(e.getValue());
        zip.closeEntry();
      }
    }
    return out.toByteArray();
  }

  @Test
  void anArchiveReadsBackToTheSamePackageAndIsCanonical() throws Exception {
    var p = pkg();
    var bytes = PackageArchive.write(p);
    assertArrayEquals(bytes, PackageArchive.write(pkg()), "packing is deterministic");
    var loaded = PackageArchive.read(bytes, false, "test.zip");
    assertEquals(List.of(), loaded.problems());
    assertEquals(p.digest(), loaded.profilePackage().digest());
    assertEquals(p.paths(), loaded.profilePackage().paths());

    var files = new TreeMap<String, byte[]>();
    for (var path : p.paths()) files.put(path, p.bytes(path).orElseThrow());
    files.put(".hidden/x", new byte[] {1});
    var deflated = PackageArchive.read(zip(files), false, "other.zip");
    assertTrue(deflated.ok(), deflated.problems().toString());
    assertEquals(p.digest(), deflated.profilePackage().digest(), "identity is the content");
  }

  @Test
  void anArchiveHasTheSameBytesInEveryTimeZoneAndNoExtraFields() throws Exception {
    var original = TimeZone.getDefault();
    try {
      TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
      var utc = PackageArchive.write(pkg());
      TimeZone.setDefault(TimeZone.getTimeZone("Asia/Tokyo"));
      assertArrayEquals(utc, PackageArchive.write(pkg()), "the default time zone leaks in");
      try (var zip = new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(utc))) {
        for (var e = zip.getNextEntry(); e != null; e = zip.getNextEntry())
          assertNull(e.getExtra(), e.getName() + " has an extra field");
      }
    } finally {
      TimeZone.setDefault(original);
    }
  }

  @Test
  void theBuildStepPacksAFolderAndRefusesABrokenOne() throws Exception {
    var files = new Pkg("org.architect.test").model().bytes();
    for (var e : files.entrySet()) {
      var target = dir.resolve("package").resolve(e.getKey());
      Files.createDirectories(target.getParent());
      Files.write(target, e.getValue());
    }
    var archive = dir.resolve("out/package.zip");
    PackageArchive.main(new String[] {dir.resolve("package").toString(), archive.toString()});
    var loaded = PackageArchive.read(Files.readAllBytes(archive), true, "package.zip");
    assertTrue(loaded.ok(), loaded.problems().toString());
    assertEquals(
        ProfilePackage.of(files, true, "x").profilePackage().digest(),
        loaded.profilePackage().digest());

    Files.delete(dir.resolve("package").resolve(ProfileManifest.FILE));
    assertThrows(
        IllegalStateException.class,
        () ->
            PackageArchive.main(
                new String[] {dir.resolve("package").toString(), archive.toString()}));
  }

  @Test
  void malformedAndOversizedArchivesAreRefused() throws Exception {
    assertFalse(PackageArchive.read("not a zip".getBytes(), false, "bad.zip").ok());

    // ZipOutputStream refuses duplicate names, so rename the second entry in the bytes.
    var manifest = new Pkg("com.example.test").model().bytes().get(ProfileManifest.FILE);
    var twice =
        new String(
                zip(new TreeMap<>(Map.of("profile.json", manifest, "profile.jsoX", manifest))),
                java.nio.charset.StandardCharsets.ISO_8859_1)
            .replace("profile.jsoX", "profile.json")
            .getBytes(java.nio.charset.StandardCharsets.ISO_8859_1);
    assertEquals(
        List.of("DUPLICATE_FILE dup.zip/profile.json"),
        codes(PackageArchive.read(twice, false, "dup.zip").problems()));

    var big = new byte[(int) ProfilePackage.MAX_FILE_BYTES + 1];
    var tooLarge = PackageArchive.read(zip(Map.of("assets/big.svg", big)), false, "big.zip");
    assertFalse(tooLarge.ok());
    assertEquals(List.of("FILE_TOO_LARGE big.zip/assets/big.svg"), codes(tooLarge.problems()));

    var reserved = PackageArchive.read(PackageArchive.write(pkgIn("org.architect.x")), false, "r");
    assertTrue(
        codes(reserved.problems()).stream().anyMatch(c -> c.startsWith("RESERVED_NAMESPACE")),
        "only bundled archives may use the reserved namespace");
  }

  private static ProfilePackage pkgIn(String id) {
    return ProfilePackage.of(new Pkg(id).model().bytes(), true, "test").profilePackage();
  }
}
