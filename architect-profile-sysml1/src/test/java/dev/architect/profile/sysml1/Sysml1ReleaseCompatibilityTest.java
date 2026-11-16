package dev.architect.profile.sysml1;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.profiles.Capabilities;
import dev.architect.profiles.ProfilePackage;
import dev.architect.testkit.ReleaseCompatibility;
import java.util.*;
import org.junit.jupiter.api.Test;

/**
 * No release of the bundled profile breaks what profiles extending it reference within a major
 * version (FIX_ARCH.md PX4); recorded exceptions are in {@code release-compatibility.txt}.
 */
class Sysml1ReleaseCompatibilityTest {
  @Test
  void consecutiveReleasesOfOneMajorVersionDoNotBreakExtensions() {
    var versions = new LinkedHashMap<String, ProfilePackage>();
    for (var p : Sysml1Profile.releasedPackages()) versions.put(p.digest(), p);
    versions.putIfAbsent(Sysml1Profile.bundledPackage().digest(), Sysml1Profile.bundledPackage());
    Capabilities capabilities =
        Sysml1Profile.install(dev.architect.profile.uml.UmlProfile.install(Capabilities.none()));
    var allowed =
        ReleaseCompatibility.allowed(
            Sysml1ReleaseCompatibilityTest.class, "/release-compatibility.txt");
    var violations =
        ReleaseCompatibility.violations(List.copyOf(versions.values()), capabilities, allowed);
    assertEquals(List.of(), violations, String.join("\n", violations));
  }
}
