package dev.architect.profile.sysml1;

import dev.architect.model.generic.ProfileId;
import dev.architect.model.generic.Version;
import dev.architect.model.json.JsonValue.JsonArray;
import dev.architect.model.json.JsonValue.JsonObject;
import dev.architect.model.json.JsonValue.JsonString;
import dev.architect.model.json.StrictJson;
import dev.architect.profiles.BundledReleases;
import dev.architect.profiles.Capabilities;
import dev.architect.profiles.PackageArchive;
import dev.architect.profiles.ProfileManifest;
import dev.architect.profiles.ProfilePackage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * SysML v1 bundled with Architect (docs/sysml-design.md): the {@code org.architect.sysml1} profile
 * package shipped as resources of this module. SysML v1 is a profile of UML, so the package is
 * derived from {@code org.architect.uml}: blocks, properties, ports and requirements specialize UML
 * classes, properties, ports and abstractions, and UML's text, rules and layouts serve them. It has
 * no capability of its own.
 */
public final class Sysml1Profile {
  public static final ProfileId ID = new ProfileId("org.architect.sysml1");
  public static final Version VERSION = Version.parse("1.1.0");
  public static final String NS = ID.value();

  private static final String RESOURCES = "/dev/architect/profile/sysml1/package/";
  private static final String ARCHIVE =
      "/dev/architect/profile/sysml1/package" + PackageArchive.EXTENSION;

  /** The resource folder of the frozen released versions ({@link BundledReleases}). */
  public static final String RELEASED = "/dev/architect/profile/sysml1/released/";

  private static volatile ProfilePackage bundled;
  private static volatile List<ProfilePackage> released;

  private Sysml1Profile() {}

  /**
   * The bundled package, read once from this module's resources: the archive the build packs from
   * the package folder (the release JAR ships only the archive), or the folder itself where a
   * development build has not packed it.
   */
  public static ProfilePackage bundledPackage() {
    var p = bundled;
    if (p == null) {
      var origin = ID + "@" + VERSION;
      var archive = optionalResource(ARCHIVE);
      var loaded =
          archive != null
              ? PackageArchive.read(archive, true, origin)
              : ProfilePackage.of(sourceFiles(), true, origin);
      if (loaded.profilePackage() == null || !loaded.problems().isEmpty())
        throw new IllegalStateException(
            "The bundled SysML v1 profile is broken: " + loaded.problems());
      bundled = p = loaded.profilePackage();
    }
    return p;
  }

  /** The released versions Architect keeps, so models pinned to any of them still open. */
  public static List<ProfilePackage> releasedPackages() {
    var r = released;
    if (r == null) released = r = BundledReleases.load(Sysml1Profile.class, RELEASED);
    return r;
  }

  /** The files of the package folder by package path; development builds and tests only. */
  static SortedMap<String, byte[]> sourceFiles() {
    var files = new TreeMap<String, byte[]>();
    var manifest = resource(ProfileManifest.FILE);
    files.put(ProfileManifest.FILE, manifest);
    JsonObject json;
    try {
      json = (JsonObject) StrictJson.parse(manifest);
    } catch (dev.architect.model.json.JsonSyntaxException e) {
      throw new IllegalStateException("The bundled SysML v1 manifest is not JSON", e);
    }
    var listed = (JsonObject) json.members().get("files");
    for (var group : listed.members().values())
      for (var path : ((JsonArray) group).elements()) {
        var name = ((JsonString) path).value();
        files.put(name, resource(name));
      }
    return files;
  }

  /** {@code base} with the bundled package; UML must be installed in {@code base} too. */
  public static Capabilities install(Capabilities base) {
    return BundledReleases.withReleased(
        base.withBundled(bundledPackage()), bundledPackage(), releasedPackages());
  }

  private static byte[] resource(String path) {
    var bytes = optionalResource(RESOURCES + path);
    if (bytes == null) throw new IllegalStateException("Missing SysML v1 profile file " + path);
    return bytes;
  }

  private static byte[] optionalResource(String name) {
    try (var in = Sysml1Profile.class.getResourceAsStream(name)) {
      return in == null ? null : in.readAllBytes();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
