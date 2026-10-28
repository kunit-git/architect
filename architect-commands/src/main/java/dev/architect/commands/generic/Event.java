package dev.architect.commands.generic;

import dev.architect.commands.ModelChange;
import dev.architect.profiles.model.Delta;

/**
 * A notification that the session state changed.
 *
 * @param dirty whether the state now differs from the last saved (or loaded) content
 */
public record Event(ModelChange.Kind kind, State state, String label, Delta delta, boolean dirty) {
  /** Receives events synchronously, in revision order; must not edit from the callback. */
  @FunctionalInterface
  public interface Listener {
    void changed(Event event);
  }
}
