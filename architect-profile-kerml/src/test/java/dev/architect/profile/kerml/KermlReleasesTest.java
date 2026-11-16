package dev.architect.profile.kerml;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.profiles.BundledReleases;
import dev.architect.profiles.Capabilities;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * The bundled KerML package is frozen under its version, and every released version stays installed
 * so models (and the SysML package built on it) pinned to it open. After changing the package,
 * raise its version and run {@code ./mvnw test -pl architect-profile-kerml -Dtest=KermlReleasesTest
 * -Darchitect.freezeBundled=true}.
 */
class KermlReleasesTest {
  private static final Path RELEASED =
      Path.of("src/main/resources/dev/architect/profile/kerml/released");

  @Test
  void theCurrentPackageIsFrozenUnderItsOwnVersion() throws IOException {
    var current = KermlProfile.bundledPackage();
    if (Boolean.getBoolean("architect.freezeBundled")) BundledReleases.freeze(current, RELEASED);
    var problems = BundledReleases.check(current, RELEASED);
    // A version still in development is not frozen yet; it must not claim a released version.
    if (!KermlProfile.FROZEN)
      problems = problems.stream().filter(p -> !p.contains("is not frozen")).toList();
    assertEquals(List.of(), problems);
    assertEquals(
        KermlProfile.VERSION, current.version(), "KermlProfile.VERSION must match packageVersion");
  }

  @Test
  void everyReleasedVersionIsInstalled() {
    var installed = KermlProfile.install(Capabilities.none());
    for (var p : KermlProfile.releasedPackages())
      assertTrue(installed.isBundled(p.digest()), p.key() + " " + p.digest());
  }
}
