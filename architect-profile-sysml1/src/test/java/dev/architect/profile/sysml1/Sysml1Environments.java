package dev.architect.profile.sysml1;

import dev.architect.profile.uml.UmlProfile;
import dev.architect.profiles.*;

/** The compiled SysML v1 environment with UML, which it derives from, installed; for tests. */
final class Sysml1Environments {
  private static ProfileEnvironment sysml;

  private Sysml1Environments() {}

  static Capabilities capabilities() {
    return Sysml1Profile.install(UmlProfile.install(Capabilities.none()));
  }

  static synchronized ProfileEnvironment sysml() {
    if (sysml == null) {
      var loaded =
          Profiles.compile(Sysml1Profile.bundledPackage(), Repository.empty(), capabilities());
      if (!loaded.problems().isEmpty()) throw new AssertionError(loaded.problems());
      sysml = loaded.environment();
    }
    return sysml;
  }
}
