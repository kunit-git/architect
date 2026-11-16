package dev.architect.profile.sysml2;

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
 * The SysML v2 language bundled with Architect (docs/sysml-design.md): the {@code
 * org.architect.sysml2} profile package shipped as resources of this module. The package is data
 * like any other profile; its capabilities are {@link #TEXT} ({@link Sysml2Text}), the declaration
 * texts its notation shows, which templates cannot compose because they have no conditionals, and
 * {@link #SEMANTICS} ({@link Sysml2Checks}), the constraints that need the KerML resolver.
 */
public final class Sysml2Profile {
  public static final ProfileId ID = new ProfileId("org.architect.sysml2");
  public static final Version VERSION = Version.parse("2.1.0");

  /**
   * False while {@link #VERSION} is being developed (ADR 0018: 2.0.0 is frozen once its
   * representation has carried the libraries and the vehicle model through text); the release test
   * then accepts an unfrozen package. Set it when the version is frozen, and before a release
   * (PLAN_FIX_SYSML_V2.md: after phase 8).
   */
  public static final boolean FROZEN = false;

  public static final String NS = ID.value();
  public static final CapabilityRef TEXT = new CapabilityRef("org.architect.sysml2.text", 1);

  /** The SysML constraints that need the KerML resolver ({@link Sysml2Checks}). */
  public static final CapabilityRef SEMANTICS =
      new CapabilityRef("org.architect.sysml2.semantics", 1);

  /** What views expose ({@link Sysml2Views}). */
  public static final CapabilityRef VIEWS = new CapabilityRef("org.architect.sysml2.views", 1);

  private static final String RESOURCES = "/dev/architect/profile/sysml2/package/";
  private static final String ARCHIVE =
      "/dev/architect/profile/sysml2/package" + PackageArchive.EXTENSION;

  /** The resource folder of the frozen released versions ({@link BundledReleases}). */
  public static final String RELEASED = "/dev/architect/profile/sysml2/released/";

  private static volatile ProfilePackage bundled;
  private static volatile List<ProfilePackage> released;

  private Sysml2Profile() {}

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
            "The bundled SysML profile is broken: " + loaded.problems());
      bundled = p = loaded.profilePackage();
    }
    return p;
  }

  /** The released versions Architect keeps, so models pinned to any of them still open. */
  public static List<ProfilePackage> releasedPackages() {
    var r = released;
    if (r == null) released = r = BundledReleases.load(Sysml2Profile.class, RELEASED);
    return r;
  }

  /**
   * The package compiled without its {@code libraries/}, which {@link Sysml2Libraries} generates
   * from the standard library archives; development builds only (it reads the package folder).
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
      throw new IllegalStateException("The SysML package is broken: " + loaded.problems());
    var compiled =
        dev.architect.profiles.Profiles.compile(
            loaded.profilePackage(),
            dev.architect.profiles.Repository.empty(),
            installing(Capabilities.none(), loaded.profilePackage()));
    if (!compiled.problems().isEmpty())
      throw new IllegalStateException("The SysML package is broken: " + compiled.problems());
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
      throw new IllegalStateException("The bundled SysML manifest is not JSON", e);
    }
    var listed = (JsonObject) json.members().get("files");
    for (var group : listed.members().values())
      for (var path : ((JsonArray) group).elements()) {
        var name = ((JsonString) path).value();
        // Library files may be missing while Sysml2Libraries regenerates them.
        var bytes = optionalResource(RESOURCES + name);
        if (bytes == null && !name.startsWith("libraries/")) bytes = resource(name);
        if (bytes != null) files.put(name, bytes);
      }
    return files;
  }

  /**
   * {@code base} with the SysML capability, its implementation, the bundled package and its
   * released versions, and the record migrations between them.
   */
  public static Capabilities install(Capabilities base) {
    var installed = installing(base, bundledPackage());
    return BundledReleases.withReleased(installed, bundledPackage(), releasedPackages());
  }

  private static Capabilities installing(Capabilities base, ProfilePackage bundled) {
    // SysML v2 is built on KerML (ADR 0018): its package depends on the bundled KerML one.
    var kerml = dev.architect.profile.kerml.KermlProfile.bundledPackage();
    if (!base.isBundled(kerml.digest()))
      base = dev.architect.profile.kerml.KermlProfile.install(base);
    // The resolver applies SysML's implicit specializations before KerML's (a KerML model has no
    // SysML kinds, so it resolves as KerML does).
    var installed =
        base.with(
                dev.architect.profile.kerml.KermlProfile.SEMANTICS,
                new dev.architect.profile.kerml.KermlSemantics(Sysml2Language.SYSML.implicit()))
            .with(
                dev.architect.profile.kerml.KermlProfile.TEXT,
                new dev.architect.profile.kerml.KermlTextNotation(Sysml2Language.SYSML))
            .with(TEXT, new Sysml2Text())
            .with(SEMANTICS, new Sysml2Checks())
            .with(VIEWS, new Sysml2Views())
            .withBundled(bundled);
    for (var m : Sysml2Migrations.ALL) installed = installed.withMigration(m);
    return installed;
  }

  private static byte[] resource(String path) {
    var bytes = optionalResource(RESOURCES + path);
    if (bytes == null) throw new IllegalStateException("Missing SysML profile file " + path);
    return bytes;
  }

  private static byte[] optionalResource(String name) {
    try (var in = Sysml2Profile.class.getResourceAsStream(name)) {
      return in == null ? null : in.readAllBytes();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
