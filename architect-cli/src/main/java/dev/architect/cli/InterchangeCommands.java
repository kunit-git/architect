package dev.architect.cli;

import dev.architect.commands.*;
import dev.architect.interchange.*;
import dev.architect.model.*;
import dev.architect.model.json.StrictJson;
import dev.architect.storage.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** XMI export and staged import (ADR 0008 §6). Headless; they never initialize AWT/Swing. */
final class InterchangeCommands {
  /** Larger files are refused before parsing. */
  static final long MAX_XMI_BYTES = 256L * 1024 * 1024;

  private InterchangeCommands() {}

  /**
   * Writes the model as XMI. Like the SVG export, the model is read without a lock and never
   * changed; a model with reading errors is not exported.
   */
  static int exportXmi(Path dir, Path output, PrintStream out, PrintStream err) {
    var load = ModelReader.load(dir);
    var errors = load.diagnostics().stream().filter(Diagnostic::isError).toList();
    if (load.snapshot() == null || !errors.isEmpty()) {
      errors.forEach(err::println);
      err.println("Cannot export: the model has storage errors; run 'validate' for details.");
      return ModelCommands.FAILED;
    }
    var result = XmiExport.write(load.snapshot());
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
        "Exported "
            + (load.snapshot().elements().size())
            + " element(s) to "
            + output
            + " (OMG XMI 2.5.1)");
    return ModelCommands.OK;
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
    byte[] xmi;
    try {
      if (Files.size(file) > MAX_XMI_BYTES) {
        err.println("Cannot import " + file + ": larger than " + MAX_XMI_BYTES + " bytes");
        return ModelCommands.FAILED;
      }
      xmi = Files.readAllBytes(file);
    } catch (IOException e) {
      err.println("Cannot read " + file + ": " + e.getMessage());
      return ModelCommands.FAILED;
    }
    if (dryRun) {
      var load = ModelReader.load(dir);
      var errors = load.diagnostics().stream().filter(Diagnostic::isError).toList();
      if (load.snapshot() == null || !errors.isEmpty()) {
        errors.forEach(err::println);
        err.println("Cannot import: the model has storage errors; run 'validate' for details.");
        return ModelCommands.FAILED;
      }
      var plan = plan(load.snapshot(), into, xmi, file, err);
      if (plan == null) return ModelCommands.FAILED;
      print(plan, json, true, out);
      return ModelCommands.OK;
    }
    try (var session = ModelSession.open(dir)) {
      var state = session.state();
      var plan = plan(state.snapshot(), into, xmi, file, err);
      if (plan == null) return ModelCommands.FAILED;
      if (plan.changesModel()) {
        session.execute(
            "Import " + file.getFileName(), state.revision(), List.of(plan.command("Import")));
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

  private static XmiImport.Plan plan(
      ModelSnapshot model, String into, byte[] xmi, Path file, PrintStream err) {
    UUID target = model.modelId();
    if (into != null) {
      var matches =
          model.elements().values().stream()
              .filter(e -> UmlRules.CONTAINERS.contains(e.kind()))
              .filter(e -> e.id().toString().equals(into) || e.label().equals(into))
              .sorted(Comparator.comparing(Element::id))
              .toList();
      if (matches.size() != 1) {
        err.println(
            matches.isEmpty()
                ? "No package or model has the ID or name '" + into + "'."
                : "Several packages are named '" + into + "'; use an ID:");
        for (var e : matches) err.println("  " + e.id() + "  " + e.label());
        return null;
      }
      target = matches.getFirst().id();
    }
    try {
      return XmiImport.plan(
          model,
          target,
          xmi,
          file.toAbsolutePath().normalize().toUri().toString(),
          UUID::randomUUID);
    } catch (XmiException e) {
      err.println("Cannot import " + file + ": " + e.getMessage());
      return null;
    }
  }

  private static void print(XmiImport.Plan plan, boolean json, boolean dryRun, PrintStream out) {
    if (json) {
      out.print(new String(StrictJson.write(plan.toJson()), StandardCharsets.UTF_8));
      return;
    }
    plan.report().forEach(l -> out.println("not imported as is: " + l));
    plan.diagnostics().forEach(d -> out.println("after import: " + d));
    out.println(
        (dryRun ? "Dry run: would create " : "Created ")
            + plan.created()
            + ", "
            + (dryRun ? "update " : "updated ")
            + plan.updated()
            + ", unchanged "
            + plan.unchanged()
            + "; "
            + plan.report().size()
            + " report entr"
            + (plan.report().size() == 1 ? "y" : "ies")
            + (dryRun ? "; nothing was changed" : ""));
  }
}
