package dev.architect.profile.uml;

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
class UmlReleaseCompatibilityTest {
  @Test
  void consecutiveReleasesOfOneMajorVersionDoNotBreakExtensions() {
    var versions = new LinkedHashMap<String, ProfilePackage>();
    for (var p : UmlProfile.releasedPackages()) versions.put(p.digest(), p);
    versions.putIfAbsent(UmlProfile.bundledPackage().digest(), UmlProfile.bundledPackage());
    Capabilities capabilities = UmlProfile.install(Capabilities.none());
    var allowed =
        ReleaseCompatibility.allowed(
            UmlReleaseCompatibilityTest.class, "/release-compatibility.txt");
    var violations =
        ReleaseCompatibility.violations(List.copyOf(versions.values()), capabilities, allowed);
    assertEquals(List.of(), violations, String.join("\n", violations));
  }
}
