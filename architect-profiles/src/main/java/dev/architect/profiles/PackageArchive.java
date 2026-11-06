package dev.architect.profiles;

import dev.architect.model.Diagnostic;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.*;
import java.time.LocalDateTime;
import java.util.*;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * A profile package as one ZIP archive: how Architect ships its bundled packages and how a model
 * stores its copy of them (docs/format-v2.md §1). The archive is canonical, so the same package
 * always has the same bytes on every platform: one stored (uncompressed) entry per package file,
 * sorted by path, with a fixed timestamp and no directory entries or extra fields. Its identity is
 * still the package {@linkplain ProfilePackage#digest() digest} of the files inside, never the
 * archive bytes.
 *
 * <p>Reading applies the limits of {@link ProfilePackage#read} before anything is interpreted;
 * entry names are only keys of the package's file map and are never used as file system paths.
 */
public final class PackageArchive {
  public static final String EXTENSION = ".zip";

  /** The archive limit: every package file at its limit plus generous per-entry ZIP headers. */
  public static final long MAX_ARCHIVE_BYTES =
      ProfilePackage.MAX_PACKAGE_BYTES + ProfilePackage.MAX_FILES * 1024L;

  /**
   * Not 1980-01-01 00:00:00: its DOS encoding is the JDK's "before 1980" marker, for which {@link
   * ZipEntry} adds an extended-timestamp extra field computed in the default time zone, so the
   * bytes would differ between machines.
   */
  private static final LocalDateTime TIME = LocalDateTime.of(1980, 1, 1, 0, 0, 2);

  private PackageArchive() {}

  /** The canonical archive of {@code p}. */
  public static byte[] write(ProfilePackage p) {
    var out = new ByteArrayOutputStream();
    try (var zip = new ZipOutputStream(out)) {
      for (var path : p.paths()) {
        var bytes = p.bytes(path).orElseThrow();
        var crc = new CRC32();
        crc.update(bytes);
        var entry = new ZipEntry(path);
        entry.setMethod(ZipEntry.STORED);
        entry.setSize(bytes.length);
        entry.setCompressedSize(bytes.length);
        entry.setCrc(crc.getValue());
        entry.setTimeLocal(TIME);
        zip.putNextEntry(entry);
        zip.write(bytes);
        zip.closeEntry();
      }
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    return out.toByteArray();
  }

  /**
   * The package in archive {@code bytes}; {@code bundled} and {@code origin} as for {@link
   * ProfilePackage#of}. Hidden files (a name segment starting with {@code .}) are ignored.
   */
  public static ProfilePackage.Loaded read(byte[] bytes, boolean bundled, String origin) {
    var problems = new ArrayList<Diagnostic>();
    var found = new TreeMap<String, byte[]>();
    if (bytes.length > MAX_ARCHIVE_BYTES) {
      problems.add(
          Diagnostic.error(
              "PACKAGE_TOO_LARGE", origin, "larger than " + MAX_ARCHIVE_BYTES + " bytes"));
      return new ProfilePackage.Loaded(null, problems);
    }
    long total = 0;
    try (var zip = new ZipInputStream(new ByteArrayInputStream(bytes))) {
      for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
        var name = entry.getName();
        if (entry.isDirectory() || hidden(name)) continue;
        if (found.containsKey(name)) {
          problems.add(
              Diagnostic.error("DUPLICATE_FILE", origin + "/" + name, "two archive entries"));
          continue;
        }
        if (found.size() >= ProfilePackage.MAX_FILES) {
          problems.add(
              Diagnostic.error(
                  "PACKAGE_TOO_LARGE", origin, "more than " + ProfilePackage.MAX_FILES + " files"));
          break;
        }
        var content = zip.readNBytes((int) ProfilePackage.MAX_FILE_BYTES + 1);
        if (content.length > ProfilePackage.MAX_FILE_BYTES) {
          problems.add(
              Diagnostic.error(
                  "FILE_TOO_LARGE",
                  origin + "/" + name,
                  "larger than " + ProfilePackage.MAX_FILE_BYTES + " bytes"));
          continue;
        }
        total += content.length;
        if (total > ProfilePackage.MAX_PACKAGE_BYTES) {
          problems.add(
              Diagnostic.error(
                  "PACKAGE_TOO_LARGE",
                  origin,
                  "larger than " + ProfilePackage.MAX_PACKAGE_BYTES + " bytes"));
          break;
        }
        found.put(name, content);
      }
    } catch (ZipException e) {
      problems.add(Diagnostic.error("INVALID_ARCHIVE", origin, e.getMessage()));
    } catch (IOException e) {
      problems.add(Diagnostic.error("UNREADABLE_PACKAGE", origin, e.getMessage()));
    }
    if (problems.stream().anyMatch(Diagnostic::isError))
      return new ProfilePackage.Loaded(null, problems);
    var loaded = ProfilePackage.of(found, bundled, origin);
    problems.addAll(loaded.problems());
    return new ProfilePackage.Loaded(loaded.profilePackage(), problems);
  }

  private static boolean hidden(String name) {
    return Arrays.stream(name.split("/")).anyMatch(s -> s.startsWith("."));
  }

  /**
   * Build step: {@code <package-dir> <archive>} packs the bundled package in a source folder into
   * its canonical archive, failing on any package problem.
   */
  public static void main(String[] args) throws IOException {
    if (args.length != 2)
      throw new IllegalArgumentException("Usage: PackageArchive <package-dir> <archive>");
    var dir = Path.of(args[0]);
    var files = new TreeMap<String, byte[]>();
    try (var walk = Files.walk(dir)) {
      for (var file : walk.filter(Files::isRegularFile).sorted().toList()) {
        var path = dir.relativize(file).toString().replace('\\', '/');
        if (!hidden(path)) files.put(path, Files.readAllBytes(file));
      }
    }
    var loaded = ProfilePackage.of(files, true, dir.toString());
    if (!loaded.problems().isEmpty())
      throw new IllegalStateException("Cannot pack " + dir + ": " + loaded.problems());
    var archive = Path.of(args[1]);
    Files.createDirectories(archive.toAbsolutePath().getParent());
    Files.write(archive, write(loaded.profilePackage()));
  }
}
