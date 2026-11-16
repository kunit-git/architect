package dev.architect.cli;

import dev.architect.model.Diagnostic;
import dev.architect.storage.*;
import dev.architect.validation.SnapshotValidator;
import java.io.*;
import java.nio.file.*;
import java.util.*;

/** Headless model commands. They never initialize AWT/Swing. */
final class ModelCommands {
  static final int OK = 0;
  static final int FAILED = 1;

  /** The profile capabilities and layouts this Architect installs (the composition root). */
  static final dev.architect.commands.generic.ProfileRuntime RUNTIME = Installation.RUNTIME;

  private ModelCommands() {}

  /** The profile a model gets when {@code init} names none: the bundled UML profile. */
  static final String DEFAULT_PROFILE = "org.architect.uml";

  static int init(Path dir, String name, PrintStream out, PrintStream err) {
    return initProfile(dir, name, Path.of(DEFAULT_PROFILE), List.of(), out, err);
  }

  /**
   * Creates a format-2 model selecting the profile in {@code profileDir}, its dependencies resolved
   * offline from {@code repositories}, or, when {@code profileDir} is not a folder but the ID of a
   * bundled profile ({@code org.architect.uml}), the newest bundled version of it. The model pins a
   * copy of every package, so it opens without the profile folder.
   */
  static int initProfile(
      Path dir,
      String name,
      Path profileDir,
      List<Path> repositories,
      PrintStream out,
      PrintStream err) {
    var loaded = load(profileDir, repositories);
    loaded.problems().forEach(err::println);
    if (!loaded.ok()) {
      err.println(
          "Cannot create model: the profile has errors; run 'profile validate' for details.");
      return FAILED;
    }
    var modelName = name != null ? name : fileName(dir);
    try (var session =
        dev.architect.commands.generic.Session.create(dir, modelName, loaded.environment())) {
      var root = loaded.environment().root();
      out.println(
          "Created model '"
              + modelName
              + "' ("
              + session.state().snapshot().modelId()
              + ") selecting "
              + root.id()
              + "@"
              + root.packageVersion()
              + " in "
              + dir);
      try {
        if (dev.architect.git.Git.init(dir, GitCommands.gitEnvironment))
          out.println("Initialized a Git repository in " + dir);
      } catch (dev.architect.git.GitException e) {
        err.println("Warning: no Git repository created: " + e.getMessage());
      }
      return OK;
    } catch (dev.architect.commands.CommandException e) {
      e.problems().forEach(err::println);
      return FAILED;
    } catch (IllegalArgumentException | IOException e) {
      err.println("Cannot create model: " + e.getMessage());
      return FAILED;
    }
  }

  /** The profile in a folder, or the newest bundled profile with that ID. */
  static dev.architect.profiles.Profiles.Loaded load(Path profile, List<Path> repositories) {
    if (!java.nio.file.Files.isDirectory(profile)) {
      try {
        var id = new dev.architect.model.generic.ProfileId(profile.toString());
        var bundled = dev.architect.profiles.Profiles.newestBundled(id, RUNTIME.capabilities());
        if (bundled.isPresent())
          return dev.architect.profiles.Profiles.compile(
              bundled.get(),
              dev.architect.profiles.Repository.scan(repositories).repository(),
              RUNTIME.capabilities());
      } catch (IllegalArgumentException e) {
        // Not a profile ID: report the missing folder below.
      }
    }
    return dev.architect.profiles.Profiles.load(profile, repositories, RUNTIME.capabilities());
  }

  /** Storage diagnostics plus structural/semantic validation. Fails on any error. */
  static int validate(Path dir, PrintStream out) {
    var load = GenericReader.load(dir, RUNTIME.capabilities());
    var diagnostics = new ArrayList<>(load.diagnostics());
    if (load.snapshot() != null)
      for (var f :
          new SnapshotValidator(
                  RUNTIME.checks(),
                  dev.architect.project.ProjectModels.forModel(
                      dir, load.snapshot().modelId(), RUNTIME.capabilities()))
              .all(load.snapshot())) diagnostics.add(located(load.snapshot(), f.diagnostic()));
    diagnostics.sort(Diagnostic.ORDER);
    return report(diagnostics, out, d -> d.isError());
  }

  /** Format check: layout, schema and canonical bytes. Fails on errors and non-canonical files. */
  static int check(Path dir, PrintStream out) {
    var load = GenericReader.load(dir, RUNTIME.capabilities());
    return report(
        load.diagnostics(), out, d -> d.isError() || d.code().equals(ModelFiles.NON_CANONICAL));
  }

  static int canonicalize(Path dir, PrintStream out, PrintStream err) {
    if (!formatTwo(dir, err)) return FAILED;
    try (var store = GenericStore.open(dir, RUNTIME.capabilities())) {
      var result = store.canonicalize();
      result.written().forEach(path -> out.println("rewrote " + path));
      out.println(result.written().size() + " file(s) rewritten");
      return OK;
    } catch (ModelNotWritableException e) {
      e.diagnostics().stream().filter(Diagnostic::isError).forEach(err::println);
      err.println("Cannot canonicalize a model with storage errors; fix them first.");
      return FAILED;
    } catch (IOException e) {
      err.println(e.getMessage());
      return FAILED;
    }
  }

  static int recover(Path dir, PrintStream out, PrintStream err) {
    if (!formatTwo(dir, err)) return FAILED;
    try {
      var result = Journal.recover(dir);
      if (result.outcomes().isEmpty()) out.println("No interrupted save found.");
      result
          .outcomes()
          .forEach(o -> out.println("transaction " + o.name().toLowerCase(Locale.ROOT)));
      result.problems().forEach(err::println);
      return result.resolved() ? OK : FAILED;
    } catch (IOException e) {
      err.println(e.getMessage());
      return FAILED;
    }
  }

  /**
   * Writes a diagram, found by ID or exact name, as SVG. The model is read without a lock and never
   * changed; a model with reading errors is not exported.
   */
  static int export(Path dir, String diagram, Path output, PrintStream out, PrintStream err) {
    return exportProfile(dir, diagram, output, out, err);
  }

  /** The profile's notation drawn by the shared scene. */
  private static int exportProfile(
      Path dir, String diagram, Path output, PrintStream out, PrintStream err) {
    var load = GenericReader.load(dir, RUNTIME.capabilities());
    var errors = load.diagnostics().stream().filter(Diagnostic::isError).toList();
    if (load.snapshot() == null || !errors.isEmpty()) {
      errors.forEach(err::println);
      err.println("Cannot export: the model has storage errors; run 'validate' for details.");
      return FAILED;
    }
    var snapshot = load.snapshot();
    var matches = new ArrayList<dev.architect.model.generic.Diagram>();
    for (var d : snapshot.diagrams().values())
      if (d.id().toString().equals(diagram) || d.name().equals(diagram)) matches.add(d);
    matches.sort(Comparator.comparing(dev.architect.model.generic.Diagram::id));
    if (matches.size() != 1) {
      err.println(
          matches.isEmpty()
              ? "No diagram has the ID or name '" + diagram + "'. Diagrams:"
              : "Several diagrams are named '" + diagram + "'; use an ID:");
      var listed = matches.isEmpty() ? new ArrayList<>(snapshot.diagrams().values()) : matches;
      listed.sort(
          Comparator.comparing(dev.architect.model.generic.Diagram::name)
              .thenComparing(dev.architect.model.generic.Diagram::id));
      for (var d : listed) err.println("  " + d.id() + "  " + d.name());
      return FAILED;
    }
    var chosen = matches.getFirst();
    var view =
        snapshot.environment().diagramType(chosen.type()).filter(t -> !t.graphical()).orElse(null);
    if (view != null && view.isText()) {
      // A text view is written as its text: the members of its owner in the textual notation.
      var notation = dev.architect.commands.generic.TextEdits.notation(snapshot, chosen);
      if (notation.isEmpty()) {
        err.println("'" + chosen.name() + "' needs a text notation that is not installed");
        return FAILED;
      }
      var text =
          dev.architect.commands.generic.TextEdits.print(notation.get(), snapshot, chosen.ownerId())
              .text();
      if (!writeSvg(output, text, err)) return FAILED;
      out.println("Exported text view '" + chosen.name() + "' to " + output);
      return OK;
    }
    if (view != null) {
      // A table or matrix is not drawn: its contents are exported as CSV.
      var csv =
          new dev.architect.profiles.views.ViewQuery(
                  snapshot, dev.architect.profiles.model.Index.of(snapshot))
              .csv(chosen, view);
      if (!writeSvg(output, csv, err)) return FAILED;
      out.println("Exported " + view.kind() + " '" + chosen.name() + "' as CSV to " + output);
      return OK;
    }
    // Inside a project a diagram may show other models' items (docs/projects.md).
    var shown =
        dev.architect.profiles.model.ModelContext.shown(
            snapshot,
            dev.architect.project.ProjectModels.forModel(
                dir, snapshot.modelId(), RUNTIME.capabilities()));
    var scene =
        dev.architect.diagrams.profile.ProfileScene.of(
            shown, matches.getFirst().id(), RUNTIME.layouts());
    scene
        .problems()
        .forEach(p -> err.println("warning " + p.code() + " " + p.view() + ": " + p.message()));
    if (!writeSvg(output, dev.architect.diagrams.profile.ProfileSvg.write(scene), err))
      return FAILED;
    out.println("Exported diagram '" + matches.getFirst().name() + "' to " + output);
    return OK;
  }

  /**
   * Prints the members of {@code scope} (an item ID, a name path {@code A::B} from the root, or
   * {@code /} for the root) in the model's textual notation. The model is read without a lock and
   * never changed.
   */
  static int text(Path dir, String scope, PrintStream out, PrintStream err) {
    var load = GenericReader.load(dir, RUNTIME.capabilities());
    var errors = load.diagnostics().stream().filter(Diagnostic::isError).toList();
    if (load.snapshot() == null || !errors.isEmpty()) {
      errors.forEach(err::println);
      err.println("Cannot print: the model has storage errors; run 'validate' for details.");
      return FAILED;
    }
    var snapshot = load.snapshot();
    var notation = dev.architect.commands.generic.TextEdits.notation(snapshot.environment());
    if (notation.isEmpty()) {
      err.println("The model's profile has no text notation");
      return FAILED;
    }
    var id = scope(snapshot, scope);
    if (id == null) {
      err.println("No element has the ID or name path '" + scope + "'");
      return FAILED;
    }
    out.print(dev.architect.commands.generic.TextEdits.print(notation.get(), snapshot, id).text());
    return OK;
  }

  /** The item named by an ID, a name path from the root ({@code A::B}) or {@code /}; else null. */
  static UUID scope(dev.architect.profiles.model.Snapshot snapshot, String scope) {
    if (scope.equals("/")) return snapshot.modelId();
    try {
      var id = UUID.fromString(scope);
      return snapshot.item(id).isPresent() ? id : null;
    } catch (IllegalArgumentException notAnId) {
      // a name path
    }
    var at = snapshot.modelId();
    for (var segment : scope.split("::")) {
      UUID next = null;
      for (var child : snapshot.children(at))
        if (child.values().get("name") instanceof dev.architect.model.generic.Value.Text t
            && t.value().equals(segment)) {
          next = child.id();
          break;
        }
      if (next == null) return null;
      at = next;
    }
    return at;
  }

  static boolean writeSvg(Path output, String svg, PrintStream err) {
    try {
      var parent = output.toAbsolutePath().getParent();
      if (parent != null) Files.createDirectories(parent);
      Files.writeString(output, svg, java.nio.charset.StandardCharsets.UTF_8);
      return true;
    } catch (IOException e) {
      err.println("Cannot write " + output + ": " + e.getMessage());
      return false;
    }
  }

  private static int report(
      List<Diagnostic> diagnostics,
      PrintStream out,
      java.util.function.Predicate<Diagnostic> fails) {
    diagnostics.forEach(out::println);
    long errors = diagnostics.stream().filter(Diagnostic::isError).count();
    long warnings = diagnostics.size() - errors;
    long failing = diagnostics.stream().filter(fails).count();
    out.println(errors + " error(s), " + warnings + " warning(s)");
    return failing == 0 ? OK : FAILED;
  }

  /**
   * False (after explaining) for a model of another native format version: format 1 is reported
   * {@code UNSUPPORTED_FORMAT_VERSION} and never modified. A folder without a readable manifest
   * passes, so the command reports what the reader finds.
   */
  static boolean formatTwo(Path dir, PrintStream err) {
    var version = GenericReader.formatVersion(dir);
    if (version.isEmpty() || version.getAsInt() == 2) return true;
    err.println(unsupported(dir, version.getAsInt()));
    return false;
  }

  static String unsupported(Path dir, int version) {
    return "error UNSUPPORTED_FORMAT_VERSION: "
        + dir
        + " uses native format "
        + version
        + ", which this Architect does not read; the folder was not changed";
  }

  /** A profile finding placed at its record file, with the value path after {@code #}. */
  private static Diagnostic located(dev.architect.profiles.model.Snapshot s, Diagnostic d) {
    String file = null;
    var id = d.ids().isEmpty() ? null : d.ids().getFirst();
    if (id != null) {
      if (s.itemMap().containsKey(id)) file = ModelLayout.element(id);
      else if (s.diagrams().containsKey(id)) file = ModelLayout.diagram(id);
      else if (s.nodes().containsKey(id))
        file = ModelLayout.node(s.nodes().get(id).diagramId(), id);
      else if (s.edges().containsKey(id))
        file = ModelLayout.edge(s.edges().get(id).diagramId(), id);
    }
    var at = d.path() == null || d.path().isEmpty() ? "" : "#" + d.path();
    return new Diagnostic(
        d.severity(), d.code(), d.message(), file == null ? null : file + at, d.ids());
  }

  private static String fileName(Path dir) {
    var name = dir.toAbsolutePath().normalize().getFileName();
    return name == null || name.toString().isBlank() ? "Model" : name.toString();
  }
}
