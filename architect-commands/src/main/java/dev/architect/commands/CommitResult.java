package dev.architect.commands;

import dev.architect.model.ModelDelta;
import java.util.*;

/**
 * Outcome of an accepted transaction, undo or redo.
 *
 * @param transaction what was applied; its delta is empty when the commands changed nothing, in
 *     which case no revision, undo entry or event was produced
 * @param state the resulting state
 * @param created IDs of elements, diagrams and views created by the commands, in creation order
 */
public record CommitResult(Transaction transaction, ModelState state, List<UUID> created) {
  public CommitResult {
    Objects.requireNonNull(transaction);
    Objects.requireNonNull(state);
    created = List.copyOf(created);
  }

  public ModelDelta delta() {
    return transaction.delta();
  }

  public boolean changed() {
    return !transaction.delta().isEmpty();
  }
}
