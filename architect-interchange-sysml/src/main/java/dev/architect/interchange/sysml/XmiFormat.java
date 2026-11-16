package dev.architect.interchange.sysml;

import dev.architect.interchange.Export;
import dev.architect.interchange.ImportPlan;
import dev.architect.interchange.InterchangeException;
import dev.architect.interchange.ModelFormat;
import dev.architect.model.generic.Item;
import dev.architect.profiles.ProfileEnvironment;
import dev.architect.profiles.model.Snapshot;
import java.util.*;
import java.util.function.Supplier;

/**
 * XMI of the SysML 2.0 abstract syntax ({@code sysml-xmi}) for SysML models, and of KerML 1.0
 * ({@code kerml-xmi}) for KerML models (ADR 0018, phase 7). See {@link XmiWriter} and {@link
 * XmiReader} for the mapping. An import merges by element ID into the root or a namespace; with
 * replace, what the target held and the file does not is deleted.
 */
public final class XmiFormat implements ModelFormat {
  public static final XmiFormat SYSML = new XmiFormat(true);
  public static final XmiFormat KERML = new XmiFormat(false);

  /** Both formats, SysML's first. */
  public static final List<XmiFormat> ALL = List.of(SYSML, KERML);

  private final boolean sysml;

  private XmiFormat(boolean sysml) {
    this.sysml = sysml;
  }

  @Override
  public String id() {
    return sysml ? "sysml-xmi" : "kerml-xmi";
  }

  @Override
  public String label() {
    return sysml ? "XMI (SysML 2.0)" : "XMI (KerML 1.0)";
  }

  @Override
  public String extension() {
    return "xmi";
  }

  @Override
  public boolean supports(ProfileEnvironment environment) {
    // A SysML model's XMI is SysML's, which includes KerML's metaclasses.
    return sysml
        ? TextFormat.SYSML.supports(environment)
        : TextFormat.KERML.supports(environment) && !TextFormat.SYSML.supports(environment);
  }

  @Override
  public boolean acceptsImport(Snapshot model, UUID target) {
    return TextFormat.KERML.acceptsImport(model, target);
  }

  @Override
  public Export export(Snapshot model) {
    var export = new XmiWriter(model, sysml).write();
    var extension = ExtensionLosses.of(model);
    if (extension.isEmpty()) return export;
    var report = new ArrayList<>(export.report());
    report.addAll(extension);
    report.sort(dev.architect.interchange.Loss.ORDER);
    return new Export(export.content(), export.binary(), report);
  }

  @Override
  public ImportPlan plan(
      Snapshot model, UUID targetId, byte[] bytes, String source, Supplier<UUID> ids)
      throws InterchangeException {
    return plan(model, targetId, bytes, source, ids, false);
  }

  @Override
  public ImportPlan plan(
      Snapshot model,
      UUID targetId,
      byte[] bytes,
      String source,
      Supplier<UUID> ids,
      boolean replace)
      throws InterchangeException {
    if (!acceptsImport(model, targetId))
      throw new IllegalArgumentException("An XMI import goes into the root or a namespace");
    var read = new XmiReader(model, targetId, source, ids).read(bytes);
    var records = new ArrayList<Item>();
    var inFile = new HashSet<UUID>();
    for (var i : read.items()) {
      inFile.add(i.id());
      if (!model.item(i.id()).map(i::equals).orElse(false)) records.add(i);
    }
    var deletions = new TreeSet<UUID>();
    if (replace) {
      var todo = new ArrayDeque<UUID>(List.of(targetId));
      while (!todo.isEmpty())
        for (var c : model.children(todo.pop())) {
          // Only the outermost: a deleted owner takes what it owns.
          if (!inFile.contains(c.id())) deletions.add(c.id());
          else todo.add(c.id());
        }
    }
    return TextFormat.importPlan(model, targetId, records, deletions, read.report(), ids);
  }
}
