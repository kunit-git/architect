package dev.architect.desktop;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * The open-source packages Architect ships and their license and notice texts, as bundled in the
 * release JAR ({@code META-INF/architect/licenses}, see docs/dependencies.md): {@code INDEX.txt}
 * names each package with its license and notice file, and the notice files hold the original texts
 * unchanged. A desktop started without them (from the IDE, or a test) has none.
 */
final class ThirdPartyNotices {
  static final String FOLDER = "META-INF/architect/licenses/";
  static final String INDEX = "INDEX.txt";

  /** A shipped package: its Maven coordinate, its license and the file holding its notice. */
  record Package(String group, String artifact, String version, String license, String notice) {
    String coordinate() {
      return group + ":" + artifact + ":" + version;
    }

    /** What the package list shows: the artifact, its version and its license. */
    String label() {
      return artifact + " " + version + " — " + license;
    }

    @Override
    public String toString() {
      return label();
    }
  }

  private final ClassLoader loader;
  private final List<Package> packages;

  private ThirdPartyNotices(ClassLoader loader, List<Package> packages) {
    this.loader = loader;
    this.packages = packages;
  }

  /** The notices bundled with this build; none when it was started without them. */
  static ThirdPartyNotices bundled() {
    return of(ThirdPartyNotices.class.getClassLoader());
  }

  /** The notices found through {@code loader}. */
  static ThirdPartyNotices of(ClassLoader loader) {
    return new ThirdPartyNotices(
        loader, read(loader).map(ThirdPartyNotices::parse).orElse(List.of()));
  }

  /** The packages, by artifact name. */
  List<Package> packages() {
    return packages;
  }

  /** The original license and notice text of {@code p}, or why it cannot be shown. */
  String text(Package p) {
    return resource(loader, p.notice())
        .orElse("The license text of " + p.coordinate() + " (" + p.notice() + ") is missing.");
  }

  /** The lines of {@code INDEX.txt} that name a package: {@code coordinate — license — file}. */
  static List<Package> parse(String index) {
    var list = new ArrayList<Package>();
    for (var line : index.lines().toList()) {
      var parts = line.split(" — ");
      if (parts.length != 3) continue;
      var coordinate = parts[0].strip().split(":");
      if (coordinate.length != 3 || !parts[2].strip().endsWith(".txt")) continue;
      list.add(
          new Package(
              coordinate[0], coordinate[1], coordinate[2], parts[1].strip(), parts[2].strip()));
    }
    list.sort(
        Comparator.comparing(Package::artifact, String.CASE_INSENSITIVE_ORDER)
            .thenComparing(Package::version));
    return List.copyOf(list);
  }

  private static Optional<String> read(ClassLoader loader) {
    return resource(loader, INDEX);
  }

  private static Optional<String> resource(ClassLoader loader, String name) {
    // Only plain file names from the index: never a path out of the notice folder.
    if (name.contains("/") || name.contains("\\") || name.startsWith(".")) return Optional.empty();
    try (var in = loader.getResourceAsStream(FOLDER + name)) {
      if (in == null) return Optional.empty();
      return Optional.of(new String(in.readAllBytes(), StandardCharsets.UTF_8));
    } catch (IOException e) {
      return Optional.empty();
    }
  }
}
