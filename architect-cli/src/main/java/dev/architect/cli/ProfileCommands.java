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

  /**
   * Upgrades a model's profile ({@code ProfileUpgrades}, {@code ProfileMigration}). Exit 0 when the
   * model was upgraded (or, with {@code dryRun}, could be), 1 when it is blocked or failed.
   */
  static int upgrade(
      Path dir,
      List<Path> repositories,
      String profile,
      String version,
      Path mappingFile,
      boolean dryRun,
      boolean json,
      PrintStream out,
      PrintStream err) {
    var runtime = ModelCommands.RUNTIME;
    var capabilities = runtime.capabilities();
    // A model of a project also upgrades to versions in the project's profile library.
    if (repositories.isEmpty()) repositories = dev.architect.project.Project.libraryFor(dir);
    Object mappingJson = null;
    if (mappingFile != null) {
      try {
        mappingJson =
            dev.architect.commands.generic.ProfileUpgrades.plain(
                StrictJson.parse(java.nio.file.Files.readAllBytes(mappingFile)));
      } catch (java.io.IOException | dev.architect.model.json.JsonSyntaxException e) {
        err.println("Cannot read the mapping " + mappingFile + ": " + e.getMessage());
        return ModelCommands.FAILED;
      }
    }
    try (var session =
        dev.architect.commands.generic.Session.open(
            dir,
            capabilities,
            runtime.checks(),
            java.util.UUID::randomUUID,
            dev.architect.commands.generic.Editor.DEFAULT_HISTORY_LIMIT)) {
      var editor = session.editor();
      var outcome =
          upgrade(editor, repositories, profile, version, mappingJson, dryRun, json, out, err);
      if (outcome != Upgrade.APPLIED) return outcome == Upgrade.FAILED ? ModelCommands.FAILED : 0;
      var saved = session.save();
      if (!json)
        out.println(
            "Saved: "
                + saved.written().size()
                + " file(s) written, "
                + saved.deleted().size()
                + " deleted");
      return ModelCommands.OK;
    } catch (dev.architect.storage.ModelNotWritableException e) {
      if (!dev.architect.commands.generic.ProfileUpgrades.needsLegacyLoad(e.diagnostics())) {
        e.diagnostics().stream().filter(Diagnostic::isError).forEach(err::println);
        err.println("Cannot upgrade a model with storage errors; fix them first.");
        return ModelCommands.FAILED;
      }
      return upgradeLegacy(
          dir, repositories, profile, version, mappingJson, dryRun, json, out, err);
    } catch (dev.architect.storage.ModelLockedException e) {
      err.println("Cannot upgrade: " + e.getMessage());
      return ModelCommands.FAILED;
    } catch (java.io.IOException e) {
      err.println(e.getMessage());
      return ModelCommands.FAILED;
    }
  }

  /** A model pinned to an unreleased bundled version: read only to migrate, then rewritten. */
  private static int upgradeLegacy(
      Path dir,
      List<Path> repositories,
      String profile,
      String version,
      Object mappingJson,
      boolean dryRun,
      boolean json,
      PrintStream out,
      PrintStream err) {
    var capabilities = ModelCommands.RUNTIME.capabilities();
    var load = dev.architect.storage.GenericReader.loadLegacy(dir, capabilities);
    if (load.snapshot() == null) {
      load.diagnostics().stream().filter(Diagnostic::isError).forEach(err::println);
      err.println("Cannot upgrade a model with storage errors; fix them first.");
      return ModelCommands.FAILED;
    }
    if (!json)
      load.diagnostics().stream()
          .filter(d -> d.code().equals("LEGACY_BUNDLED_PACKAGE"))
          .forEach(d -> out.println("Note: " + d.message()));
    var editor = new dev.architect.commands.generic.Editor(load.snapshot());
    var outcome =
        upgrade(editor, repositories, profile, version, mappingJson, dryRun, json, out, err);
    if (outcome != Upgrade.APPLIED) return outcome == Upgrade.FAILED ? ModelCommands.FAILED : 0;
    try {
      var saved =
          dev.architect.storage.GenericStore.replace(dir, editor.state().snapshot(), capabilities);
      if (!json)
        out.println(
            "Saved: "
                + saved.written().size()
                + " file(s) written, "
                + saved.deleted().size()
                + " deleted");
      return ModelCommands.OK;
    } catch (java.io.IOException | IllegalArgumentException e) {
      err.println("Cannot save the upgraded model: " + e.getMessage());
      return ModelCommands.FAILED;
    }
  }

  private enum Upgrade {
    APPLIED,
    PREVIEWED,
    FAILED
  }

  private static Upgrade upgrade(
      dev.architect.commands.generic.Editor editor,
      List<Path> repositories,
      String profile,
      String version,
      Object mappingJson,
      boolean dryRun,
      boolean json,
      PrintStream out,
      PrintStream err) {
    var snapshot = editor.state().snapshot();
    var capabilities = ModelCommands.RUNTIME.capabilities();
    dev.architect.commands.generic.ProfileUpgrades.Target target;
    var folder = profile == null ? null : Path.of(profile);
    if (folder != null
        && java.nio.file.Files.isRegularFile(
            folder.resolve(dev.architect.profiles.ProfileManifest.FILE))) {
      if (version != null) {
        err.println("--to selects a version of a profile ID, not of a profile folder");
        return Upgrade.FAILED;
      }
      target =
          dev.architect.commands.generic.ProfileUpgrades.targetFolder(
              snapshot, capabilities, repositories, folder);
    } else {
      dev.architect.model.generic.ProfileId id = null;
      if (profile != null)
        try {
          id = new dev.architect.model.generic.ProfileId(profile);
        } catch (IllegalArgumentException e) {
          err.println("Neither a profile folder nor a profile ID: " + profile);
          return Upgrade.FAILED;
        }
      target =
          dev.architect.commands.generic.ProfileUpgrades.target(
              snapshot, capabilities, repositories, id, version);
    }
    if (!target.found()) {
      var current =
          target.loaded() == null && target.problem().startsWith("The model already uses");
      (current ? out : err).println(target.problem());
      return current ? Upgrade.PREVIEWED : Upgrade.FAILED;
    }
    dev.architect.commands.generic.MigrateRecords.Mapping mapping;
    try {
      mapping =
          dev.architect.commands.generic.ProfileUpgrades.mapping(
              mappingJson, target.loaded().environment());
    } catch (IllegalArgumentException e) {
      err.println("Invalid mapping: " + e.getMessage());
      return Upgrade.FAILED;
    }
    var plan =
        dev.architect.commands.generic.ProfileMigration.plan(
            editor, target.loaded().environment(), mapping, ModelCommands.RUNTIME.capabilities());
    if (json) {
      var report = dev.architect.commands.generic.ProfileUpgrades.report(plan, snapshot);
      report.put("dryRun", dryRun);
      report.put("applied", plan.ok() && !dryRun);
      out.print(
          new String(
              StrictJson.write(dev.architect.commands.generic.ProfileUpgrades.json(report)),
              StandardCharsets.UTF_8));
    } else
      dev.architect.commands.generic.ProfileUpgrades.text(plan, snapshot).forEach(out::println);
    if (!plan.ok()) {
      if (!json) out.println("Nothing was changed.");
      return Upgrade.FAILED;
    }
    if (dryRun) {
      if (!json) out.println("Dry run: nothing was changed.");
      return Upgrade.PREVIEWED;
    }
    var result = dev.architect.commands.generic.ProfileMigration.apply(editor, plan);
    if (!json) out.println("Applied: " + result.transaction().label());
    return Upgrade.APPLIED;
  }
}
