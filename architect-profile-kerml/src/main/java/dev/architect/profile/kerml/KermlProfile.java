package dev.architect.profile.kerml;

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

  /** The resource folder of the frozen released versions ({@link BundledReleases}). */
  public static final String RELEASED = "/dev/architect/profile/kerml/released/";

  private KermlProfile() {}

  /** The bundled package and its released versions, read once from this module's resources. */
  public static final BundledProfile PACKAGE =
      new BundledProfile(
          KermlProfile.class,
          ID,
          VERSION,
          "KerML",
          "/dev/architect/profile/kerml/package/",
          RELEASED);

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

  /**
   * {@code base} with the KerML capabilities, their implementations, the bundled package and its
   * released versions.
   */
  public static Capabilities install(Capabilities base) {
    return base.with(MODULE);
  }

  /**
   * KerML as a language module: the semantics capability (derivation, checks and the rename edit
   * policy), the text notation, and the bundled package with its released versions.
   */
  public static final dev.architect.profiles.LanguageModule MODULE = KermlProfile::contribute;

  private static void contribute(Capabilities.Builder b) {
    b.register(SEMANTICS, dev.architect.profiles.Derivation.class, new KermlSemantics())
        .register(SEMANTICS, dev.architect.profiles.ConstraintCheck.class, new KermlChecks())
        .register(SEMANTICS, dev.architect.profiles.EditPolicy.class, new KermlRenames())
        .register(
            TEXT,
            dev.architect.profiles.TextNotation.class,
            new KermlTextNotation(dev.architect.profile.kerml.mapping.Language.KERML));
    PACKAGE.contribute(b);
  }
}
