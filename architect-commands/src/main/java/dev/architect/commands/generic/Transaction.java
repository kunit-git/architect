package dev.architect.commands.generic;

import dev.architect.profiles.model.Delta;
import java.util.*;

/**
 * One committed, undoable unit of change.
 *
 * @param id unique transaction ID
 * @param label the description shown in undo menus
 * @param delta the record-level change, the profile binding included; undo applies its inverse
 * @param revision the session revision it produced
 * @param environment the digest of the environment it was checked under and produced (ADR 0015 §4)
 */
public record Transaction(UUID id, String label, Delta delta, long revision, String environment) {
  public Transaction {
    Objects.requireNonNull(id);
    Objects.requireNonNull(label);
    Objects.requireNonNull(delta);
    Objects.requireNonNull(environment);
  }
}
