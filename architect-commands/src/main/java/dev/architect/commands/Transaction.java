package dev.architect.commands;

import dev.architect.model.ModelDelta;
import java.util.*;

/**
 * One committed, undoable unit of change.
 *
 * @param id unique transaction ID (for activity history and, later, agent receipts)
 * @param label the description shown in undo menus
 * @param delta the record-level change it made; undo applies its inverse
 * @param revision the session revision it produced
 */
public record Transaction(UUID id, String label, ModelDelta delta, long revision) {
  public Transaction {
    Objects.requireNonNull(id);
    Objects.requireNonNull(label);
    Objects.requireNonNull(delta);
  }
}
