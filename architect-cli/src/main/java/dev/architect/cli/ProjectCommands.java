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
          + "       java -jar architect.jar project list|validate|refresh-references <project>\n"
          + "       java -jar architect.jar project upgrade <project> --profile <id> [--to <version> |"
          + " <profile-id>[@<version>]]"
          + " [--mapping <file.json>] [--dry-run] [--json]\n"
          + "       java -jar architect.jar project edit-profile <project> <edits.json> --profile <id>"
          + " [--from <version>] [--to <version>] [--dry-run]\n"
          + "       java -jar architect.jar project remove <project> <model> [--move-to <dir>]"
          + " [--force]";

  static int run(String[] args, PrintStream out, PrintStream err) {
    if (args.length < 3) return usage(err);
    var positional = new ArrayList<String>();
    String name = null, profile = null, version = null, from = null;
    Path mapping = null, moveTo = null;
    boolean dryRun = false, json = false, force = false;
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
        case "--to" -> {
          if (version != null || i + 1 >= args.length) return usage(err);
          version = args[++i];
        }
        case "--from" -> {
          if (from != null || i + 1 >= args.length) return usage(err);
          from = args[++i];
        }
        case "--mapping" -> {
          if (mapping != null || i + 1 >= args.length) return usage(err);
          mapping = Path.of(args[++i]);
        }
        case "--move-to" -> {
          if (moveTo != null || i + 1 >= args.length) return usage(err);
          moveTo = Path.of(args[++i]);
        }
        case "--force" -> {
          if (force) return usage(err);
          force = true;
        }
        case "--dry-run" -> {
          if (dryRun) return usage(err);
          dryRun = true;
        }
        case "--json" -> {
          if (json) return usage(err);
          json = true;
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
          case "init", "list", "validate", "new", "upgrade", "refresh-references" -> 1;
          case "import", "add-profile", "edit-profile", "remove" -> 2;
          default -> -1;
        };
    if (expected != positional.size()) return usage(err);
    var upgrade = command.equals("upgrade");
    var edit = command.equals("edit-profile");
    if (profile != null && !(command.equals("new") || upgrade || edit)) return usage(err);
    if ((upgrade || edit) && profile == null) return usage(err);
    if (from != null && !edit) return usage(err);
    if ((moveTo != null || force) && !command.equals("remove")) return usage(err);
    if (edit && (mapping != null || json)) return usage(err);
    if (!upgrade && !edit && (version != null || mapping != null || dryRun || json))
      return usage(err);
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
        case "refresh-references" -> refreshReferences(Project.open(dir), out);
        case "edit-profile" ->
            editProfile(
                Project.open(dir),
                Path.of(positional.get(1)),
                profile,
                from,
                version,
                dryRun,
                out,
                err);
        case "remove" -> remove(Project.open(dir), positional.get(1), moveTo, force, out, err);
        case "upgrade" ->
            upgrade(Project.open(dir), profile, version, mapping, dryRun, json, out, err);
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

  private static boolean isVersion(String text) {
    try {
      dev.architect.model.generic.Version.parse(text);
      return true;
    } catch (IllegalArgumentException e) {
      return false;
    }
  }

  /** Upgrades every model of a profile; exit 1 when any model is blocked or failed. */
  static int upgrade(
      Project project,
      String profile,
      String version,
      Path mappingFile,
      boolean dryRun,
      boolean json,
      PrintStream out,
      PrintStream err)
      throws IOException {
    ProfileId id;
    try {
      id = new ProfileId(profile);
    } catch (IllegalArgumentException e) {
      err.println("Not a profile ID: " + profile);
      return ModelCommands.FAILED;
    }
    // --to is a version of the profile, or another profile's ID (optionally @version) that extends
    // it or that it extends.
    ProfileId target = null;
    if (version != null && !isVersion(version)) {
      int at = version.lastIndexOf('@');
      var targetText = at > 0 ? version.substring(0, at) : version;
      version = at > 0 ? version.substring(at + 1) : null;
      try {
        target = new ProfileId(targetText);
      } catch (IllegalArgumentException e) {
        err.println("Neither a version nor a profile ID: " + targetText);
        return ModelCommands.FAILED;
      }
    }
    Object mapping = null;
    if (mappingFile != null)
      try {
        mapping =
            dev.architect.commands.generic.ProfileUpgrades.plain(
                dev.architect.model.json.StrictJson.parse(Files.readAllBytes(mappingFile)));
      } catch (dev.architect.model.json.JsonSyntaxException e) {
        err.println("Cannot read the mapping " + mappingFile + ": " + e.getMessage());
        return ModelCommands.FAILED;
      }
    var results =
        dev.architect.project.ProjectUpgrade.run(
            project,
            id,
            target,
            version,
            mapping,
            !dryRun,
            ModelCommands.RUNTIME.capabilities(),
            ModelCommands.RUNTIME.checks());
    var bad =
        results.stream()
            .anyMatch(
                r ->
                    r.status() == dev.architect.project.ProjectUpgrade.Status.BLOCKED
                        || r.status() == dev.architect.project.ProjectUpgrade.Status.FAILED);
    if (json) {
      var list = new ArrayList<Object>();
      for (var r : results) {
        var m = new LinkedHashMap<String, Object>();
        m.put("model", r.model().id().toString());
        m.put("path", r.model().path());
        m.put("name", r.name());
        m.put("status", r.status().name().toLowerCase(Locale.ROOT));
        if (!r.message().isEmpty()) m.put("message", r.message());
        if (r.plan() != null)
          m.put(
              "plan", dev.architect.commands.generic.ProfileUpgrades.report(r.plan(), r.before()));
        list.add(m);
      }
      var root = new LinkedHashMap<String, Object>();
      root.put("profile", profile);
      root.put("dryRun", dryRun);
      root.put("models", list);
      out.print(
          new String(
              dev.architect.model.json.StrictJson.write(
                  dev.architect.commands.generic.ProfileUpgrades.json(root)),
              java.nio.charset.StandardCharsets.UTF_8));
    } else {
      if (results.isEmpty())
        out.println("No model of project '" + project.name() + "' uses " + profile);
      else {
        out.println(
            (dryRun ? "Dry run: upgrade of " : "Upgrade of ")
                + profile
                + " in project '"
                + project.name()
                + "':");
        dev.architect.project.ProjectUpgrade.text(results).forEach(out::println);
        if (bad)
          out.println(
              "Blocked or failed models were not changed; see 'profile upgrade <model> --dry-run'"
                  + " and pass a --mapping.");
      }
    }
    return bad ? ModelCommands.FAILED : ModelCommands.OK;
  }

  /**
   * Applies an edit file to a library profile and adds the result as its next version; without
   * {@code --to}, the version is raised by the impact (next major for a breaking change, else next
   * minor). Exit 1 when the edited profile has errors.
   */
  static int editProfile(
      Project project,
      Path editsFile,
      String profile,
      String from,
      String to,
      boolean dryRun,
      PrintStream out,
      PrintStream err)
      throws IOException {
    var capabilities = ModelCommands.RUNTIME.capabilities();
    ProfileId id;
    try {
      id = new ProfileId(profile);
    } catch (IllegalArgumentException e) {
      err.println("Not a profile ID: " + profile);
      return ModelCommands.FAILED;
    }
    dev.architect.profiles.ProfileDraft draft;
    try {
      var edits =
          dev.architect.profiles.ProfileEdit.parse(
              dev.architect.model.json.StrictJson.parse(Files.readAllBytes(editsFile)));
      draft =
          project
              .draftProfile(
                  id, from == null ? null : dev.architect.model.generic.Version.parse(from))
              .apply(edits);
      if (to != null)
        draft =
            draft.apply(
                new dev.architect.profiles.ProfileEdit.SetVersion(
                    dev.architect.model.generic.Version.parse(to)));
    } catch (dev.architect.model.json.JsonSyntaxException e) {
      err.println("Cannot read the edits " + editsFile + ": " + e.getMessage());
      return ModelCommands.FAILED;
    } catch (dev.architect.profiles.ProfileEditException e) {
      err.println(e.code() + ": " + e.getMessage());
      return ModelCommands.FAILED;
    }
    var checked = project.checkProfile(draft, capabilities);
    if (to == null
        && checked.diff() != null
        && draft.version().compareTo(draft.base().version()) <= 0) {
      draft =
          draft.apply(
              new dev.architect.profiles.ProfileEdit.SetVersion(draft.next(checked.impact())));
      checked = project.checkProfile(draft, capabilities);
    }
    checked.problems().forEach(out::println);
    if (!checked.ok()) {
      err.println("The edited profile has errors; nothing was added");
      return ModelCommands.FAILED;
    }
    out.println(
        "Edited "
            + id
            + " "
            + draft.base().version()
            + " → "
            + draft.version()
            + " ("
            + checked.impact().name().toLowerCase(Locale.ROOT)
            + ")");
    for (var c : checked.diff().changes()) out.println("  " + c);
    if (dryRun) {
      out.println("Dry run: nothing was added to the library");
      return ModelCommands.OK;
    }
    project.publishProfile(draft, capabilities);
    out.println("Added profile " + id + "@" + draft.version() + " to the library");
    var results =
        dev.architect.project.ProjectUpgrade.run(
            project,
            id,
            draft.version().toString(),
            null,
            false,
            capabilities,
            ModelCommands.RUNTIME.checks());
    if (!results.isEmpty()) {
      out.println("Models of " + id + ":");
      dev.architect.project.ProjectUpgrade.text(results).forEach(out::println);
      out.println(
          "Upgrade them with 'project upgrade "
              + project.root()
              + " --profile "
              + id
              + " --to "
              + draft.version()
              + "'");
    }
    return ModelCommands.OK;
  }

  /**
   * Removes a model (by ID, folder or name) from the project, deleting its folder or moving it out
   * with {@code --move-to}. Refused without {@code --force} while other models reference it.
   */
  static int remove(
      Project project, String key, Path moveTo, boolean force, PrintStream out, PrintStream err)
      throws IOException {
    var capabilities = ModelCommands.RUNTIME.capabilities();
    var entry = project.find(key, capabilities);
    if (entry.isEmpty()) {
      err.println("No single model '" + key + "' in project '" + project.name() + "'");
      return ModelCommands.FAILED;
    }
    var name = project.name(entry.get(), capabilities);
    var dependents =
        dev.architect.project.ProjectReferences.dependents(project, entry.get().id(), capabilities);
    if (!dependents.isEmpty()) {
      (force ? out : err).println("Other models reference or show elements of '" + name + "':");
      dependents.forEach(d -> (force ? out : err).println("  " + d));
      if (!force) {
        err.println(
            "Nothing was removed; pass --force to remove it anyway (their references become"
                + " UNRESOLVED_MODEL_REFERENCE warnings)");
        return ModelCommands.FAILED;
      }
    }
    project.removeModel(entry.get().id(), moveTo);
    out.println(
        "Removed model '"
            + name
            + "' ("
            + entry.get().path()
            + ")"
            + (moveTo == null ? "; its folder was deleted" : "; moved to " + moveTo));
    return ModelCommands.OK;
  }

  /** Refreshes every model's references to other models; exit 1 when a model failed. */
  static int refreshReferences(Project project, PrintStream out) {
    var results =
        dev.architect.project.ProjectReferences.refresh(
            project, ModelCommands.RUNTIME.capabilities(), ModelCommands.RUNTIME.checks());
    if (results.isEmpty())
      out.println("No model of project '" + project.name() + "' references other models");
    results.forEach(out::println);
    return results.stream()
            .anyMatch(
                r -> r.status() == dev.architect.project.ProjectReferences.Refreshed.Status.FAILED)
        ? ModelCommands.FAILED
        : ModelCommands.OK;
  }
}
