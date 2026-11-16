package dev.architect.interchange.sysml;

import dev.architect.commands.generic.Editor;
import dev.architect.interchange.Export;
import dev.architect.interchange.ImportPlan;
import dev.architect.interchange.InterchangeException;
import dev.architect.interchange.Loss;
import dev.architect.interchange.ModelFormat;
import dev.architect.model.generic.StereotypeId;
import dev.architect.profile.kerml.KermlProfile;
import dev.architect.profile.kerml.KermlTextNotation;
import dev.architect.profile.kerml.mapping.Language;
import dev.architect.profile.sysml2.Sysml2Language;
import dev.architect.profile.sysml2.Sysml2Profile;
import dev.architect.profiles.ProfileEnvironment;
import dev.architect.profiles.model.Snapshot;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.Supplier;

/**
 * The textual notations as files (ADR 0018, phase 5): {@code sysml-text} ({@code .sysml}) for SysML
 * models and {@code kerml-text} ({@code .kerml}) for KerML models and the SysML models built on
 * KerML; a {@code .sysml} file into a KerML-only model is not offered (ADR 0015 §5).
 *
 * <p>Export prints the root's members. Import reads the file as the members of the target (the root
 * or a namespace) through the text notation, so a file the target was exported to updates the same
 * elements: matched by owner, kind and name, they keep their IDs. An import is additive: what the
 * target holds and the file does not is kept, unless the import replaces the target's content,
 * which deletes it. What the text notation could not match is reported.
 */
public final class TextFormat implements ModelFormat {
  public static final TextFormat SYSML =
      new TextFormat("sysml-text", "SysML 2.0 textual notation", "sysml", Sysml2Language.SYSML);
  public static final TextFormat KERML =
      new TextFormat("kerml-text", "KerML 1.0 textual notation", "kerml", Language.KERML);

  /** Both formats, SysML's first. */
  public static final List<TextFormat> ALL = List.of(SYSML, KERML);

  private final String id;
  private final String label;
  private final String extension;
  private final KermlTextNotation notation;
  private final boolean sysml;

  private TextFormat(String id, String label, String extension, Language language) {
    this.id = id;
    this.label = label;
    this.extension = extension;
    this.notation = new KermlTextNotation(language);
    this.sysml = language == Sysml2Language.SYSML;
  }

  /** The text notation files of this format are read and written with. */
  KermlTextNotation notation() {
    return notation;
  }

  @Override
  public String id() {
    return id;
  }

  @Override
  public String label() {
    return label;
  }

  @Override
  public String extension() {
    return extension;
  }

  @Override
  public boolean supports(ProfileEnvironment environment) {
    var marker =
        sysml
            ? new StereotypeId(Sysml2Profile.NS, "Usage")
            : new StereotypeId(KermlProfile.NS, "Element");
    return environment.stereotype(marker).isPresent();
  }

  @Override
  public boolean acceptsImport(Snapshot model, UUID target) {
    if (target.equals(model.modelId())) return true;
    var item = model.item(target).orElse(null);
    var namespace = new StereotypeId(KermlProfile.NS, "Namespace");
    return item != null
        && !model.environment().isResident(target)
        && model.environment().stereotype(item.stereotype()).isPresent()
        && model.environment().isA(item.stereotype(), namespace);
  }

  @Override
  public Export export(Snapshot model) {
    var text = notation.print(model.environment(), model, model.modelId()).text();
    return new Export(text, ExtensionLosses.of(model));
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
      throw new IllegalArgumentException("A " + id + " import goes into the root or a namespace");
    String text;
    try {
      text =
          StandardCharsets.UTF_8
              .newDecoder()
              .onMalformedInput(CodingErrorAction.REPORT)
              .onUnmappableCharacter(CodingErrorAction.REPORT)
              .decode(java.nio.ByteBuffer.wrap(bytes))
              .toString();
    } catch (CharacterCodingException e) {
      throw new InterchangeException("The file is not UTF-8 text");
    }
    return planText(
        notation, model, targetId, text, offset -> position(text, offset), ids, replace, List.of());
  }

  /**
   * Plans reading {@code text} into {@code targetId} through {@code notation}: what the text
   * notation writes and, with {@code replace}, deletes. {@code where} names an offset of the text
   * in an error; {@code report} is reported first.
   */
  static ImportPlan planText(
      KermlTextNotation notation,
      Snapshot model,
      UUID targetId,
      String text,
      java.util.function.IntFunction<String> where,
      Supplier<UUID> ids,
      boolean replace,
      List<Loss> report)
      throws InterchangeException {
    var change = notation.parse(model.environment(), model, targetId, text, null, ids, !replace);
    if (!change.ok()) {
      var first = change.diagnostics().getFirst();
      throw new InterchangeException(
          "The file has "
              + change.diagnostics().size()
              + " error(s); the first at "
              + where.apply(first.range().start())
              + ": "
              + first.message());
    }
    var losses = new ArrayList<Loss>(report);
    for (var n : change.notes()) losses.add(new Loss("NOTE", null, null, n));
    return importPlan(
        model, targetId, change.records(), replace ? change.deletions() : Set.of(), losses, ids);
  }

  /**
   * The plan writing {@code records} into {@code targetId} and deleting {@code deletions}, with the
   * counts and the validation findings it would add.
   */
  static ImportPlan importPlan(
      Snapshot model,
      UUID targetId,
      List<dev.architect.model.generic.Item> records,
      Set<UUID> deletions,
      List<Loss> losses,
      Supplier<UUID> ids) {
    int created = 0, updated = 0;
    for (var r : records) {
      if (model.item(r.id()).isPresent()) updated++;
      else created++;
    }
    // What the target holds besides what the import writes or deletes is unchanged.
    var removed = new HashSet<UUID>();
    for (var d : deletions) {
      removed.add(d);
      var todo = new ArrayDeque<UUID>(List.of(d));
      while (!todo.isEmpty())
        for (var c : model.children(todo.pop())) if (removed.add(c.id())) todo.add(c.id());
    }
    int within = 0;
    var todo = new ArrayDeque<UUID>(List.of(targetId));
    while (!todo.isEmpty())
      for (var c : model.children(todo.pop())) {
        within++;
        todo.add(c.id());
      }
    int unchanged = Math.max(0, within - updated - removed.size());
    var plan =
        new ImportPlan(
            targetId, records, losses, List.of(), created, updated, unchanged, List.of(), List.of(),
            List.of(), deletions);
    var findings =
        plan.changesModel()
            ? new Editor(model, ids, 1, Map.of())
                .preview(List.of(plan.edit("Import")))
                .newFindings()
            : List.<dev.architect.profiles.Finding>of();
    return new ImportPlan(
        targetId,
        plan.records(),
        losses,
        findings,
        created,
        updated,
        unchanged,
        List.of(),
        List.of(),
        List.of(),
        deletions);
  }

  /** {@code line:column} of a character offset, both from 1. */
  static String position(String text, int offset) {
    int line = 1, column = 1;
    for (int i = 0; i < Math.min(offset, text.length()); i++)
      if (text.charAt(i) == '\n') {
        line++;
        column = 1;
      } else column++;
    return line + ":" + column;
  }
}
