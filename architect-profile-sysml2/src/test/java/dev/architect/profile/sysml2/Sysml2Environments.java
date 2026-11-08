package dev.architect.profile.sysml2;

import dev.architect.profiles.*;

/** The compiled SysML environment with its capability installed, for tests. */
final class Sysml2Environments {
  private static ProfileEnvironment sysml;

  private Sysml2Environments() {}

  static synchronized ProfileEnvironment sysml() {
    if (sysml == null) {
      var loaded =
          Profiles.compile(
              Sysml2Profile.bundledPackage(),
              Repository.empty(),
              Sysml2Profile.install(Capabilities.none()));
      if (!loaded.problems().isEmpty()) throw new AssertionError(loaded.problems());
      sysml = loaded.environment();
    }
    return sysml;
  }
}
