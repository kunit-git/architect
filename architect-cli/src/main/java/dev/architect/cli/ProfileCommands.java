package dev.architect.cli;

import dev.architect.model.Diagnostic;
import dev.architect.model.json.StrictJson;
import dev.architect.profiles.*;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;

/**
 * File-based profile authoring (PLAN_PROFILE.md §11): validate a profile package and inspect its
 * compiled catalog. Dependencies resolve only from the given repository folders; nothing is
 * downloaded. Headless; they never initialize AWT/Swing.
 */
final class ProfileCommands {
  /** The capabilities this Architect installs; none yet (profile milestone 1). */
  static final Capabilities INSTALLED = Capabilities.none();

  private ProfileCommands() {}

  /** Prints every problem and a summary; exit 1 when there are errors (warnings pass). */
  static int validate(Path dir, List<Path> repositories, PrintStream out) {
    var loaded = Profiles.load(dir, repositories, INSTALLED);
    loaded.problems().forEach(out::println);
    long errors = loaded.problems().stream().filter(Diagnostic::isError).count();
    long warnings = loaded.problems().size() - errors;
    if (!loaded.ok()) {
      out.println(
          "Profile "
              + (loaded.profilePackage() == null ? dir : loaded.profilePackage().key())
              + " is invalid: "
              + errors
              + " error(s), "
              + warnings
              + " warning(s)");
      return ModelCommands.FAILED;
    }
    var env = loaded.environment();
    out.println(
        "Profile "
            + env.root().key()
            + " is valid: "
            + env.stereotypes().size()
            + " stereotype(s), "
            + env.diagramTypes().size()
            + " diagram type(s), "
            + env.constraints().size()
            + " constraint(s), "
            + warnings
            + " warning(s); environment "
            + env.digest());
    return ModelCommands.OK;
  }

  /** Prints the compiled catalog as text or canonical JSON; problems go to {@code err}. */
  static int inspect(
      Path dir, List<Path> repositories, boolean json, PrintStream out, PrintStream err) {
    var loaded = Profiles.load(dir, repositories, INSTALLED);
    loaded.problems().forEach(err::println);
    if (!loaded.ok()) {
      err.println("Cannot inspect: the profile has errors; run 'profile validate' for details.");
      return ModelCommands.FAILED;
    }
    if (json)
      out.print(
          new String(
              StrictJson.write(Catalog.describe(loaded.environment())), StandardCharsets.UTF_8));
    else out.print(Catalog.text(loaded.environment()));
    return ModelCommands.OK;
  }
}
