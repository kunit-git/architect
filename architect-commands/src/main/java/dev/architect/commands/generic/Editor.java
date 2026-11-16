package dev.architect.commands.generic;

import dev.architect.commands.CommandException;
import dev.architect.commands.StaleRevisionException;
import dev.architect.profiles.ConstraintCheck;
import dev.architect.profiles.Finding;
import dev.architect.profiles.Validation;
import dev.architect.profiles.model.*;
import dev.architect.validation.SnapshotValidator;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Supplier;

/**
 * The in-memory editing engine of a format-2 model: the single place its state changes. Every edit
 * is a transaction of one or more {@link Edit}s applied atomically or not at all. An accepted
 * transaction may not introduce value/type or structural findings, which come from the profile's
 * descriptors and rules as well as the generic checks; pre-existing ones may be repaired step by
 * step, and semantic findings never block. Compound edits are validated after all their steps.
 *
 * <p>Each transaction records the environment digest it was checked under. Undo and redo apply
 * recorded deltas, which carry profile binding changes, so history is never reinterpreted under a
 * different definition version; a caller holding a preview passes its revision and digest and is
 * refused as stale when either moved. Thread-safe; changes are serialized.
 */
public final class Editor {
  public static final int DEFAULT_HISTORY_LIMIT = 1000;

  private final UUID sessionId = UUID.randomUUID();
  private final Supplier<UUID> ids;
  private final int historyLimit;
  private final Deque<Transaction> undo = new ArrayDeque<>();
  private final Deque<Transaction> redo = new ArrayDeque<>();
  private final List<Event.Listener> listeners = new CopyOnWriteArrayList<>();
  private State state;
  private Delta sinceClean = Delta.EMPTY;
  private boolean notifying;

  public Editor(Snapshot snapshot) {
    this(snapshot, UUID::randomUUID, DEFAULT_HISTORY_LIMIT, Map.of());
  }

  /**
   * @param ids generator for new record and member IDs
   * @param historyLimit maximum number of undo entries
   * @param checks the installed constraint capabilities, by capability ID
   */
  public Editor(
      Snapshot snapshot,
      Supplier<UUID> ids,
      int historyLimit,
      Map<String, ConstraintCheck> checks) {
    if (historyLimit < 1) throw new IllegalArgumentException("History limit must be positive");
    this.ids = Objects.requireNonNull(ids);
    this.historyLimit = historyLimit;
    this.state =
        new State(sessionId, 0, snapshot, Index.of(snapshot), new SnapshotValidator(checks));
  }

  /**
   * Resolves references to the other models of the project from now on (docs/projects.md); the
   * revision is unchanged. Undo history stays valid: foreign items are never part of a delta.
   */
  public synchronized void setForeignModels(dev.architect.profiles.model.ForeignModels foreign) {
    state = state.with(foreign);
  }

  public synchronized State state() {
    return state;
  }

  public CommitResult execute(Edit edit) {
    return execute(edit.label(), List.of(edit));
  }

  public CommitResult execute(String label, List<? extends Edit> edits) {
    return execute(label, null, null, edits);
  }

  /**
   * Applies {@code edits} as one transaction.
   *
   * @param expectedRevision if not null, rejected with {@link StaleRevisionException} unless the
   *     state is still at this revision
   * @param expectedEnvironment if not null, rejected with {@link StaleEnvironmentException} unless
   *     the model is still interpreted under this environment digest
   * @throws CommandException if an edit fails or the result would add blocking findings; the state
   *     is then unchanged
   */
  public synchronized CommitResult execute(
      String label, Long expectedRevision, String expectedEnvironment, List<? extends Edit> edits) {
    checkNotNotifying();
    checkCurrent(expectedRevision, expectedEnvironment);
    var preview = compute(edits);
    if (preview.delta().isEmpty())
      return new CommitResult(
          new Transaction(
              UUID.randomUUID(), label, preview.delta(), state.revision(), state.environment()),
          state,
          preview.created());
    rejectIntroduced(preview);
    var transaction =
        new Transaction(
            UUID.randomUUID(),
            label,
            preview.delta(),
            state.revision() + 1,
            preview.result().environment());
    undo.push(transaction);
    while (undo.size() > historyLimit) undo.removeLast();
    redo.clear();
    commit(
        state.next(transaction.revision(), preview.result().snapshot(), preview.result().index()),
        preview.delta(),
        Event.Kind.EXECUTE,
        label);
    return new CommitResult(transaction, state, preview.created());
  }

  /** What a transaction would do, without changing anything; rejected like {@link #execute}. */
  public synchronized Preview preview(List<? extends Edit> edits) {
    var preview = compute(edits);
    rejectIntroduced(preview);
    return preview;
  }

  /** What deleting {@code ids} would remove and change; nothing is modified. */
  public synchronized DeleteItems.Impact previewDelete(Collection<UUID> ids) {
    return new DeleteItems(new TreeSet<>(ids)).impact(new EditScope(state, this.ids));
  }

  private void checkCurrent(Long expectedRevision, String expectedEnvironment) {
    if (expectedRevision != null && expectedRevision != state.revision())
      throw new StaleRevisionException(expectedRevision, state.revision());
    if (expectedEnvironment != null && !expectedEnvironment.equals(state.environment()))
      throw new StaleEnvironmentException(expectedEnvironment, state.environment());
  }

  private Preview compute(List<? extends Edit> edits) {
    var scope = new EditScope(state, ids);
    for (var edit : edits) {
      try {
        edit.execute(scope);
      } catch (IllegalArgumentException e) {
        // A value rejected by a record constructor, for example negative bounds.
        throw Reject.of(Reject.INVALID_VALUE, e.getMessage());
      }
    }
    follow(scope);
    if (!scope.snapshot().binding().equals(state.snapshot().binding()))
      ChangeProfile.requireUnused(state.snapshot(), scope.snapshot());
    var delta = scope.delta();
    if (delta.isEmpty()) return new Preview(state, state, delta, scope.createdIds());
    var next = delta.applyTo(state.snapshot());
    var result = state.next(state.revision(), next, state.index().apply(delta, next));
    return new Preview(state, result, delta, scope.createdIds());
  }

  /**
   * Writes what the environment's edit policies say follows from the edits so far (ADR 0018), once
   * per transaction: their own records are not followed again.
   */
  private static void follow(EditScope scope) {
    var policies = scope.env().editPolicies();
    if (policies.isEmpty()) return;
    var delta = scope.delta();
    if (delta.isEmpty() || delta.items().isEmpty()) return;
    var changed = Set.copyOf(delta.items().keySet());
    var before = scope.base().snapshot();
    var after = scope.snapshot();
    var writes = new ArrayList<dev.architect.model.generic.Item>();
    for (var policy : policies) writes.addAll(policy.follow(scope.env(), before, after, changed));
    for (var item : writes) {
      var current = after.item(item.id()).orElse(null);
      if (current == null)
        throw Reject.of(Reject.INVALID_VALUE, "An edit policy wrote a missing item", item.id());
      if (!current.equals(item)) scope.put(item);
    }
  }

  private void rejectIntroduced(Preview preview) {
    if (preview.delta().isEmpty()) return;
    var added =
        Validation.introduced(
            preview.base().structuralFindings(), preview.result().structuralFindings());
    if (!added.isEmpty())
      throw new CommandException(added.stream().map(Finding::diagnostic).toList());
  }

  /** Finding identity that ignores message text, which may contain labels that change. */
  static List<Object> identity(Finding f) {
    var d = f.diagnostic();
    return List.of(d.code(), Objects.toString(d.path()), d.ids());
  }

  public synchronized boolean canUndo() {
    return !undo.isEmpty();
  }

  public synchronized boolean canRedo() {
    return !redo.isEmpty();
  }

  public synchronized Optional<Transaction> nextUndo() {
    return Optional.ofNullable(undo.peek());
  }

  public synchronized Optional<Transaction> nextRedo() {
    return Optional.ofNullable(redo.peek());
  }

  /** Undo entries, oldest first. */
  public synchronized List<Transaction> history() {
    return List.copyOf(undo).reversed();
  }

  /** Reverts the latest transaction, restoring its records and binding. */
  public synchronized Optional<CommitResult> undo() {
    checkNotNotifying();
    var transaction = undo.poll();
    if (transaction == null) return Optional.empty();
    redo.push(transaction);
    return Optional.of(replay(transaction, transaction.delta().inverse(), Event.Kind.UNDO));
  }

  /**
   * Reverts one transaction of the undo history, for example an agent's change set. The latest one
   * is undone as by {@link #undo()}. An earlier entry is reverted only if none of its records
   * changed since; the reversal is then a new transaction labelled {@code label} (so it can itself
   * be undone), the original leaves the history and redo history is cleared.
   *
   * @param expectedRevision if not null, rejected with {@link StaleRevisionException} unless the
   *     state is still at this revision
   * @throws CommandException {@code UNDO_UNAVAILABLE} if the transaction is not in the undo
   *     history, {@code UNDO_CONFLICT} if later edits changed its records, or a blocking code if
   *     reverting it now would break the model; nothing is changed
   */
  public synchronized CommitResult undoTransaction(
      UUID transactionId, String label, Long expectedRevision) {
    checkNotNotifying();
    checkCurrent(expectedRevision, null);
    var transaction =
        undo.stream()
            .filter(t -> t.id().equals(transactionId))
            .findFirst()
            .orElseThrow(
                () ->
                    Reject.of(
                        "UNDO_UNAVAILABLE",
                        "Transaction "
                            + transactionId
                            + " is not in the undo history (already undone, cleared by a reload"
                            + " or too old)"));
    if (transaction == undo.peek()) return undo().orElseThrow();
    var inverse = transaction.delta().inverse();
    var conflicts = inverse.conflictsWith(state.snapshot());
    if (!conflicts.isEmpty())
      throw Reject.of(
          "UNDO_CONFLICT",
          "Later edits changed records of '" + transaction.label() + "'; it cannot be undone alone",
          conflicts.toArray(UUID[]::new));
    var next = inverse.applyTo(state.snapshot());
    var result = state.next(state.revision(), next, state.index().apply(inverse, next));
    rejectIntroduced(new Preview(state, result, inverse, List.of()));
    var reversal =
        new Transaction(
            UUID.randomUUID(), label, inverse, state.revision() + 1, result.environment());
    undo.remove(transaction);
    undo.push(reversal);
    redo.clear();
    commit(
        state.next(reversal.revision(), result.snapshot(), result.index()),
        inverse,
        Event.Kind.EXECUTE,
        label);
    return new CommitResult(reversal, state, List.of());
  }

  /** Re-applies the latest undone transaction. */
  public synchronized Optional<CommitResult> redo() {
    checkNotNotifying();
    var transaction = redo.poll();
    if (transaction == null) return Optional.empty();
    undo.push(transaction);
    return Optional.of(replay(transaction, transaction.delta(), Event.Kind.REDO));
  }

  private CommitResult replay(Transaction transaction, Delta delta, Event.Kind kind) {
    // Linear history guarantees every record and the binding still have the delta's before value.
    var snapshot = delta.applyTo(state.snapshot());
    var next = state.next(state.revision() + 1, snapshot, state.index().apply(delta, snapshot));
    commit(next, delta, kind, transaction.label());
    return new CommitResult(
        new Transaction(
            transaction.id(), transaction.label(), delta, next.revision(), next.environment()),
        next,
        List.of());
  }

  public synchronized boolean isDirty() {
    return !sinceClean.isEmpty();
  }

  /** Every unsaved change since the clean state, the binding included. */
  public synchronized Delta pendingChanges() {
    return sinceClean;
  }

  /** Declares the current state saved; undo history is kept. */
  public synchronized void markSaved() {
    checkNotNotifying();
    sinceClean = Delta.EMPTY;
    notifyListeners(new Event(Event.Kind.SAVED, state, "Save", Delta.EMPTY, false));
  }

  /**
   * Replaces the content after an external change or recovery, clearing history whose deltas may no
   * longer apply. {@code clean} is the content now on disk.
   */
  public synchronized State reload(Snapshot next, Snapshot clean, String label) {
    checkNotNotifying();
    var delta = Delta.between(state.snapshot(), next);
    undo.clear();
    redo.clear();
    sinceClean = Delta.between(clean, next);
    state = state.next(state.revision() + 1, next, state.index().apply(delta, next));
    notifyListeners(new Event(Event.Kind.RELOAD, state, label, delta, isDirty()));
    return state;
  }

  public void addListener(Event.Listener listener) {
    listeners.add(Objects.requireNonNull(listener));
  }

  public void removeListener(Event.Listener listener) {
    listeners.remove(listener);
  }

  private void commit(State next, Delta delta, Event.Kind kind, String label) {
    state = next;
    sinceClean = sinceClean.then(delta);
    notifyListeners(new Event(kind, next, label, delta, isDirty()));
  }

  private void notifyListeners(Event event) {
    notifying = true;
    try {
      for (var listener : listeners) {
        try {
          listener.changed(event);
        } catch (RuntimeException e) {
          var thread = Thread.currentThread();
          thread.getUncaughtExceptionHandler().uncaughtException(thread, e);
        }
      }
    } finally {
      notifying = false;
    }
  }

  synchronized void checkNotNotifying() {
    if (notifying)
      throw new IllegalStateException("Listeners must not change the model from a notification");
  }
}
