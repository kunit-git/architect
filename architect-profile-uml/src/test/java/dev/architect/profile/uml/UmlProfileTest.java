package dev.architect.profile.uml;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.profiles.*;
import org.junit.jupiter.api.Test;

class UmlProfileTest {
  @Test
  void theBundledPackageCompilesWithoutProblems() {
    var loaded =
        Profiles.compile(
            UmlProfile.bundledPackage(),
            Repository.empty(),
            UmlProfile.install(Capabilities.none()));
    assertEquals(java.util.List.of(), loaded.problems());
    assertTrue(loaded.ok());
  }
}
