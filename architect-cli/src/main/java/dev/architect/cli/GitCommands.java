package dev.architect.cli;

import dev.architect.git.*;
import dev.architect.model.Diagnostic;
import dev.architect.model.json.JsonSyntaxException;
import dev.architect.model.json.JsonValue;
import dev.architect.model.json.StrictJson;
import dev.architect.profiles.model.Names;
import dev.architect.project.Project;
import dev.architect.project.ProjectException;
import dev.architect.project.ProjectManifest;
import dev.architect.storage.*;
import dev.architect.validation.SnapshotValidator;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/**
 * Headless semantic review and merge commands. They never initialize AWT/Swing and never create
 * commits or change history; {@code resolve} stages the resolved model files like {@code git add}.
 */
final class GitCommands {
  static final int OK = 0;
  static final int FAILED = 1;

  private GitCommands() {}

  /** Environment for Git; tests isolate the user's configuration through it. */
  static Map<String, String> gitEnvironment = Map.of();

  // ---- diff and review --------------------------------------------------------------------

  /** Semantic differences between two model directories. Exit 0 always when both are readable. */
  static int diff(Path before, Path after, boolean json, PrintStream out, PrintStream err) {
    var a = readGeneric(before, "old", err);
    var b = readGeneric(after, "new", err);
    if (a == null || b == null) return FAILED;
    if (!a.modelId().equals(b.modelId())) {
      err.println("The directories hold different models (model IDs differ).");
      return FAILED;
    }
    print(GenericDiff.between(a, b), json, out);
    return OK;
  }

  /**
   * Semantic review of a model in Git: from a revision (default HEAD) to another revision, or to
   * the work tree when no second revision is given.
   */
  static int review(
      Path dir, String from, String to, boolean json, PrintStream out, PrintStream err) {
    if (!ModelCommands.formatTwo(dir, err)) return FAILED;
    try {
      var git = Git.open(dir, gitEnvironment);
      var a = genericRevision(git, from == null ? "HEAD" : from, err);
      if (a == null) return FAILED;
      var b = to == null ? readGeneric(dir, "work tree", err) : genericRevision(git, to, err);
      if (b == null) return FAILED;
      print(GenericDiff.between(a, b), json, out);
      return OK;
    } catch (IOException e) {
      err.println(e.getMessage());
      return FAILED;
    }
  }

  private static void print(GenericDiff diff, boolean json, PrintStream out) {
    if (json) out.print(new String(StrictJson.write(diff.toJson()), StandardCharsets.UTF_8));
    else diff.lines().forEach(out::println);
  }

  // ---- three-way merge of directories -----------------------------------------------------

  /**
   * Merges three model directories into an absent or empty output directory. With conflicts nothing
   * is written; an invalid merged model is written for inspection and fails.
   */
  static int merge(
      Path base, Path ours, Path theirs, Path output, PrintStream out, PrintStream err) {
    return mergeGeneric(base, ours, theirs, output, out, err);
  }

  private static int mergeGeneric(
      Path base, Path ours, Path theirs, Path output, PrintStream out, PrintStream err) {
    var b = readGeneric(base, "base", err);
    var o = readGeneric(ours, "ours", err);
    var t = readGeneric(theirs, "theirs", err);
    if (b == null || o == null || t == null) return FAILED;
    GenericMerge.Result result;
    try {
      result = GenericMerge.merge(b, o, t, new SnapshotValidator());
    } catch (IllegalArgumentException e) {
      err.println(e.getMessage());
      return FAILED;
    }
    if (!result.decisions().isEmpty()) {
      GenericConflictSession.lines(result).forEach(out::println);
      err.println("Not merged: resolve the conflicts (nothing was written).");
      return FAILED;
    }
    GenericMerge.Resolved merged;
    try {
      merged = result.resolve(Map.of());
    } catch (GenericMerge.ResolutionException e) {
      throw new IllegalStateException(e);
    }
    try (var store = GenericStore.create(output, merged.snapshot())) {
      // Created with the merged content.
    } catch (IOException | IllegalArgumentException e) {
      err.println("Cannot write " + output + ": " + e.getMessage());
      return FAILED;
    }
    return reportResolved(merged, "Merged into " + output, out);
  }

  private static int reportResolved(GenericMerge.Resolved merged, String done, PrintStream out) {
    out.println(done);
    var introduced = new HashSet<>(merged.introduced());
    for (var f : merged.findings())
      out.println((introduced.contains(f) ? "merge " : "") + f.diagnostic());
    long errors = merged.findings().stream().filter(f -> f.diagnostic().isError()).count();
    out.println(
        errors
            + " error(s), "
            + (merged.findings().size() - errors)
            + " warning(s); "
            + merged.introduced().size()
            + " introduced by the merge");
    return merged.valid() ? OK : FAILED;
  }

  // ---- Git merge driver -------------------------------------------------------------------

  /**
   * Git merge driver: {@code merge-driver %O %A %B %L %P}. Writes the result over the "ours" file
   * and exits 0 when clean, 1 with conflict markers otherwise.
   */
  static int mergeDriver(String[] args, PrintStream err) {
    if (args.length != 6) {
      err.println("Usage: java -jar architect.jar merge-driver %O %A %B %L %P");
      return Architect.USAGE;
    }
    try {
      var base = Files.readAllBytes(Path.of(args[1]));
      var ours = Path.of(args[2]);
      var theirs = Files.readAllBytes(Path.of(args[3]));
      int markers = Integer.parseInt(args[4]);
      if (isProjectFile(args[5]))
        return mergeProjectFile(args[5], base, ours, theirs, markers, err);
      var result =
          RecordMergeDriver.merge(args[5], base, Files.readAllBytes(ours), theirs, markers);
      Files.write(ours, result.bytes());
      if (!result.clean())
        err.println(
            "architect: conflict in " + args[5] + ": " + String.join(", ", result.conflicts()));
      return result.clean() ? OK : FAILED;
    } catch (IOException | NumberFormatException e) {
      err.println("architect merge-driver: " + e.getMessage());
      return 2;
    }
  }

  static boolean isProjectFile(String path) {
    return path.equals(ProjectManifest.FILE) || path.endsWith("/" + ProjectManifest.FILE);
  }

  /** The merge driver for a project file: merged by model, or the whole file between markers. */
  private static int mergeProjectFile(
      String path, byte[] base, Path ours, byte[] theirs, int markers, PrintStream err)
      throws IOException {
    var mine = Files.readAllBytes(ours);
    try {
      Files.write(ours, ProjectManifest.merge(base, mine, theirs).bytes());
      return OK;
    } catch (ProjectException e) {
      var out = new StringBuilder();
      out.append("<".repeat(markers)).append(" ours\n").append(text(mine));
      out.append("|".repeat(markers)).append(" base\n").append(text(base));
      out.append("=".repeat(markers)).append('\n').append(text(theirs));
      out.append(">".repeat(markers)).append(" theirs\n");
      Files.writeString(ours, out, StandardCharsets.UTF_8);
      err.println("architect: conflict in " + path + ": " + e.getMessage());
      return FAILED;
    }
  }

  private static String text(byte[] bytes) {
    var s = new String(bytes, StandardCharsets.UTF_8);
    return s.isEmpty() || s.endsWith("\n") ? s : s + "\n";
  }

  /**
   * Installs or removes the repository-local merge driver for a model directory, or for every model
   * of a project and its project file.
   */
  static int setup(Path dir, boolean remove, String command, PrintStream out, PrintStream err) {
    try {
      var git = Git.open(dir, gitEnvironment);
      if (remove) {
        out.println(
            MergeDriverSetup.remove(git)
                ? "Removed the Architect merge driver from this repository."
                : "The Architect merge driver was not installed.");
        return OK;
      }
      var launcher = command != null ? command : launcher();
      if (launcher == null) {
        err.println(
            "Cannot tell how Architect was started; give the command with --command, for example"
                + " --command 'java -jar /path/to/architect.jar'");
        return Architect.USAGE;
      }
      var change =
          Project.isProject(dir)
              ? MergeDriverSetup.installProject(git, launcher)
              : MergeDriverSetup.install(git, launcher);
      out.println("Configured merge driver 'architect' in this repository's .git/config:");
      out.println("  " + change.driverCommand());
      out.println("Added to " + change.attributesFile() + ":");
      change.attributes().forEach(a -> out.println("  " + a));
      out.println("Nothing global or tracked was changed. Undo with: git-setup <dir> --remove");
      return OK;
    } catch (IOException e) {
      err.println(e.getMessage());
      return FAILED;
    }
  }

  /** A shell-quoted Java/JAR command when running from a JAR, else null. */
  static String launcher() {
    try {
      var source = Architect.class.getProtectionDomain().getCodeSource();
      if (source == null) return null;
      var jar = Path.of(source.getLocation().toURI());
      if (!jar.toString().endsWith(".jar")) return null;
      var java = ProcessHandle.current().info().command().orElse("java").replace('\\', '/');
      return quote(java) + " -jar " + quote(jar.toAbsolutePath().toString().replace('\\', '/'));
    } catch (Exception e) {
      return null;
    }
  }

  private static String quote(String s) {
    // Git executes drivers through sh, including on Windows. Single quotes also survive the
    // Windows native argument parsing when this entire command is passed to git config.
    return "'" + s.replace("'", "'\\''") + "'";
  }

  // ---- repository status and conflict resolution ------------------------------------------

  static int status(Path dir, PrintStream out, PrintStream err) {
    if (Project.isProject(dir)) return projectStatus(dir, out, err);
    try {
      var git = Git.open(dir, gitEnvironment);
      var status = git.status();
      out.println("Repository: " + git.workTree());
      out.println(
          "Model: " + (git.modelPrefix().isEmpty() ? "(repository root)" : git.modelPrefix()));
      out.println("Branch: " + status.state().summary());
      if (status.state().inputs() != null)
        status.state().inputs().explanation().forEach(out::println);
      out.println("Model files: " + status.modelFiles().size() + " changed");
      var current = GenericReader.load(dir, Installation.RUNTIME.capabilities()).snapshot();
      for (var f : status.modelFiles()) out.println("  " + line(f, current));
      out.println("Other files: " + status.otherFiles().size() + " changed");
      for (var f : status.otherFiles()) out.println("  " + line(f, null));
      if (!status.unmerged().isEmpty())
        out.println(
            status.unmerged().size()
                + " path(s) have conflicts: run 'conflicts' to see them by element.");
      return OK;
    } catch (IOException e) {
      err.println(e.getMessage());
      return FAILED;
    }
  }

  /** The model folders of a project, named, for {@link Git#projectStatus}. */
  private static List<Git.ModelFolder> folders(Project project) {
    var capabilities = Installation.RUNTIME.capabilities();
    var out = new ArrayList<Git.ModelFolder>();
    for (var entry : project.models())
      out.add(new Git.ModelFolder(entry.path(), entry.id(), project.name(entry, capabilities)));
    return out;
  }

  private static int projectStatus(Path dir, PrintStream out, PrintStream err) {
    try {
      var project = Project.open(dir);
      var git = Git.open(dir, gitEnvironment);
      var status = git.projectStatus(folders(project));
      out.println("Repository: " + git.workTree());
      out.println(
          "Project: "
              + project.name()
              + " ("
              + (status.prefix().isEmpty() ? "repository root" : status.prefix())
              + ")");
      out.println("Branch: " + status.state().summary());
      if (status.state().inputs() != null)
        status.state().inputs().explanation().forEach(out::println);
      for (var m : status.models()) {
        var current =
            m.separate()
                ? null
                : GenericReader.load(dir.resolve(m.folder()), Installation.RUNTIME.capabilities())
                    .snapshot();
        out.println(
            "Model "
                + m.name()
                + " ("
                + m.folder()
                + "): "
                + m.files().size()
                + " changed"
                + (m.separate()
                    ? "; a Git repository of its own (" + m.ownRepository() + "), commit there"
                    : ""));
        for (var f : m.files()) out.println("  " + line(f, current));
      }
      out.println("Project files: " + status.projectFiles().size() + " changed");
      for (var f : status.projectFiles()) out.println("  " + line(f, null));
      out.println("Outside the project: " + status.outsideFiles().size() + " changed");
      for (var f : status.outsideFiles()) out.println("  " + line(f, null));
      if (!status.unmerged().isEmpty())
        out.println(
            status.unmerged().size()
                + " path(s) have conflicts: run 'conflicts' on the project to see them.");
      return OK;
    } catch (IOException | ProjectException e) {
      err.println(e.getMessage());
      return FAILED;
    }
  }

  private static String line(
      RepositoryStatus.FileStatus f, dev.architect.profiles.model.Snapshot current) {
    var what = f.description() + (f.staged() ? ", staged" : "");
    var label = "";
    if (f.record() != null && current != null) {
      var id = f.record().id();
      switch (f.record().type()) {
        case ELEMENT -> {
          if (current.contains(id))
            label = "  " + Names.kind(current, id) + " " + Names.qualified(current, id);
        }
        case DIAGRAM -> {
          if (current.diagrams().containsKey(id)) label = "  diagram " + Names.name(current, id);
        }
        default -> {}
      }
    } else if (f.modelPath() != null && f.modelPath().startsWith(GenericLayout.PROFILES + "/"))
      label = "  profile";
    return String.format("%-22s %s%s", what, f.path(), label);
  }

  static int conflicts(Path dir, PrintStream out, PrintStream err) {
    if (Project.isProject(dir)) return projectConflicts(dir, out, err);
    if (!ModelCommands.formatTwo(dir, err)) return FAILED;
    try {
      var session =
          GenericConflictSession.start(
              Git.open(dir, gitEnvironment), Installation.RUNTIME.capabilities());
      session.inputs().explanation().forEach(out::println);
      session.lines().forEach(out::println);
      return session.result().decisions().isEmpty() ? OK : FAILED;
    } catch (IOException e) {
      err.println(e.getMessage());
      return FAILED;
    }
  }

  /**
   * The conflicts of a project: the project file and other project files, then each conflicted
   * model with its conflicts by element. Exit 0 when there are none.
   */
  private static int projectConflicts(Path dir, PrintStream out, PrintStream err) {
    try {
      var git = Git.open(dir, gitEnvironment);
      var manifest = git.repositoryPath(ProjectManifest.FILE);
      var unmerged = git.status().unmerged();
      if (unmerged.isEmpty()) {
        out.println("No conflicts.");
        return OK;
      }
      if (unmerged.stream().anyMatch(f -> f.path().equals(manifest))) {
        // The models cannot be listed until the project file reads again.
        out.println(
            ProjectManifest.FILE + ": conflicted; 'resolve " + dir + "' merges it by model");
        return FAILED;
      }
      var project = Project.open(dir);
      var status = git.projectStatus(folders(project));
      for (var f : status.conflictedProjectFiles())
        out.println(status.projectPath(f) + ": conflicted; resolve it with your Git client");
      for (var f : status.outsideFiles())
        if (f.unmerged()) out.println(f.path() + ": conflicted, outside the project");
      for (var m : status.conflictedModels()) {
        out.println();
        out.println(
            "Model " + m.name() + " (" + m.folder() + "): resolve " + dir.resolve(m.folder()));
        var session =
            GenericConflictSession.start(
                Git.open(dir.resolve(m.folder()), gitEnvironment),
                Installation.RUNTIME.capabilities());
        session.lines().forEach(line -> out.println("  " + line));
      }
      return FAILED;
    } catch (IOException | ProjectException | IllegalArgumentException e) {
      err.println(e.getMessage());
      return FAILED;
    }
  }

  /**
   * Resolves a project's project file, merging it by model; conflicted models are listed, each
   * resolved with {@code resolve <model folder>}.
   */
  private static int resolveProject(Path dir, PrintStream out, PrintStream err) {
    try {
      var git = Git.open(dir, gitEnvironment);
      var path = git.repositoryPath(ProjectManifest.FILE);
      if (git.status().unmerged().stream().anyMatch(f -> f.path().equals(path))) {
        var ours = git.indexStage(2, path);
        var theirs = git.indexStage(3, path);
        if (ours == null || theirs == null) {
          err.println(
              (ours == null ? "Ours" : "Theirs")
                  + " deleted the project file; resolve it with your Git client.");
          return FAILED;
        }
        var merged = ProjectManifest.merge(git.indexStage(1, path), ours, theirs);
        git.writeResolved(path, merged.bytes());
        out.println(
            "Merged "
                + ProjectManifest.FILE
                + " ("
                + merged.models().size()
                + " model(s)) and staged it.");
      }
      var status = git.projectStatus(folders(Project.open(dir)));
      for (var m : status.conflictedModels())
        out.println(
            "Model "
                + m.name()
                + " has conflicts: resolve "
                + dir.resolve(m.folder())
                + " --take …");
      for (var f : status.conflictedProjectFiles())
        out.println(status.projectPath(f) + " has conflicts; resolve it with your Git client.");
      return status.unmerged().isEmpty() ? OK : FAILED;
    } catch (IOException | ProjectException e) {
      err.println(e.getMessage());
      return FAILED;
    }
  }

  /**
   * Resolves the operation in progress: {@code --take} decides every conflict not listed in {@code
   * --choices}, a JSON object of conflict ID to "ours", "theirs", "base" or {"value": v}.
   */
  static int resolve(
      Path dir, String take, Path choices, boolean allowInvalid, PrintStream out, PrintStream err) {
    if (Project.isProject(dir)) {
      if (take != null || choices != null || allowInvalid) {
        err.println(
            "A project's models are resolved one at a time: resolve <project>/models/<folder>"
                + " with --take or --choices. 'resolve <project>' merges the project file.");
        return Architect.USAGE;
      }
      return resolveProject(dir, out, err);
    }
    if (!ModelCommands.formatTwo(dir, err)) return FAILED;
    return resolveGeneric(dir, take, choices, allowInvalid, out, err);
  }

  private static int resolveGeneric(
      Path dir, String take, Path choices, boolean allowInvalid, PrintStream out, PrintStream err) {
    try {
      var session =
          GenericConflictSession.start(
              Git.open(dir, gitEnvironment), Installation.RUNTIME.capabilities());
      var resolutions = new HashMap<String, Resolution>();
      if (choices != null) resolutions.putAll(readChoices(choices));
      if (session.result().profileConflict()) {
        var profile = resolutions.get(GenericLayout.LOCK);
        if (profile == null && take != null) profile = Resolution.of(Resolution.Side.parse(take));
        if (profile == null || profile.side() == null) {
          session.lines().forEach(out::println);
          err.println(
              "Choose the profile version first (\""
                  + GenericLayout.LOCK
                  + "\": \"ours\" or \"theirs\" in --choices, or --take); nothing was written.");
          return FAILED;
        }
        resolutions.remove(GenericLayout.LOCK);
        session = session.withProfile(profile.side());
      }
      if (take != null) {
        var side = Resolution.Side.parse(take);
        for (var c : session.result().decisions())
          resolutions.putIfAbsent(c.key(), Resolution.of(side));
      }
      var applied = session.apply(resolutions, allowInvalid);
      int status =
          reportResolved(
              applied.resolved(),
              "Resolved: wrote "
                  + applied.written().size()
                  + ", deleted "
                  + applied.deleted().size()
                  + " file(s); staged "
                  + applied.staged().size()
                  + " path(s). Previous files: "
                  + applied.backup(),
              out);
      out.println(
          "Finish the "
              + session.inputs().operation().label().toLowerCase(Locale.ROOT)
              + " with your Git client (commit, or --continue).");
      return status == OK || allowInvalid ? OK : status;
    } catch (GenericMerge.ResolutionException e) {
      err.println(e.getMessage());
      err.println("Nothing was written.");
      return FAILED;
    } catch (GenericConflictSession.InvalidResultException e) {
      for (var f : e.resolved().findings()) if (f.blocking()) err.println(f.diagnostic());
      err.println(e.getMessage() + "; nothing was written. Use --allow-invalid to keep it anyway.");
      return FAILED;
    } catch (IOException | IllegalArgumentException e) {
      err.println(e.getMessage());
      return FAILED;
    }
  }

  private static Map<String, Resolution> readChoices(Path file) throws IOException {
    JsonValue json;
    try {
      json = StrictJson.parse(Files.readAllBytes(file));
    } catch (JsonSyntaxException e) {
      throw new IOException("Invalid choices file: " + e.getMessage(), e);
    }
    if (!(json instanceof JsonValue.JsonObject object))
      throw new IOException("The choices file must hold a JSON object");
    var out = new HashMap<String, Resolution>();
    for (var e : object.members().entrySet()) {
      if (e.getValue() instanceof JsonValue.JsonString s)
        out.put(e.getKey(), Resolution.of(Resolution.Side.parse(s.value())));
      else if (e.getValue() instanceof JsonValue.JsonObject o && o.members().containsKey("value"))
        out.put(e.getKey(), Resolution.value(o.members().get("value")));
      else throw new IOException("Invalid choice for " + e.getKey());
    }
    return out;
  }

  // ---- helpers ----------------------------------------------------------------------------

  private static dev.architect.profiles.model.Snapshot readGeneric(
      Path dir, String role, PrintStream err) {
    if (!ModelCommands.formatTwo(dir, err)) return null;
    var load = GenericReader.load(dir, Installation.RUNTIME.capabilities());
    var errors = load.diagnostics().stream().filter(Diagnostic::isError).toList();
    if (load.snapshot() == null || !errors.isEmpty()) {
      errors.forEach(err::println);
      err.println("Cannot read the " + role + " model " + dir + "; run 'validate' for details.");
      return null;
    }
    return load.snapshot();
  }

  private static dev.architect.profiles.model.Snapshot genericRevision(
      Git git, String revision, PrintStream err) throws IOException {
    var load = git.loadGeneric(revision, Installation.RUNTIME.capabilities());
    var errors = load.diagnostics().stream().filter(Diagnostic::isError).toList();
    if (load.snapshot() == null || !errors.isEmpty()) {
      errors.forEach(err::println);
      err.println("Revision " + revision + " has no readable model in this directory.");
      return null;
    }
    return load.snapshot();
  }
}
