package dev.architect.profile.uml;

import dev.architect.profiles.*;

/** The compiled UML environment with its capabilities installed, for tests. */
final class UmlEnvironments {
  private static ProfileEnvironment uml;

  private UmlEnvironments() {}

  static synchronized ProfileEnvironment uml() {
    if (uml == null) {
      var loaded =
          Profiles.compile(
              UmlProfile.bundledPackage(),
              Repository.empty(),
              UmlProfile.install(Capabilities.none()));
      if (!loaded.problems().isEmpty()) throw new AssertionError(loaded.problems());
      uml = loaded.environment();
    }
    return uml;
  }
}
