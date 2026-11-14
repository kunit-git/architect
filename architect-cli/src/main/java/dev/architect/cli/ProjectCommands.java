package dev.architect.cli;

import dev.architect.model.Diagnostic;
import dev.architect.model.generic.ProfileId;
import dev.architect.profiles.Profiles;
import dev.architect.project.Project;
import dev.architect.project.ProjectException;
import dev.architect.project.ProjectValidation;
import dev.architect.storage.GenericReader;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.*;
import java.util.*;

/**
 * Project commands (docs/projects.md): create a project, add models (imported or new) and profile
 * versions, list and validate it. Headless; model commands keep working on model folders.
 */
final class ProjectCommands {
  private ProjectCommands() {}

  static final String USAGE =
      "Usage: java -jar architect.jar project init <dir> [--name <name>]\n"
          + "       java -jar architect.jar project import <project> <model-dir>\n"
          + "       java -jar architect.jar project new <project> --name <name> [--profile <dir|id>]\n"
          + "       java -jar architect.jar project add-profile <project> <profile-dir>\n"
          + "       java -jar architect.jar project list|validate <project>";

  static int run(String[] args, PrintStream out, PrintStream err) {
    if (args.length < 3) return usage(err);
    var positional = new ArrayList<String>();
    String name = null, profile = null;
    for (int i = 2; i < args.length; i++) {
      switch (args[i]) {
        case "--name" -> {
          if (name != null || i + 1 >= args.length) return usage(err);
          name = args[++i];
        }
        case "--profile" -> {
          if (profile != null || i + 1 >= args.length) return usage(err);
          profile = args[++i];
        }
        default -> {
          if (args[i].startsWith("--")) return usage(err);
          positional.add(args[i]);
        }
      }
    }
    var command = args[1];
    var expected =
        switch (command) {
          case "init", "list", "validate", "new" -> 1;
          case "import", "add-profile" -> 2;
          default -> -1;
        };
    if (expected != positional.size()) return usage(err);
    if (profile != null && !command.equals("new")) return usage(err);
    if (name != null && !(command.equals("new") || command.equals("init"))) return usage(err);
    if (command.equals("new") && name == null) return usage(err);
    var dir = Path.of(positional.getFirst());
    try {
      return switch (command) {
        case "init" -> init(dir, name, out);
        case "import" -> importModel(Project.open(dir), Path.of(positional.get(1)), out);
        case "new" -> newModel(Project.open(dir), name, profile, out, err);
        case "add-profile" -> addProfile(Project.open(dir), Path.of(positional.get(1)), out);
        case "list" -> list(Project.open(dir), out);
        default -> validate(Project.open(dir), out);
      };
    } catch (ProjectException e) {
      err.println(e.code() + ": " + e.getMessage());
      return ModelCommands.FAILED;
    } catch (IOException | IllegalArgumentException e) {
      err.println(e.getMessage());
      return ModelCommands.FAILED;
    }
  }

  private static int usage(PrintStream err) {
    err.println(USAGE);
    return Architect.USAGE;
  }

  static int init(Path dir, String name, PrintStream out) throws IOException {
    var abs = dir.toAbsolutePath().normalize();
    var project = Project.create(abs, name != null ? name : String.valueOf(abs.getFileName()));
    out.println("Created project '" + project.name() + "' in " + project.root());
    return ModelCommands.OK;
  }

  static int importModel(Project project, Path model, PrintStream out) throws IOException {
    var imported = project.importModel(model, ModelCommands.RUNTIME.capabilities());
    out.println("Imported " + model + " as " + imported.model().path());
    for (var p : imported.addedProfiles()) out.println("Added profile " + p + " to the library");
    return ModelCommands.OK;
  }

  /**
   * A model from a bundled profile ID, a library profile ID (newest version) or a profile folder.
   */
  static int newModel(
      Project project, String name, String profile, PrintStream out, PrintStream err)
      throws IOException {
    var capabilities = ModelCommands.RUNTIME.capabilities();
    Profiles.Loaded loaded;
    if (profile == null) loaded = ModelCommands.load(Path.of("org.architect.uml"), List.of());
    else if (Files.isDirectory(Path.of(profile)))
      loaded = Profiles.load(Path.of(profile), project.repositories(), capabilities);
    else {
      ProfileId id;
      try {
        id = new ProfileId(profile);
      } catch (IllegalArgumentException e) {
        err.println("No profile folder or ID " + profile);
        return ModelCommands.FAILED;
      }
      var library = project.profiles().repository().versions(id);
      loaded =
          library.isEmpty()
              ? ModelCommands.load(Path.of(profile), project.repositories())
              : Profiles.compile(library.getLast(), project.profiles().repository(), capabilities);
    }
    if (!loaded.ok()) {
      loaded.problems().stream().filter(Diagnostic::isError).forEach(err::println);
      err.println("Cannot create the model: the profile has errors");
      return ModelCommands.FAILED;
    }
    var created = project.createModel(name, loaded.environment());
    out.println(
        "Created model '"
            + name
            + "' ("
            + created.model().id()
            + ") selecting "
            + loaded.environment().root().key()
            + " in "
            + created.model().path());
    for (var p : created.addedProfiles()) out.println("Added profile " + p + " to the library");
    return ModelCommands.OK;
  }

  static int addProfile(Project project, Path dir, PrintStream out) throws IOException {
    var before = project.profiles().repository().all().size();
    var p = project.addProfile(dir, ModelCommands.RUNTIME.capabilities());
    var added = Project.open(project.root()).profiles().repository().all().size() > before;
    out.println(
        added
            ? "Added profile " + p.key() + " to the library"
            : "The library already has " + p.key());
    return ModelCommands.OK;
  }

  static int list(Project project, PrintStream out) {
    var capabilities = ModelCommands.RUNTIME.capabilities();
    out.println("Project '" + project.name() + "' (" + project.manifest().id() + ")");
    out.println("Models:");
    if (project.models().isEmpty()) out.println("  (none)");
    for (var m : project.models()) {
      var load = GenericReader.load(project.folder(m), capabilities);
      var detail =
          load.snapshot() == null
              ? "cannot be read; run 'project validate'"
              : load.snapshot().manifest().profile() + "@" + load.snapshot().manifest().version();
      out.println("  " + m.path() + "  " + project.name(m, capabilities) + "  " + detail);
    }
    out.println("Profiles:");
    var library = project.profiles().repository().all();
    if (library.isEmpty()) out.println("  (none)");
    for (var p : library) out.println("  " + p.key() + "  " + p.manifest().label());
    project.diagnostics().forEach(out::println);
    return project.diagnostics().stream().anyMatch(Diagnostic::isError)
        ? ModelCommands.FAILED
        : ModelCommands.OK;
  }

  static int validate(Project project, PrintStream out) {
    var result =
        ProjectValidation.validate(
            project, ModelCommands.RUNTIME.capabilities(), ModelCommands.RUNTIME.checks());
    result.project().forEach(out::println);
    result.profiles().forEach(out::println);
    result
        .models()
        .forEach(
            (path, diagnostics) -> {
              long errors = diagnostics.stream().filter(Diagnostic::isError).count();
              out.println(
                  path
                      + ": "
                      + errors
                      + " error(s), "
                      + (diagnostics.size() - errors)
                      + " warning(s)");
              diagnostics.stream().filter(Diagnostic::isError).forEach(d -> out.println("  " + d));
            });
    out.println(
        "Project '"
            + project.name()
            + "': "
            + result.errors()
            + " error(s), "
            + result.warnings()
            + " warning(s)");
    return result.hasErrors() ? ModelCommands.FAILED : ModelCommands.OK;
  }
}
