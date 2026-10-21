package dev.architect.cli;

import dev.architect.model.*;
import dev.architect.storage.*;
import dev.architect.validation.ModelValidator;
import java.io.*;
import java.nio.file.*;
import java.util.*;

/** Headless model commands. They never initialize AWT/Swing. */
final class ModelCommands {
  static final int OK = 0;
  static final int FAILED = 1;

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

  /** Storage diagnostics plus structural/semantic validation. Fails on any error. */
  static int validate(Path dir, PrintStream out) {
    var load = ModelReader.load(dir);
    var diagnostics = new ArrayList<>(load.diagnostics());
    if (load.snapshot() != null) diagnostics.addAll(ModelValidator.validate(load.snapshot()));
    diagnostics.sort(Diagnostic.ORDER);
    return report(diagnostics, out, d -> d.isError());
  }

  /** Format check: layout, schema and canonical bytes. Fails on errors and non-canonical files. */
  static int check(Path dir, PrintStream out) {
    var load = ModelReader.load(dir);
    return report(
        load.diagnostics(), out, d -> d.isError() || d.code().equals(ModelReader.NON_CANONICAL));
  }

  static int canonicalize(Path dir, PrintStream out, PrintStream err) {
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

  private static String fileName(Path dir) {
    var name = dir.toAbsolutePath().normalize().getFileName();
    return name == null || name.toString().isBlank() ? "Model" : name.toString();
  }
}
