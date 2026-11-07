package dev.architect.cli;

import dev.architect.model.Diagnostic;
import dev.architect.model.json.StrictJson;
import dev.architect.profiles.*;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;

/**
 * File-based profile authoring (docs/profile-definition.md): validate a profile package and inspect
 * its compiled catalog. Dependencies resolve only from the given repository folders; nothing is
 * downloaded. Headless; they never initialize AWT/Swing.
 */
final class ProfileCommands {
  /** The capabilities this Architect installs. */
  static final Capabilities INSTALLED = ModelCommands.RUNTIME.capabilities();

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

  /**
   * Builds the sample model of a draft profile (docs/profile-definition.md): a diagram of each
   * entry type with every palette tool run once or twice, through the same recipes and checks as
   * the desktop and MCP. Prints what each tool did and the sample's findings; with {@code output}
   * writes the sample as a model (with the profile pinned) and with {@code svg} one SVG per
   * diagram. Exit 1 when the profile has errors or a tool could not run.
   */
  static int preview(
      Path dir, List<Path> repositories, Path output, Path svg, PrintStream out, PrintStream err) {
    var loaded = Profiles.load(dir, repositories, INSTALLED);
    loaded.problems().forEach(err::println);
    if (!loaded.ok()) {
      err.println("Cannot preview: the profile has errors; run 'profile validate' for details.");
      return ModelCommands.FAILED;
    }
    var runtime = ModelCommands.RUNTIME;
    var result =
        dev.architect.commands.generic.ProfilePreview.run(
            loaded.environment(), java.util.UUID::randomUUID, runtime.layouts());
    result.steps().forEach(out::println);
    result
        .sceneProblems()
        .forEach(
            (diagram, problems) ->
                problems.forEach(
                    p ->
                        out.println(
                            "scene "
                                + diagram
                                + " "
                                + p.code()
                                + " "
                                + p.view()
                                + ": "
                                + p.message())));
    result.findings().forEach(f -> out.println(f));
    if (output != null) {
      try (var store = dev.architect.storage.GenericStore.create(output, result.snapshot())) {
        out.println("Wrote the sample model to " + output);
      } catch (IllegalArgumentException | java.io.IOException e) {
        err.println("Cannot write the sample model: " + e.getMessage());
        return ModelCommands.FAILED;
      }
    }
    if (svg != null) {
      var used = new java.util.HashSet<String>();
      for (var id : result.diagrams()) {
        var diagram = result.snapshot().diagrams().get(id);
        var base = diagram.name().replaceAll("[^A-Za-z0-9._-]+", "-");
        var name = used.add(base) ? base : base + "-" + id;
        var file = svg.resolve(name + ".svg");
        var scene =
            dev.architect.diagrams.profile.ProfileScene.of(
                result.snapshot(), id, runtime.layouts());
        if (!ModelCommands.writeSvg(
            file, dev.architect.diagrams.profile.ProfileSvg.write(scene), err))
          return ModelCommands.FAILED;
        out.println("Exported diagram '" + diagram.name() + "' to " + file);
      }
    }
    long ran =
        result.steps().stream()
            .filter(st -> st.outcome() == dev.architect.commands.generic.ProfilePreview.Outcome.RAN)
            .count();
    out.println(
        "Preview of "
            + loaded.environment().root().key()
            + ": "
            + ran
            + " of "
            + result.steps().size()
            + " tool(s) ran, "
            + result.findings().size()
            + " finding(s)");
    return result.complete() ? ModelCommands.OK : ModelCommands.FAILED;
  }
}
