package dev.architect.commands.generic;

import dev.architect.profiles.model.Delta;

/**
 * A notification that the session state changed.
 *
 * @param dirty whether the state now differs from the last saved (or loaded) content
 */
public record Event(Kind kind, State state, String label, Delta delta, boolean dirty) {
  public enum Kind {
    EXECUTE,
    UNDO,
    REDO,
    /** Content replaced from disk (external change or recovery); undo history was cleared. */
    RELOAD,
    /** The current state was saved; it is now the clean state. */
    SAVED
  }

  /** Receives events synchronously, in revision order; must not edit from the callback. */
  @FunctionalInterface
  public interface Listener {
    void changed(Event event);
  }
}
