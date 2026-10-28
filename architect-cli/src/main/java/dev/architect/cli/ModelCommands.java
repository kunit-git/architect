package dev.architect.cli;

import dev.architect.diagrams.*;
import dev.architect.model.*;
import dev.architect.storage.*;
import dev.architect.validation.ModelValidator;
import dev.architect.validation.SnapshotValidator;
import java.io.*;
import java.nio.file.*;
import java.util.*;

/** Headless model commands. They never initialize AWT/Swing. */
final class ModelCommands {
  static final int OK = 0;
  static final int FAILED = 1;

  /** The profile capabilities and layouts this Architect installs (the composition root). */
  static final dev.architect.commands.generic.ProfileRuntime RUNTIME =
      dev.architect.commands.generic.ProfileRuntime.standard();

  private ModelCommands() {}

  static int init(Path dir, String name, PrintStream out, PrintStream err) {
    var modelName = name != null ? name : fileName(dir);
    try (var store = ModelStore.create(dir, UUID.randomUUID(), modelName)) {
      out.println(
          "Created model '" + modelName + "' (" + store.snapshot().modelId() + ") in " + dir);
      return OK;
    } catch (IllegalArgumentException | IOException e) {
      err.println("Cannot create model: " + e.getMessage());
      return FAILED;
    }
  }

  /**
   * Creates a format-2 model selecting the profile in {@code profileDir}, its dependencies resolved
   * offline from {@code repositories}; the model pins a copy of every package, so it opens without
   * the profile folder.
   */
  static int initProfile(
      Path dir,
      String name,
      Path profileDir,
      List<Path> repositories,
      PrintStream out,
      PrintStream err) {
    var loaded =
        dev.architect.profiles.Profiles.load(profileDir, repositories, RUNTIME.capabilities());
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
      return OK;
    } catch (dev.architect.commands.CommandException e) {
      e.problems().forEach(err::println);
      return FAILED;
    } catch (IllegalArgumentException | IOException e) {
      err.println("Cannot create model: " + e.getMessage());
      return FAILED;
    }
  }

  /** Storage diagnostics plus structural/semantic validation. Fails on any error. */
  static int validate(Path dir, PrintStream out) {
    if (isProfileModel(dir)) {
      var load = GenericReader.load(dir, RUNTIME.capabilities());
      var diagnostics = new ArrayList<>(load.diagnostics());
      if (load.snapshot() != null)
        for (var f : new SnapshotValidator(RUNTIME.checks()).all(load.snapshot()))
          diagnostics.add(located(load.snapshot(), f.diagnostic()));
      diagnostics.sort(Diagnostic.ORDER);
      return report(diagnostics, out, d -> d.isError());
    }
    var load = ModelReader.load(dir);
    var diagnostics = new ArrayList<>(load.diagnostics());
    if (load.snapshot() != null) diagnostics.addAll(ModelValidator.validate(load.snapshot()));
    diagnostics.sort(Diagnostic.ORDER);
    return report(diagnostics, out, d -> d.isError());
  }

  /** Format check: layout, schema and canonical bytes. Fails on errors and non-canonical files. */
  static int check(Path dir, PrintStream out) {
    if (isProfileModel(dir)) {
      var load = GenericReader.load(dir, RUNTIME.capabilities());
      return report(
          load.diagnostics(), out, d -> d.isError() || d.code().equals(ModelReader.NON_CANONICAL));
    }
    var load = ModelReader.load(dir);
    return report(
        load.diagnostics(), out, d -> d.isError() || d.code().equals(ModelReader.NON_CANONICAL));
  }

  static int canonicalize(Path dir, PrintStream out, PrintStream err) {
    if (isProfileModel(dir)) {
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
    try (var store = ModelStore.open(dir)) {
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
    if (isProfileModel(dir)) return exportProfile(dir, diagram, output, out, err);
    var load = ModelReader.load(dir);
    var errors = load.diagnostics().stream().filter(Diagnostic::isError).toList();
    if (load.snapshot() == null || !errors.isEmpty()) {
      errors.forEach(err::println);
      err.println("Cannot export: the model has storage errors; run 'validate' for details.");
      return FAILED;
    }
    var snapshot = load.snapshot();
    var matches = new ArrayList<Diagram>();
    for (var d : snapshot.diagrams().values())
      if (d.id().toString().equals(diagram) || d.name().equals(diagram)) matches.add(d);
    matches.sort(Comparator.comparing(Diagram::id));
    if (matches.size() != 1) {
      err.println(
          matches.isEmpty()
              ? "No diagram has the ID or name '" + diagram + "'. Diagrams:"
              : "Several diagrams are named '" + diagram + "'; use an ID:");
      var listed = matches.isEmpty() ? new ArrayList<>(snapshot.diagrams().values()) : matches;
      listed.sort(Comparator.comparing(Diagram::name).thenComparing(Diagram::id));
      for (var d : listed) err.println("  " + d.id() + "  " + d.name());
      return FAILED;
    }
    var scene = DiagramScene.of(snapshot, matches.getFirst().id());
    try {
      var parent = output.toAbsolutePath().getParent();
      if (parent != null) Files.createDirectories(parent);
      Files.writeString(output, SvgExport.write(scene), java.nio.charset.StandardCharsets.UTF_8);
    } catch (IOException e) {
      err.println("Cannot write " + output + ": " + e.getMessage());
      return FAILED;
    }
    out.println("Exported diagram '" + matches.getFirst().name() + "' to " + output);
    return OK;
  }

  /** {@link #export} for a format-2 model: the profile's notation drawn by the shared scene. */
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
    var matches = new ArrayList<dev.architect.profiles.model.Diagram>();
    for (var d : snapshot.diagrams().values())
      if (d.id().toString().equals(diagram) || d.name().equals(diagram)) matches.add(d);
    matches.sort(Comparator.comparing(dev.architect.profiles.model.Diagram::id));
    if (matches.size() != 1) {
      err.println(
          matches.isEmpty()
              ? "No diagram has the ID or name '" + diagram + "'. Diagrams:"
              : "Several diagrams are named '" + diagram + "'; use an ID:");
      var listed = matches.isEmpty() ? new ArrayList<>(snapshot.diagrams().values()) : matches;
      listed.sort(
          Comparator.comparing(dev.architect.profiles.model.Diagram::name)
              .thenComparing(dev.architect.profiles.model.Diagram::id));
      for (var d : listed) err.println("  " + d.id() + "  " + d.name());
      return FAILED;
    }
    var scene =
        dev.architect.diagrams.profile.ProfileScene.of(
            snapshot, matches.getFirst().id(), RUNTIME.layouts());
    scene
        .problems()
        .forEach(p -> err.println("warning " + p.code() + " " + p.view() + ": " + p.message()));
    if (!writeSvg(output, dev.architect.diagrams.profile.ProfileSvg.write(scene), err))
      return FAILED;
    out.println("Exported diagram '" + matches.getFirst().name() + "' to " + output);
    return OK;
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
   * True for a model of format version 2, which selects a profile; it is read by the generic reader
   * and validated by its profile (profile milestone 2). Other versions keep the format-1 path,
   * which reports versions it does not support.
   */
  static boolean isProfileModel(Path dir) {
    return GenericReader.formatVersion(dir).orElse(1) == 2;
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
