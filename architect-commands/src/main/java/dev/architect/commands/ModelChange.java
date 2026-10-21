package dev.architect.commands;

import dev.architect.model.ModelDelta;

/**
 * A notification that the session state changed.
 *
 * @param kind what happened
 * @param state the state after the change
 * @param label the transaction label (for undo and redo, the original transaction's label)
 * @param delta the record-level change applied; empty for {@link Kind#SAVED}
 * @param dirty whether the state now differs from the last saved (or loaded) content
 */
public record ModelChange(
    Kind kind, ModelState state, String label, ModelDelta delta, boolean dirty) {
  public enum Kind {
    EXECUTE,
    UNDO,
    REDO,
    /** Content replaced from disk (external change or recovery); undo history was cleared. */
    RELOAD,
    /** The current state was saved; it is now the clean state. */
    SAVED
  }
}
