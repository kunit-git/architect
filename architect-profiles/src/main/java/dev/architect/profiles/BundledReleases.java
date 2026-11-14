package dev.architect.profiles;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * The released versions of a bundled profile, kept so that a model pinned to any of them still
 * opens (ADR 0015 §6). Each release is a frozen {@linkplain PackageArchive archive} {@code
 * <hex>.zip} in a {@code released/} resource folder beside the package, listed in {@code
 * released/index.txt}, one {@code <version> <hex>} per line ({@code #} starts a comment).
 *
 * <p>A released archive is never changed: bundled content that differs from the released archive of
 * the same version must get a new {@code packageVersion} and be frozen as a new release. The
 * profile modules' release tests enforce this.
 */
public final class BundledReleases {
  public static final String INDEX = "index.txt";

  /** One line of the index. */
  public record Entry(String version, String hex) {
    public String archive() {
      return hex + PackageArchive.EXTENSION;
    }
  }

  private BundledReleases() {}

  /** The index of the {@code released/} folder at resource path {@code folder} (ending in /). */
  public static List<Entry> index(Class<?> anchor, String folder) {
    var bytes = resource(anchor, folder + INDEX);
    if (bytes == null) return List.of();
    return parse(new String(bytes, StandardCharsets.UTF_8), folder + INDEX);
  }

  /** The entries of an index file's text. */
  public static List<Entry> parse(String text, String origin) {
    var entries = new ArrayList<Entry>();
    for (var raw : text.split("\n")) {
      var line = raw.strip();
      if (line.isEmpty() || line.startsWith("#")) continue;
      var parts = line.split("\\s+");
      if (parts.length != 2 || !parts[1].matches("[0-9a-f]{64}"))
        throw new IllegalStateException(origin + ": not '<version> <hex>': " + line);
      entries.add(new Entry(parts[0], parts[1]));
    }
    return List.copyOf(entries);
  }

  /**
   * Every released package listed in the index at {@code folder}, read as bundled; each must hash
   * to its name and carry the listed version.
   */
  public static List<ProfilePackage> load(Class<?> anchor, String folder) {
    var packages = new ArrayList<ProfilePackage>();
    for (var e : index(anchor, folder)) {
      var origin = folder + e.archive();
      var bytes = resource(anchor, origin);
      if (bytes == null) throw new IllegalStateException("Missing released archive " + origin);
      var loaded = PackageArchive.read(bytes, true, origin);
      if (!loaded.ok())
        throw new IllegalStateException(
            "Broken released archive " + origin + ": " + loaded.problems());
      var p = loaded.profilePackage();
      if (!p.digest().equals("sha256:" + e.hex()))
        throw new IllegalStateException(origin + " has digest " + p.digest());
      if (!p.version().toString().equals(e.version()))
        throw new IllegalStateException(
            origin + " is version " + p.version() + ", the index says " + e.version());
      packages.add(p);
    }
    return List.copyOf(packages);
  }

  /** {@code base} with every package in {@code released} except {@code current}'s digest. */
  public static Capabilities withReleased(
      Capabilities base, ProfilePackage current, List<ProfilePackage> released) {
    var result = base;
    for (var p : released) if (!p.digest().equals(current.digest())) result = result.withBundled(p);
    return result;
  }

  /**
   * What is wrong with the {@code released/} source folder {@code dir} for the bundled package
   * {@code current}: empty when the current package is frozen under its own version and no other
   * archive claims that version. Each problem says how to fix it.
   */
  public static List<String> check(ProfilePackage current, java.nio.file.Path dir)
      throws IOException {
    var problems = new ArrayList<String>();
    var indexFile = dir.resolve(INDEX);
    var entries =
        java.nio.file.Files.exists(indexFile)
            ? parse(java.nio.file.Files.readString(indexFile), indexFile.toString())
            : List.<Entry>of();
    var hex = current.digest().substring("sha256:".length());
    var version = current.version().toString();
    var frozen = false;
    for (var e : entries) {
      if (!java.nio.file.Files.isRegularFile(dir.resolve(e.archive())))
        problems.add("index lists " + e.archive() + ", which is missing");
      if (e.hex().equals(hex)) frozen = true;
      else if (e.version().equals(version))
        problems.add(
            current.key()
                + " was released with digest sha256:"
                + e.hex()
                + " but the package content now differs; a released version never changes, so"
                + " raise packageVersion (and the profile's VERSION constant) and freeze it");
    }
    if (!frozen && problems.isEmpty())
      problems.add(
          current.key()
              + " "
              + current.digest()
              + " is not frozen; rerun with -Darchitect.freezeBundled=true to add it to "
              + dir);
    return problems;
  }

  /** Freezes {@code current} into the {@code released/} source folder {@code dir}. */
  public static void freeze(ProfilePackage current, java.nio.file.Path dir) throws IOException {
    java.nio.file.Files.createDirectories(dir);
    var hex = current.digest().substring("sha256:".length());
    var archive = dir.resolve(hex + PackageArchive.EXTENSION);
    if (!java.nio.file.Files.exists(archive))
      java.nio.file.Files.write(archive, PackageArchive.write(current));
    var indexFile = dir.resolve(INDEX);
    var text =
        java.nio.file.Files.exists(indexFile)
            ? java.nio.file.Files.readString(indexFile)
            : "# Released versions of this bundled profile: <packageVersion> <digest hex>.\n"
                + "# Never edit or remove a line; see dev.architect.profiles.BundledReleases.\n";
    if (parse(text, indexFile.toString()).stream().noneMatch(e -> e.hex().equals(hex))) {
      if (!text.endsWith("\n")) text += "\n";
      java.nio.file.Files.writeString(indexFile, text + current.version() + " " + hex + "\n");
    }
  }

  private static byte[] resource(Class<?> anchor, String name) {
    try (var in = anchor.getResourceAsStream(name)) {
      return in == null ? null : in.readAllBytes();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
