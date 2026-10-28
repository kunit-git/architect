package dev.architect.commands.generic;

import dev.architect.model.Diagnostic;
import dev.architect.profiles.model.Delta;
import java.util.*;

/**
 * Outcome of reconciling a format-2 session with the files on disk.
 *
 * @param conflicts IDs of records changed in memory and on disk; the model ID stands for the
 *     profile binding
 * @param diagnostics why the disk content cannot be loaded, for {@code BLOCKED}
 * @param applied the change applied to the in-memory state, for {@code RELOADED}
 */
public record Reload(
    Outcome outcome,
    SortedSet<String> changedPaths,
    SortedSet<UUID> conflicts,
    List<Diagnostic> diagnostics,
    Delta applied) {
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

  public Reload {
    Objects.requireNonNull(outcome);
    changedPaths = Collections.unmodifiableSortedSet(new TreeSet<>(changedPaths));
    conflicts = Collections.unmodifiableSortedSet(new TreeSet<>(conflicts));
    diagnostics = List.copyOf(diagnostics);
    Objects.requireNonNull(applied);
  }
}
