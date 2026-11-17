package dev.architect.profile.sysml1;

import dev.architect.model.generic.ProfileId;
import dev.architect.model.generic.Version;
import dev.architect.profiles.BundledProfile;
import dev.architect.profiles.BundledReleases;
import dev.architect.profiles.Capabilities;
import dev.architect.profiles.LanguageModule;
import dev.architect.profiles.ProfilePackage;
import java.util.List;
import java.util.SortedMap;

/**
 * SysML v1 bundled with Architect (docs/sysml-design.md): the {@code org.architect.sysml1} profile
 * package shipped as resources of this module. SysML v1 is a profile of UML, so the package is
 * derived from {@code org.architect.uml}: blocks, properties, ports and requirements specialize UML
 * classes, properties, ports and abstractions, and UML's text, rules and layouts serve them. It has
 * no capability of its own.
 */
public final class Sysml1Profile {
  public static final ProfileId ID = new ProfileId("org.architect.sysml1");
  public static final Version VERSION = Version.parse("1.2.0");
  public static final String NS = ID.value();

  /** The resource folder of the frozen released versions ({@link BundledReleases}). */
  public static final String RELEASED = "/dev/architect/profile/sysml1/released/";

  private Sysml1Profile() {}

  /** The bundled package and its released versions, read once from this module's resources. */
  public static final BundledProfile PACKAGE =
      new BundledProfile(
          Sysml1Profile.class,
          ID,
          VERSION,
          "SysML v1",
          "/dev/architect/profile/sysml1/package/",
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

  /** SysML v1 as a language module: its bundled package; UML must be installed too. */
  public static final LanguageModule MODULE = PACKAGE::contribute;

  /** {@code base} with SysML v1 ({@link #MODULE}); UML must be installed in {@code base} too. */
  public static Capabilities install(Capabilities base) {
    return base.with(MODULE);
  }
}
