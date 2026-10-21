package dev.architect.storage;

import java.util.List;

/**
 * Outcome of resolving interrupted saves. {@code problems} explains a {@link Outcome#BLOCKED}
 * transaction, whose journal is kept untouched.
 */
public record RecoveryResult(List<Outcome> outcomes, List<String> problems) {
  public enum Outcome {
    /** The save had not reached its commit point; the model was never changed. */
    DISCARDED_UNCOMMITTED,
    /** The committed save was completed. */
    ROLLED_FORWARD,
    /** Staged bytes were unusable; the files were restored to their pre-save content. */
    ROLLED_BACK,
    /** Files hold unexpected content; nothing was changed. */
    BLOCKED
  }

  public RecoveryResult {
    outcomes = List.copyOf(outcomes);
    problems = List.copyOf(problems);
  }

  public boolean resolved() {
    return !outcomes.contains(Outcome.BLOCKED);
  }
}
