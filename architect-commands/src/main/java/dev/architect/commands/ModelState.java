package dev.architect.commands;

import dev.architect.model.*;
import dev.architect.validation.ModelValidator;
import java.util.*;

/**
 * One committed state of an editing session: the snapshot, its index and its revision. States are
 * immutable, so a reader holding one sees a consistent model however long its analysis takes.
 * Diagnostics are computed on first request and cached.
 */
public final class ModelState {
  private final UUID sessionId;
  private final long revision;
  private final ModelSnapshot snapshot;
  private final ModelIndex index;
  private volatile List<Diagnostic> structural;
  private volatile List<Diagnostic> diagnostics;

  ModelState(UUID sessionId, long revision, ModelSnapshot snapshot, ModelIndex index) {
    this.sessionId = Objects.requireNonNull(sessionId);
    this.revision = revision;
    this.snapshot = Objects.requireNonNull(snapshot);
    this.index = Objects.requireNonNull(index);
  }

  /** Identifies the editing session; revisions are only comparable within one session. */
  public UUID sessionId() {
    return sessionId;
  }

  /** Increases with every committed change (execute, undo, redo, reload) within the session. */
  public long revision() {
    return revision;
  }

  public ModelSnapshot snapshot() {
    return snapshot;
  }

  public ModelIndex index() {
    return index;
  }

  /** Structural findings; an edit may not add to them. */
  public List<Diagnostic> structuralDiagnostics() {
    var result = structural;
    if (result == null) structural = result = ModelValidator.validateStructure(snapshot);
    return result;
  }

  /** All validation findings (structural and semantic), sorted. */
  public List<Diagnostic> diagnostics() {
    var result = diagnostics;
    if (result == null) {
      var all = new ArrayList<>(structuralDiagnostics());
      all.addAll(ModelValidator.validateSemantics(snapshot));
      all.sort(Diagnostic.ORDER);
      diagnostics = result = List.copyOf(all);
    }
    return result;
  }

  /** Owned elements in tree order ({@link ModelSnapshot#TREE_ORDER}), from the index. */
  public List<Element> children(UUID ownerId) {
    return index.children(ownerId).stream()
        .map(snapshot.elements()::get)
        .sorted(ModelSnapshot.TREE_ORDER)
        .toList();
  }

  /** Diagrams owned by an element, ordered by name then ID. */
  public List<Diagram> diagrams(UUID ownerId) {
    return index.diagrams(ownerId).stream()
        .map(snapshot.diagrams()::get)
        .sorted(Comparator.comparing(Diagram::name).thenComparing(Diagram::id))
        .toList();
  }
}
