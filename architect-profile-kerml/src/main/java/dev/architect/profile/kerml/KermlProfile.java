package dev.architect.profile.kerml;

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
import dev.architect.profiles.ProfileManifest.CapabilityRef;
import dev.architect.profiles.ProfilePackage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * The KerML language bundled with Architect (ADR 0018): the {@code org.architect.kerml} profile
 * package shipped as resources of this module, the base of SysML v2 ({@code org.architect.sysml2}
 * depends on it) and usable on its own. Its capabilities are {@link #SEMANTICS} ({@link
 * KermlSemantics}: the derived texts its notation and forms show) and {@link #TEXT}, the textual
 * notation of its text view.
 */
public final class KermlProfile {
  public static final ProfileId ID = new ProfileId("org.architect.kerml");
  public static final Version VERSION = Version.parse("1.1.0");

  /**
   * False while {@link #VERSION} is being developed; the release test then accepts an unfrozen
   * package. Set it when the version is frozen, and before a release (PLAN_FIX_SYSML_V2.md: after
   * phase 8).
   */
  public static final boolean FROZEN = false;

  public static final String NS = ID.value();
  public static final CapabilityRef SEMANTICS =
      new CapabilityRef("org.architect.kerml.semantics", 1);
  public static final CapabilityRef TEXT = new CapabilityRef("org.architect.kerml.text", 1);

  private static final String RESOURCES = "/dev/architect/profile/kerml/package/";
  private static final String ARCHIVE =
      "/dev/architect/profile/kerml/package" + PackageArchive.EXTENSION;

  /** The resource folder of the frozen released versions ({@link BundledReleases}). */
  public static final String RELEASED = "/dev/architect/profile/kerml/released/";

  private static volatile ProfilePackage bundled;
  private static volatile List<ProfilePackage> released;

  private KermlProfile() {}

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
            "The bundled KerML profile is broken: " + loaded.problems());
      bundled = p = loaded.profilePackage();
    }
    return p;
  }

  /** The released versions Architect keeps, so models pinned to any of them still open. */
  public static List<ProfilePackage> releasedPackages() {
    var r = released;
    if (r == null) released = r = BundledReleases.load(KermlProfile.class, RELEASED);
    return r;
  }

  /**
   * The package compiled without its {@code libraries/}, which {@link
   * dev.architect.profile.kerml.mapping.LibraryGenerator} generates from the standard library
   * archives; development builds only (it reads the package folder).
   */
  public static dev.architect.profiles.ProfileEnvironment environmentWithoutLibraries() {
    var files = sourceFiles();
    files.keySet().removeIf(k -> k.startsWith("libraries/"));
    JsonObject manifest;
    try {
      manifest = (JsonObject) StrictJson.parse(files.get(ProfileManifest.FILE));
    } catch (dev.architect.model.json.JsonSyntaxException e) {
      throw new IllegalStateException(e);
    }
    var members = new java.util.LinkedHashMap<>(manifest.members());
    var listed = new java.util.LinkedHashMap<>(((JsonObject) members.get("files")).members());
    listed.remove("libraries");
    members.put("files", new JsonObject(listed));
    files.put(ProfileManifest.FILE, StrictJson.write(new JsonObject(members)));
    var loaded = ProfilePackage.of(files, true, ID + "@" + VERSION + " without libraries");
    if (loaded.profilePackage() == null)
      throw new IllegalStateException("The KerML package is broken: " + loaded.problems());
    var compiled =
        dev.architect.profiles.Profiles.compile(
            loaded.profilePackage(),
            dev.architect.profiles.Repository.empty(),
            install(Capabilities.none()));
    if (!compiled.problems().isEmpty())
      throw new IllegalStateException("The KerML package is broken: " + compiled.problems());
    return compiled.environment();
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
      throw new IllegalStateException("The bundled KerML manifest is not JSON", e);
    }
    var listed = (JsonObject) json.members().get("files");
    for (var group : listed.members().values())
      for (var path : ((JsonArray) group).elements()) {
        var name = ((JsonString) path).value();
        files.put(name, resource(name));
      }
    return files;
  }

  /**
   * {@code base} with the KerML capabilities, their implementations, the bundled package and its
   * released versions.
   */
  public static Capabilities install(Capabilities base) {
    var installed =
        base.with(SEMANTICS, new KermlSemantics())
            .with(SEMANTICS, new KermlChecks())
            .with(SEMANTICS, new KermlRenames())
            .with(TEXT, new KermlTextNotation(dev.architect.profile.kerml.mapping.Language.KERML))
            .withBundled(bundledPackage());
    return BundledReleases.withReleased(installed, bundledPackage(), releasedPackages());
  }

  private static byte[] resource(String path) {
    var bytes = optionalResource(RESOURCES + path);
    if (bytes == null) throw new IllegalStateException("Missing KerML profile file " + path);
    return bytes;
  }

  private static byte[] optionalResource(String name) {
    try (var in = KermlProfile.class.getResourceAsStream(name)) {
      return in == null ? null : in.readAllBytes();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
