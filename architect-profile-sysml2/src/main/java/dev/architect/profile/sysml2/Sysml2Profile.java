package dev.architect.profile.sysml2;

import dev.architect.model.generic.ProfileId;
import dev.architect.model.generic.Version;
import dev.architect.model.json.JsonValue.JsonObject;
import dev.architect.model.json.StrictJson;
import dev.architect.profiles.BundledProfile;
import dev.architect.profiles.BundledReleases;
import dev.architect.profiles.Capabilities;
import dev.architect.profiles.ProfileManifest;
import dev.architect.profiles.ProfileManifest.CapabilityRef;
import dev.architect.profiles.ProfilePackage;
import java.util.List;
import java.util.SortedMap;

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

  /** The resource folder of the frozen released versions ({@link BundledReleases}). */
  public static final String RELEASED = "/dev/architect/profile/sysml2/released/";

  private Sysml2Profile() {}

  /** The bundled package and its released versions, read once from this module's resources. */
  public static final BundledProfile PACKAGE =
      new BundledProfile(
          Sysml2Profile.class,
          ID,
          VERSION,
          "SysML",
          "/dev/architect/profile/sysml2/package/",
          RELEASED,
          "libraries/");

  /** The bundled package; the release JAR ships it as an archive. */
  public static ProfilePackage bundledPackage() {
    return PACKAGE.bundledPackage();
  }

  /** The released versions Architect keeps, so models pinned to any of them still open. */
  public static List<ProfilePackage> releasedPackages() {
    return PACKAGE.releasedPackages();
  }

  /** The files of the package folder by package path; development builds and tests only. */
  static SortedMap<String, byte[]> sourceFiles() {
    return PACKAGE.sourceFiles();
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
            contributed(loaded.profilePackage()));
    if (!compiled.problems().isEmpty())
      throw new IllegalStateException("The SysML package is broken: " + compiled.problems());
    return compiled.environment();
  }

  /**
   * {@code base} with the SysML capability, its implementation, the bundled package and its
   * released versions, and the record migrations between them.
   */
  private static Capabilities contributed(ProfilePackage bundled) {
    var b = Capabilities.builder();
    contribute(b, bundled, false);
    return b.build();
  }

  public static Capabilities install(Capabilities base) {
    return base.with(MODULE);
  }

  /**
   * SysML v2 as a language module. SysML is built on KerML (ADR 0018), so KerML is installed too
   * when it is not yet, and SysML replaces two KerML services: the resolver applies SysML's
   * implicit specializations before KerML's, and the text notation reads SysML (a model of KerML
   * alone has no SysML kinds, so both still serve it as KerML).
   */
  public static final dev.architect.profiles.LanguageModule MODULE =
      b -> contribute(b, bundledPackage(), true);

  private static void contribute(Capabilities.Builder b, ProfilePackage bundled, boolean released) {
    var kerml = dev.architect.profile.kerml.KermlProfile.bundledPackage();
    if (!b.hasBundled(kerml.digest())) b.add(dev.architect.profile.kerml.KermlProfile.MODULE);
    b.replace(
            dev.architect.profile.kerml.KermlProfile.SEMANTICS,
            dev.architect.profiles.Derivation.class,
            new dev.architect.profile.kerml.KermlSemantics(Sysml2Language.SYSML.implicit()))
        .replace(
            dev.architect.profile.kerml.KermlProfile.TEXT,
            dev.architect.profiles.TextNotation.class,
            new dev.architect.profile.kerml.KermlTextNotation(Sysml2Language.SYSML))
        .register(TEXT, dev.architect.profiles.Derivation.class, new Sysml2Text())
        .register(SEMANTICS, dev.architect.profiles.ConstraintCheck.class, new Sysml2Checks())
        .register(VIEWS, dev.architect.profiles.Derivation.class, new Sysml2Views())
        .bundled(bundled);
    if (released) for (var p : releasedPackages()) b.bundled(p);
    for (var m : Sysml2Migrations.ALL) b.migration(m);
  }
}
