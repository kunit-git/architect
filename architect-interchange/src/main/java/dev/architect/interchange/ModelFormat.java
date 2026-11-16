package dev.architect.interchange;

import dev.architect.profiles.ProfileEnvironment;
import dev.architect.profiles.model.Snapshot;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * A standard-file adapter for one modeling language (docs/uml-design.md), such as XMI for the UML
 * profile. The model's profile decides which adapters apply ({@link #supports}); an import into a
 * model of another language is never offered. Exports are derived output and never change the
 * model; imports are planned against a snapshot, previewed, and applied as one transaction with
 * {@link ImportPlan#edit}. Implementations live outside the generic modules and are installed by
 * the composition root ({@link Formats#install}).
 */
public interface ModelFormat {
  /** A stable identifier, for example {@code uml-xmi}. */
  String id();

  /** The format for people, for example {@code XMI 2.5.1 (UML 2.5.1)}. */
  String label();

  /** The usual file name extension without the dot, for example {@code xmi}. */
  String extension();

  /** True when models selecting this profile can be exported and imported in this format. */
  boolean supports(ProfileEnvironment environment);

  /** True when {@link #plan} accepts {@code target} as the item an import goes into. */
  boolean acceptsImport(Snapshot model, UUID target);

  /** The model as a file of this format, and what the file does not carry. Deterministic. */
  Export export(Snapshot model);

  /**
   * Plans importing {@code bytes} into the item {@code targetId} (the model root or a container the
   * format accepts).
   *
   * @param source a stable identity of the document, scoping its file-local IDs; disk callers use
   *     the normalized absolute file URI
   * @param ids the generator of IDs for new items
   * @throws InterchangeException if the bytes are not readable in this format at all
   * @throws IllegalArgumentException if the target cannot receive an import
   */
  ImportPlan plan(Snapshot model, UUID targetId, byte[] bytes, String source, Supplier<UUID> ids)
      throws InterchangeException;

  /**
   * {@link #plan}, and with {@code replace} also deleting what the target held and the file no
   * longer does (re-importing a text file that is the target's whole content). Formats that cannot
   * tell refuse a replace.
   */
  default ImportPlan plan(
      Snapshot model,
      UUID targetId,
      byte[] bytes,
      String source,
      Supplier<UUID> ids,
      boolean replace)
      throws InterchangeException {
    if (replace)
      throw new IllegalArgumentException(id() + " imports are additive: it cannot replace");
    return plan(model, targetId, bytes, source, ids);
  }
}
