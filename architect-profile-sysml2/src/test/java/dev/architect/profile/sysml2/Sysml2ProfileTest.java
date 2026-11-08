package dev.architect.profile.sysml2;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.profiles.*;
import java.util.List;
import org.junit.jupiter.api.Test;

class Sysml2ProfileTest {
  @Test
  void theBundledPackageCompilesWithoutProblems() {
    var loaded =
        Profiles.compile(
            Sysml2Profile.bundledPackage(),
            Repository.empty(),
            Sysml2Profile.install(Capabilities.none()));
    assertEquals(List.of(), loaded.problems());
    assertTrue(loaded.ok());
  }
}
