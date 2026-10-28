package dev.architect.commands.generic;

import dev.architect.profiles.model.Delta;
import java.util.*;

/**
 * Outcome of an accepted transaction, undo or redo.
 *
 * @param created IDs of items, diagrams and views the edits created, in creation order
 */
public record CommitResult(Transaction transaction, State state, List<UUID> created) {
  public CommitResult {
    Objects.requireNonNull(transaction);
    Objects.requireNonNull(state);
    created = List.copyOf(created);
  }

  public Delta delta() {
    return transaction.delta();
  }

  public boolean changed() {
    return !transaction.delta().isEmpty();
  }
}
