package dev.architect.commands.generic;

import dev.architect.profiles.Finding;
import dev.architect.profiles.model.*;
import dev.architect.validation.SnapshotValidator;
import java.util.*;

/**
 * One committed state of a format-2 editing session: snapshot, index, revision and the profile
 * environment it is interpreted under. States are immutable; findings are computed on first request
 * and cached.
 */
public final class State {
  private final UUID sessionId;
  private final long revision;
  private final Snapshot snapshot;
  private final Index index;
  private final SnapshotValidator validator;
  private volatile List<Finding> structural;
  private volatile List<Finding> findings;

  State(
      UUID sessionId, long revision, Snapshot snapshot, Index index, SnapshotValidator validator) {
    this.sessionId = Objects.requireNonNull(sessionId);
    this.revision = revision;
    this.snapshot = Objects.requireNonNull(snapshot);
    this.index = Objects.requireNonNull(index);
    this.validator = Objects.requireNonNull(validator);
  }

  State next(long newRevision, Snapshot newSnapshot, Index newIndex) {
    return new State(sessionId, newRevision, newSnapshot, newIndex, validator);
  }

  public UUID sessionId() {
    return sessionId;
  }

  /** Increases with every committed change (execute, undo, redo, reload) within the session. */
  public long revision() {
    return revision;
  }

  public Snapshot snapshot() {
    return snapshot;
  }

  public Index index() {
    return index;
  }

  /** The digest of the profile environment this state is interpreted under (ADR 0015 §4). */
  public String environment() {
    return snapshot.binding().digest();
  }

  /** The other models of the project, read-only; {@link ForeignModels#NONE} outside one. */
  public dev.architect.profiles.model.ForeignModels foreign() {
    return validator.foreign();
  }

  private volatile Snapshot shown;

  /**
   * The snapshot as its diagrams show it: with the other models' items its views show, read-only
   * ({@link dev.architect.profiles.model.ModelContext#shown}). Only for drawing.
   */
  public Snapshot shown() {
    var result = shown;
    if (result == null)
      shown = result = dev.architect.profiles.model.ModelContext.shown(snapshot, foreign());
    return result;
  }

  /** This state validated with {@code foreign} resolving references to other models. */
  State with(dev.architect.profiles.model.ForeignModels foreign) {
    return new State(sessionId, revision, snapshot, index, validator.with(foreign));
  }

  /** Value/type and structural findings; an edit may not add to them. */
  public List<Finding> structuralFindings() {
    var result = structural;
    if (result == null) structural = result = validator.structural(snapshot);
    return result;
  }

  /** Every finding if already computed, without computing it. */
  public Optional<List<Finding>> cachedFindings() {
    return Optional.ofNullable(findings);
  }

  /** Every finding, semantic ones included, sorted. */
  public List<Finding> findings() {
    var result = findings;
    if (result == null) findings = result = validator.all(snapshot);
    return result;
  }
}
