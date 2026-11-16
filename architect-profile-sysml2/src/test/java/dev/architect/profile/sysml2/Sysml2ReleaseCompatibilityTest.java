package dev.architect.profile.sysml2;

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
class Sysml2ReleaseCompatibilityTest {
  @Test
  void consecutiveReleasesOfOneMajorVersionDoNotBreakExtensions() {
    var versions = new LinkedHashMap<String, ProfilePackage>();
    for (var p : Sysml2Profile.releasedPackages()) versions.put(p.digest(), p);
    versions.putIfAbsent(Sysml2Profile.bundledPackage().digest(), Sysml2Profile.bundledPackage());
    Capabilities capabilities = Sysml2Profile.install(Capabilities.none());
    var allowed =
        ReleaseCompatibility.allowed(
            Sysml2ReleaseCompatibilityTest.class, "/release-compatibility.txt");
    var violations =
        ReleaseCompatibility.violations(List.copyOf(versions.values()), capabilities, allowed);
    assertEquals(List.of(), violations, String.join("\n", violations));
  }
}
