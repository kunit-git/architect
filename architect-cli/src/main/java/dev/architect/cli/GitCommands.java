package dev.architect.cli;

import dev.architect.git.*;
import dev.architect.model.*;
import dev.architect.model.json.JsonSyntaxException;
import dev.architect.model.json.JsonValue;
import dev.architect.model.json.StrictJson;
import dev.architect.storage.*;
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
    var a = read(before, "old", err);
    var b = read(after, "new", err);
    if (a == null || b == null) return FAILED;
    if (!a.modelId().equals(b.modelId())) {
      err.println("The directories hold different models (model IDs differ).");
      return FAILED;
    }
    print(SemanticDiff.between(a, b), json, out);
    return OK;
  }

  /**
   * Semantic review of a model in Git: from a revision (default HEAD) to another revision, or to
   * the work tree when no second revision is given.
   */
  static int review(
      Path dir, String from, String to, boolean json, PrintStream out, PrintStream err) {
    try {
      var git = Git.open(dir, gitEnvironment);
      var a = revision(git, from == null ? "HEAD" : from, err);
      if (a == null) return FAILED;
      ModelSnapshot b;
      if (to == null) b = read(dir, "work tree", err);
      else b = revision(git, to, err);
      if (b == null) return FAILED;
      print(SemanticDiff.between(a, b), json, out);
      return OK;
    } catch (IOException e) {
      err.println(e.getMessage());
      return FAILED;
    }
  }

  private static void print(SemanticDiff diff, boolean json, PrintStream out) {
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
    var b = read(base, "base", err);
    var o = read(ours, "ours", err);
    var t = read(theirs, "theirs", err);
    if (b == null || o == null || t == null) return FAILED;
    MergeResult result;
    try {
      result = SemanticMerge.merge(b, o, t);
    } catch (IllegalArgumentException e) {
      err.println(e.getMessage());
      return FAILED;
    }
    if (result.hasConflicts()) {
      result.lines().forEach(out::println);
      err.println("Not merged: resolve the conflicts (nothing was written).");
      return FAILED;
    }
    var merged = result.merged();
    try (var store =
        ModelStore.create(output, merged.snapshot().modelId(), rootName(merged.snapshot()))) {
      store.save(merged.snapshot());
    } catch (IOException | IllegalArgumentException e) {
      err.println("Cannot write " + output + ": " + e.getMessage());
      return FAILED;
    }
    return reportResolved(merged, "Merged into " + output, out);
  }

  private static int reportResolved(MergeResult.Resolved merged, String done, PrintStream out) {
    out.println(done);
    var introduced = new HashSet<>(merged.introduced());
    for (var d : merged.diagnostics()) out.println((introduced.contains(d) ? "merge " : "") + d);
    long errors = merged.diagnostics().stream().filter(Diagnostic::isError).count();
    out.println(
        errors
            + " error(s), "
            + (merged.diagnostics().size() - errors)
            + " warning(s); "
            + merged.introduced().size()
            + " introduced by the merge");
    return merged.valid() ? OK : FAILED;
  }

  private static String rootName(ModelSnapshot snapshot) {
    return snapshot.elements().get(snapshot.modelId()).label();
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

  /** Installs or removes the repository-local merge driver for a model directory. */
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
      var change = MergeDriverSetup.install(git, launcher);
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
    try {
      var git = Git.open(dir, gitEnvironment);
      var status = git.status();
      out.println("Repository: " + git.workTree());
      out.println(
          "Model: " + (git.modelPrefix().isEmpty() ? "(repository root)" : git.modelPrefix()));
      out.println("Branch: " + status.state().summary());
      if (status.state().inputs() != null)
        status.state().inputs().explanation().forEach(out::println);
      var current = ModelReader.load(dir).snapshot();
      out.println("Model files: " + status.modelFiles().size() + " changed");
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

  private static String line(RepositoryStatus.FileStatus f, ModelSnapshot current) {
    var what = f.description() + (f.staged() ? ", staged" : "");
    var label = "";
    if (f.record() != null && current != null) {
      var value = f.record().value(current);
      if (value instanceof Element e) label = "  " + e.kind().jsonName() + " " + e.label();
      else if (value instanceof Diagram d) label = "  diagram " + d.name();
    }
    return String.format("%-22s %s%s", what, f.path(), label);
  }

  static int conflicts(Path dir, PrintStream out, PrintStream err) {
    try {
      var session = ConflictSession.start(Git.open(dir, gitEnvironment));
      session.inputs().explanation().forEach(out::println);
      session.result().lines().forEach(out::println);
      return session.result().hasConflicts() ? FAILED : OK;
    } catch (IOException e) {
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
    try {
      var session = ConflictSession.start(Git.open(dir, gitEnvironment));
      var resolutions = new HashMap<String, Resolution>();
      if (choices != null) resolutions.putAll(readChoices(choices));
      if (take != null) {
        var side = Resolution.Side.parse(take);
        for (var c : session.result().conflicts())
          resolutions.putIfAbsent(c.id(), Resolution.of(side));
      }
      var applied = session.apply(resolutions, allowInvalid);
      int status =
          reportResolved(
              applied.resolved(),
              "Resolved: wrote "
                  + applied.written().size()
                  + ", deleted "
                  + applied.deleted().size()
                  + " record file(s); staged "
                  + applied.staged().size()
                  + " path(s). Previous files: "
                  + applied.backup(),
              out);
      out.println(
          "Finish the "
              + session.inputs().operation().label().toLowerCase(Locale.ROOT)
              + " with your Git client (commit, or --continue).");
      return status == OK || allowInvalid ? OK : status;
    } catch (MergeResult.ResolutionException e) {
      err.println(e.getMessage());
      err.println("Nothing was written.");
      return FAILED;
    } catch (ConflictSession.InvalidResultException e) {
      for (var d : e.resolved().diagnostics()) if (d.isError()) err.println(d);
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

  private static ModelSnapshot read(Path dir, String role, PrintStream err) {
    var load = ModelReader.load(dir);
    var errors = load.diagnostics().stream().filter(Diagnostic::isError).toList();
    if (load.snapshot() == null || !errors.isEmpty()) {
      errors.forEach(err::println);
      err.println("Cannot read the " + role + " model " + dir + "; run 'validate' for details.");
      return null;
    }
    return load.snapshot();
  }

  private static ModelSnapshot revision(Git git, String revision, PrintStream err)
      throws IOException {
    var load = git.load(revision);
    var errors = load.diagnostics().stream().filter(Diagnostic::isError).toList();
    if (load.snapshot() == null || !errors.isEmpty()) {
      errors.forEach(err::println);
      err.println("Revision " + revision + " has no readable model in this directory.");
      return null;
    }
    return load.snapshot();
  }
}
