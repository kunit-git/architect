package dev.architect.commands.generic;

import dev.architect.commands.CommandException;
import dev.architect.model.Diagnostic;

/**
 * A transaction, preview receipt or change set named an environment digest that is no longer the
 * model's (ADR 0015 §4): replaying it would interpret its values under other definitions. Nothing
 * was changed.
 */
public final class StaleEnvironmentException extends CommandException {
  public StaleEnvironmentException(String expected, String actual) {
    super(
        Diagnostic.error(
            "STALE_ENVIRONMENT",
            null,
            "The model's profile environment is "
                + actual
                + ", not the expected "
                + expected
                + "; re-read the profile and retry"));
  }
}
