package dev.architect.cli;

import dev.architect.commands.CommandException;
import dev.architect.interchange.*;
import dev.architect.model.Diagnostic;
import dev.architect.model.json.StrictJson;
import dev.architect.profiles.model.Names;
import dev.architect.profiles.model.Snapshot;
import dev.architect.storage.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/**
 * XMI export and staged import (ADR 0008 §6) through the standard-file adapter installed for the
 * model's profile. Headless; they never initialize AWT/Swing.
 */
final class InterchangeCommands {
  /** Larger files are refused before parsing. */
  static final long MAX_XMI_BYTES = 256L * 1024 * 1024;

  private InterchangeCommands() {}

  /**
   * Writes the model as XMI. Like the SVG export, the model is read without a lock and never
   * changed; a model with reading errors is not exported.
   */
  static int exportXmi(Path dir, Path output, PrintStream out, PrintStream err) {
    if (!ModelCommands.formatTwo(dir, err)) return ModelCommands.FAILED;
    return exportGeneric(dir, null, output, out, err);
  }

  /** Writes the model as a file of the installed format {@code formatId}. */
  static int export(Path dir, String formatId, Path output, PrintStream out, PrintStream err) {
    if (!ModelCommands.formatTwo(dir, err)) return ModelCommands.FAILED;
    return exportGeneric(dir, formatId, output, out, err);
  }

  /**
   * Plans importing a file of the installed format {@code formatId}, as {@link #importXmi} does;
   * with {@code replace}, what the target holds and the file does not is deleted.
   */
  static int importFile(
      Path dir,
      Path file,
      String formatId,
      String into,
      boolean replace,
      boolean dryRun,
      boolean json,
      PrintStream out,
      PrintStream err) {
    if (!ModelCommands.formatTwo(dir, err)) return ModelCommands.FAILED;
    return importGeneric(dir, file, formatId, into, replace, dryRun, json, out, err);
  }

  /**
   * Plans importing an XMI file into a package (by ID or unique name) or the model root, prints the
   * report, and unless {@code dryRun} applies it as one transaction and saves. A dry run takes no
   * lock and never writes.
   */
  static int importXmi(
      Path dir,
      Path file,
      String into,
      boolean dryRun,
      boolean json,
      PrintStream out,
      PrintStream err) {
    if (!ModelCommands.formatTwo(dir, err)) return ModelCommands.FAILED;
    return importGeneric(dir, file, null, into, false, dryRun, json, out, err);
  }

  /**
   * The installed adapter {@code formatId} for a model's profile, or with null its XMI adapter;
   * null (reported) when there is none.
   */
  private static ModelFormat format(Snapshot model, String formatId, PrintStream err) {
    var env = model.environment();
    var format =
        formatId != null
            ? Formats.find(formatId, env).orElse(null)
            : Formats.forModel(env).stream()
                .filter(f -> f.extension().equals("xmi"))
                .findFirst()
                .orElse(null);
    if (format == null) {
      err.println(
          (formatId != null ? "No format '" + formatId + "'" : "No XMI adapter")
              + " is installed for models of profile "
              + env.root().id()
              + ". Formats: "
              + String.join(", ", Formats.forModel(env).stream().map(ModelFormat::id).toList()));
    }
    return format;
  }

  private static Snapshot readGeneric(Path dir, String action, PrintStream err) {
    var load = GenericReader.load(dir, Installation.RUNTIME.capabilities());
    var errors = load.diagnostics().stream().filter(Diagnostic::isError).toList();
    if (load.snapshot() == null || !errors.isEmpty()) {
      errors.forEach(err::println);
      err.println(
          "Cannot " + action + ": the model has storage errors; run 'validate' for details.");
      return null;
    }
    return load.snapshot();
  }

  private static int exportGeneric(
      Path dir, String formatId, Path output, PrintStream out, PrintStream err) {
    var model = readGeneric(dir, "export", err);
    if (model == null) return ModelCommands.FAILED;
    var format = format(model, formatId, err);
    if (format == null) return ModelCommands.FAILED;
    var result = format.export(model);
    try {
      var parent = output.toAbsolutePath().getParent();
      if (parent != null) Files.createDirectories(parent);
      Files.write(output, result.bytes());
    } catch (IOException e) {
      err.println("Cannot write " + output + ": " + e.getMessage());
      return ModelCommands.FAILED;
    }
    result.report().forEach(l -> out.println("not exported: " + l));
    out.println(
        "Exported " + model.items().size() + " item(s) to " + output + " (" + format.label() + ")");
    return ModelCommands.OK;
  }

  private static int importGeneric(
      Path dir,
      Path file,
      String formatId,
      String into,
      boolean replace,
      boolean dryRun,
      boolean json,
      PrintStream out,
      PrintStream err) {
    byte[] bytes;
    try {
      if (Files.size(file) > MAX_XMI_BYTES) {
        err.println("Cannot import " + file + ": larger than " + MAX_XMI_BYTES + " bytes");
        return ModelCommands.FAILED;
      }
      bytes = Files.readAllBytes(file);
    } catch (IOException e) {
      err.println("Cannot read " + file + ": " + e.getMessage());
      return ModelCommands.FAILED;
    }
    if (dryRun) {
      var model = readGeneric(dir, "import", err);
      if (model == null) return ModelCommands.FAILED;
      var plan = plan(model, formatId, into, replace, bytes, file, err);
      if (plan == null) return ModelCommands.FAILED;
      print(plan, json, true, out);
      return ModelCommands.OK;
    }
    var runtime = Installation.RUNTIME;
    try (var session =
        dev.architect.commands.generic.Session.open(
            dir,
            runtime.capabilities(),
            runtime.checks(),
            UUID::randomUUID,
            dev.architect.commands.generic.Editor.DEFAULT_HISTORY_LIMIT)) {
      var state = session.state();
      var plan = plan(state.snapshot(), formatId, into, replace, bytes, file, err);
      if (plan == null) return ModelCommands.FAILED;
      if (plan.changesModel()) {
        session.execute(
            "Import " + file.getFileName(),
            state.revision(),
            state.environment(),
            List.of(plan.edit("Import")));
        session.save();
      }
      print(plan, json, false, out);
      return ModelCommands.OK;
    } catch (ModelLockedException e) {
      err.println("Cannot import: " + e.getMessage());
      return ModelCommands.FAILED;
    } catch (ModelNotWritableException e) {
      e.diagnostics().stream().filter(Diagnostic::isError).forEach(err::println);
      err.println("Cannot import into a model with storage errors; fix them first.");
      return ModelCommands.FAILED;
    } catch (CommandException e) {
      err.println("The import was rejected: " + e.getMessage());
      return ModelCommands.FAILED;
    } catch (IOException e) {
      err.println(e.getMessage());
      return ModelCommands.FAILED;
    }
  }

  private static ImportPlan plan(
      Snapshot model,
      String formatId,
      String into,
      boolean replace,
      byte[] bytes,
      Path file,
      PrintStream err) {
    var format = format(model, formatId, err);
    if (format == null) return null;
    UUID target = model.modelId();
    if (into != null) {
      var matches =
          model.items().stream()
              .filter(i -> format.acceptsImport(model, i.id()))
              .filter(i -> i.id().toString().equals(into) || Names.name(model, i.id()).equals(into))
              .sorted(Comparator.comparing(dev.architect.model.generic.Item::id))
              .toList();
      if (matches.size() != 1) {
        err.println(
            matches.isEmpty()
                ? "No package or model has the ID or name '" + into + "'."
                : "Several packages are named '" + into + "'; use an ID:");
        for (var i : matches) err.println("  " + i.id() + "  " + Names.name(model, i.id()));
        return null;
      }
      target = matches.getFirst().id();
    }
    try {
      return format.plan(
          model,
          target,
          bytes,
          file.toAbsolutePath().normalize().toUri().toString(),
          UUID::randomUUID,
          replace);
    } catch (IllegalArgumentException e) {
      err.println("Cannot import " + file + ": " + e.getMessage());
      return null;
    } catch (InterchangeException e) {
      err.println("Cannot import " + file + ": " + e.getMessage());
      return null;
    }
  }

  private static void print(ImportPlan plan, boolean json, boolean dryRun, PrintStream out) {
    if (json) {
      out.print(new String(StrictJson.write(plan.toJson()), StandardCharsets.UTF_8));
      return;
    }
    plan.report().forEach(l -> out.println("not imported as is: " + l));
    plan.findings().forEach(f -> out.println("after import: " + f.diagnostic()));
    out.println(
        (dryRun ? "Dry run: would create " : "Created ")
            + plan.created()
            + ", "
            + (dryRun ? "update " : "updated ")
            + plan.updated()
            + ", unchanged "
            + plan.unchanged()
            + (plan.deletions().isEmpty()
                ? ""
                : ", " + (dryRun ? "delete " : "deleted ") + plan.deletions().size())
            + "; "
            + plan.report().size()
            + " report entr"
            + (plan.report().size() == 1 ? "y" : "ies")
            + (dryRun ? "; nothing was changed" : ""));
  }
}
