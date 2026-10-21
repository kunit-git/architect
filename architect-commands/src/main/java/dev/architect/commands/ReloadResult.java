package dev.architect.commands;

import dev.architect.model.*;
import java.util.*;

/**
 * Outcome of reconciling the session with the model files on disk.
 *
 * @param outcome what happened
 * @param changedPaths model-relative files that differ from the session's baseline
 * @param conflicts IDs of records changed both in memory and on disk (for {@link Outcome#CONFLICT})
 * @param diagnostics storage errors that make the disk content unreadable (for {@link
 *     Outcome#BLOCKED}), for example Git conflict markers during a merge
 * @param applied the change applied to the in-memory state (for {@link Outcome#RELOADED})
 */
public record ReloadResult(
    Outcome outcome,
    SortedSet<String> changedPaths,
    SortedSet<UUID> conflicts,
    List<Diagnostic> diagnostics,
    ModelDelta applied) {
  public enum Outcome {
    /** The disk matches the session's baseline; nothing changed. */
    UNCHANGED,
    /** External changes were merged with unsaved in-memory edits; undo history was cleared. */
    RELOADED,
    /**
     * The same records changed in memory and on disk. Nothing changed: save a copy, then reload
     * discarding local changes, or resolve on disk.
     */
    CONFLICT,
    /** The disk content cannot be loaded for editing. Nothing changed. */
    BLOCKED
  }

  public ReloadResult {
    Objects.requireNonNull(outcome);
    changedPaths = Collections.unmodifiableSortedSet(new TreeSet<>(changedPaths));
    conflicts = Collections.unmodifiableSortedSet(new TreeSet<>(conflicts));
    diagnostics = List.copyOf(diagnostics);
    Objects.requireNonNull(applied);
  }
}
