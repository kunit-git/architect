package dev.architect.profile.sysml2;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.profiles.BundledReleases;
import dev.architect.profiles.Capabilities;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * The bundled package is frozen under its version, and every released version stays installed so
 * models pinned to it open. After changing the package, raise its version and run {@code ./mvnw
 * test -pl architect-profile-sysml2 -Dtest=Sysml2ReleasesTest -Darchitect.freezeBundled=true}.
 */
class Sysml2ReleasesTest {
  private static final Path RELEASED =
      Path.of("src/main/resources/dev/architect/profile/sysml2/released");

  @Test
  void theCurrentPackageIsFrozenUnderItsOwnVersion() throws IOException {
    var current = Sysml2Profile.bundledPackage();
    if (Boolean.getBoolean("architect.freezeBundled")) BundledReleases.freeze(current, RELEASED);
    var problems = BundledReleases.check(current, RELEASED);
    // A version still in development is not frozen yet; it must not claim a released version.
    if (!Sysml2Profile.FROZEN)
      problems = problems.stream().filter(p -> !p.contains("is not frozen")).toList();
    assertEquals(List.of(), problems);
    assertEquals(
        Sysml2Profile.VERSION,
        current.version(),
        "Sysml2Profile.VERSION must match packageVersion");
  }

  @Test
  void everyReleasedVersionIsInstalled() {
    var installed = Sysml2Profile.install(Capabilities.none());
    for (var p : Sysml2Profile.releasedPackages())
      assertTrue(installed.isBundled(p.digest()), p.key() + " " + p.digest());
  }
}
