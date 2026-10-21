package dev.architect.commands;

import dev.architect.model.Diagnostic;

/** A transaction named an expected revision that is no longer current. Nothing was changed. */
public final class StaleRevisionException extends CommandException {
  private final long expected;
  private final long actual;

  public StaleRevisionException(long expected, long actual) {
    super(
        Diagnostic.error(
            "STALE_REVISION",
            null,
            "The model is at revision "
                + actual
                + ", not the expected revision "
                + expected
                + "; re-read the model and retry"));
    this.expected = expected;
    this.actual = actual;
  }

  public long expected() {
    return expected;
  }

  public long actual() {
    return actual;
  }
}
