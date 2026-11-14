package dev.architect.profile.sysml1;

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
 * test -pl architect-profile-sysml1 -Dtest=Sysml1ReleasesTest -Darchitect.freezeBundled=true}.
 */
class Sysml1ReleasesTest {
  private static final Path RELEASED =
      Path.of("src/main/resources/dev/architect/profile/sysml1/released");

  @Test
  void theCurrentPackageIsFrozenUnderItsOwnVersion() throws IOException {
    var current = Sysml1Profile.bundledPackage();
    if (Boolean.getBoolean("architect.freezeBundled")) BundledReleases.freeze(current, RELEASED);
    assertEquals(List.of(), BundledReleases.check(current, RELEASED));
    assertEquals(
        Sysml1Profile.VERSION,
        current.version(),
        "Sysml1Profile.VERSION must match packageVersion");
  }

  @Test
  void everyReleasedVersionIsInstalled() {
    var installed =
        Sysml1Profile.install(dev.architect.profile.uml.UmlProfile.install(Capabilities.none()));
    for (var p : Sysml1Profile.releasedPackages())
      assertTrue(installed.isBundled(p.digest()), p.key() + " " + p.digest());
  }
}
