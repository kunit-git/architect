package dev.architect.commands;

import dev.architect.model.*;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Supplier;

/**
 * The in-memory editing engine: the single place where model state changes. Every edit is a
 * transaction of one or more {@link Command}s that is applied atomically or not at all. An accepted
 * transaction may not introduce structural validation errors; semantic findings never block it.
 * Each accepted transaction becomes one undo entry holding its record-level delta, so undo and redo
 * restore exactly the previous record values.
 *
 * <p>All methods are thread-safe; changes are serialized. Readers should take a {@link #state()}
 * and work on that immutable value. The editor has no storage; {@link ModelSession} adds files,
 * locking and saving on top of it.
 */
public final class ModelEditor {
  public static final int DEFAULT_HISTORY_LIMIT = 1000;

  private final UUID sessionId = UUID.randomUUID();
  private final Supplier<UUID> ids;
  private final int historyLimit;
  private final Deque<Transaction> undo = new ArrayDeque<>();
  private final Deque<Transaction> redo = new ArrayDeque<>();
  private final List<ModelListener> listeners = new CopyOnWriteArrayList<>();
  private ModelState state;
  private ModelDelta sinceClean = ModelDelta.EMPTY;
  private boolean notifying;

  public ModelEditor(ModelSnapshot snapshot) {
    this(snapshot, UUID::randomUUID, DEFAULT_HISTORY_LIMIT);
  }

  /**
   * @param ids generator for new element, diagram and view IDs; random v4 UUIDs in production, a
   *     seeded sequence in tests
   * @param historyLimit maximum number of undo entries; the oldest are dropped
   */
  public ModelEditor(ModelSnapshot snapshot, Supplier<UUID> ids, int historyLimit) {
    validateConfiguration(ids, historyLimit);
    this.ids = ids;
    this.historyLimit = historyLimit;
    this.state = new ModelState(sessionId, 0, snapshot, ModelIndex.of(snapshot));
  }

  static void validateConfiguration(Supplier<UUID> ids, int historyLimit) {
    if (historyLimit < 1) throw new IllegalArgumentException("History limit must be positive");
    Objects.requireNonNull(ids);
  }

  public synchronized ModelState state() {
    return state;
  }

  public CommitResult execute(Command command) {
    return execute(command.label(), List.of(command));
  }

  public CommitResult execute(String label, List<? extends Command> commands) {
    return execute(label, null, commands);
  }

  /**
   * Applies {@code commands} as one transaction.
   *
   * @param expectedRevision if not null, the transaction is rejected with {@link
   *     StaleRevisionException} unless the state is still at this revision
   * @throws CommandException if any command fails or the result would add structural errors; the
   *     state is then unchanged
   */
  public synchronized CommitResult execute(
      String label, Long expectedRevision, List<? extends Command> commands) {
    checkNotNotifying();
    if (expectedRevision != null && expectedRevision != state.revision())
      throw new StaleRevisionException(expectedRevision, state.revision());
    var preview = compute(commands);
    var transaction =
        new Transaction(UUID.randomUUID(), label, preview.delta(), state.revision() + 1);
    if (preview.delta().isEmpty())
      return new CommitResult(
          new Transaction(transaction.id(), label, preview.delta(), state.revision()),
          state,
          preview.created());
    rejectNewStructuralErrors(preview);
    undo.push(transaction);
    while (undo.size() > historyLimit) undo.removeLast();
    redo.clear();
    commit(
        new ModelState(
            sessionId,
            transaction.revision(),
            preview.result().snapshot(),
            preview.result().index()),
        preview.delta(),
        ModelChange.Kind.EXECUTE,
        label);
    return new CommitResult(transaction, state, preview.created());
  }

  /**
   * Computes what a transaction would do without changing anything.
   *
   * @throws CommandException if a command fails or the result would add structural errors
   */
  public synchronized Preview preview(List<? extends Command> commands) {
    var preview = compute(commands);
    rejectNewStructuralErrors(preview);
    return preview;
  }

  /** What deleting {@code ids} would remove and change; nothing is modified. */
  public synchronized DeletionImpact previewDelete(Collection<UUID> ids) {
    return CommandSupport.deletionImpact(new EditContext(state, this.ids), ids);
  }

  private Preview compute(List<? extends Command> commands) {
    var ctx = new EditContext(state, ids);
    for (var command : commands) {
      try {
        command.execute(ctx);
      } catch (IllegalArgumentException e) {
        // A value rejected by a record constructor (for example an invalid multiplicity).
        throw Problems.reject(Problems.INVALID_VALUE, e.getMessage());
      }
    }
    ctx.finish();
    var delta = ctx.delta();
    var result =
        delta.isEmpty()
            ? state
            : new ModelState(
                sessionId,
                state.revision(),
                delta.applyTo(state.snapshot()),
                state.index().apply(delta));
    return new Preview(state, result, delta, ctx.createdIds());
  }

  private void rejectNewStructuralErrors(Preview preview) {
    if (preview.delta().isEmpty()) return;
    var before = new HashSet<Object>();
    for (var d : state.structuralDiagnostics()) before.add(identity(d));
    var added =
        preview.result().structuralDiagnostics().stream()
            .filter(d -> !before.contains(identity(d)))
            .toList();
    if (!added.isEmpty()) throw new CommandException(added);
  }

  /** Diagnostic identity that ignores message text, which may contain labels that change. */
  static Object identity(Diagnostic d) {
    return List.of(d.code(), Objects.toString(d.path()), d.ids());
  }

  public synchronized boolean canUndo() {
    return !undo.isEmpty();
  }

  public synchronized boolean canRedo() {
    return !redo.isEmpty();
  }

  /** The transaction {@link #undo()} would revert. */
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

  /** Reverts the latest transaction. Empty if there is nothing to undo. */
  public synchronized Optional<CommitResult> undo() {
    checkNotNotifying();
    var transaction = undo.poll();
    if (transaction == null) return Optional.empty();
    redo.push(transaction);
    return Optional.of(replay(transaction, transaction.delta().inverse(), ModelChange.Kind.UNDO));
  }

  /** Re-applies the latest undone transaction. Empty if there is nothing to redo. */
  public synchronized Optional<CommitResult> redo() {
    checkNotNotifying();
    var transaction = redo.poll();
    if (transaction == null) return Optional.empty();
    undo.push(transaction);
    return Optional.of(replay(transaction, transaction.delta(), ModelChange.Kind.REDO));
  }

  /**
   * Reverts one specific transaction from the undo history, which need not be the latest. This is
   * the constrained reversal agents use: it never reverts any other transaction. The latest entry
   * is undone as by {@link #undo()}. An earlier entry is reverted only if none of its records
   * changed since; the reversal is then a new transaction labelled {@code label} (so it can itself
   * be undone), the original leaves the history and redo history is cleared.
   *
   * @param expectedRevision if not null, rejected with {@link StaleRevisionException} unless the
   *     state is still at this revision
   * @throws CommandException {@code UNDO_UNAVAILABLE} if the transaction is not in the undo history
   *     (already undone, cleared by a reload or dropped by the history limit), {@code
   *     UNDO_CONFLICT} if later edits changed its records, or a structural code if reverting it now
   *     would break the model; nothing is changed
   */
  public synchronized CommitResult undoTransaction(
      UUID transactionId, String label, Long expectedRevision) {
    checkNotNotifying();
    if (expectedRevision != null && expectedRevision != state.revision())
      throw new StaleRevisionException(expectedRevision, state.revision());
    var transaction =
        undo.stream()
            .filter(t -> t.id().equals(transactionId))
            .findFirst()
            .orElseThrow(
                () ->
                    Problems.reject(
                        "UNDO_UNAVAILABLE",
                        "Transaction "
                            + transactionId
                            + " is not in the undo history (already undone, cleared by a reload"
                            + " or too old)"));
    if (transaction == undo.peek()) return undo().orElseThrow();
    var inverse = transaction.delta().inverse();
    var conflicts = inverse.conflictsWith(state.snapshot());
    if (!conflicts.isEmpty())
      throw Problems.reject(
          "UNDO_CONFLICT",
          "Later edits changed records of '" + transaction.label() + "'; it cannot be undone alone",
          conflicts.toArray(UUID[]::new));
    var result =
        new ModelState(
            sessionId,
            state.revision(),
            inverse.applyTo(state.snapshot()),
            state.index().apply(inverse));
    rejectNewStructuralErrors(new Preview(state, result, inverse, List.of()));
    var reversal = new Transaction(UUID.randomUUID(), label, inverse, state.revision() + 1);
    undo.remove(transaction);
    undo.push(reversal);
    redo.clear();
    commit(
        new ModelState(sessionId, reversal.revision(), result.snapshot(), result.index()),
        inverse,
        ModelChange.Kind.EXECUTE,
        label);
    return new CommitResult(reversal, state, List.of());
  }

  private CommitResult replay(Transaction transaction, ModelDelta delta, ModelChange.Kind kind) {
    // Linear history guarantees every record still has the delta's "before" value.
    var next =
        new ModelState(
            sessionId,
            state.revision() + 1,
            delta.applyTo(state.snapshot()),
            state.index().apply(delta));
    commit(next, delta, kind, transaction.label());
    return new CommitResult(
        new Transaction(transaction.id(), transaction.label(), delta, next.revision()),
        next,
        List.of());
  }

  /** True when the state differs from the last clean (saved or loaded) state. */
  public synchronized boolean isDirty() {
    return !sinceClean.isEmpty();
  }

  /** All unsaved record changes since the clean state, whoever made them. */
  public synchronized ModelDelta pendingChanges() {
    return sinceClean;
  }

  /** Declares the current state saved. Undo history is kept; undoing makes the state dirty. */
  public synchronized void markSaved() {
    checkNotNotifying();
    sinceClean = ModelDelta.EMPTY;
    notifyListeners(
        new ModelChange(ModelChange.Kind.SAVED, state, "Save", ModelDelta.EMPTY, false));
  }

  /**
   * Replaces the content (after an external change or recovery), clearing undo and redo history,
   * whose deltas may no longer apply.
   *
   * @param next the new content
   * @param clean the content now on disk; the difference to {@code next} is the unsaved state
   */
  public synchronized ModelState reload(ModelSnapshot next, ModelSnapshot clean, String label) {
    checkNotNotifying();
    var delta = ModelDelta.between(state.snapshot(), next);
    undo.clear();
    redo.clear();
    sinceClean = ModelDelta.between(clean, next);
    var newState =
        new ModelState(sessionId, state.revision() + 1, next, state.index().apply(delta));
    state = newState;
    notifyListeners(new ModelChange(ModelChange.Kind.RELOAD, newState, label, delta, isDirty()));
    return newState;
  }

  public void addListener(ModelListener listener) {
    listeners.add(Objects.requireNonNull(listener));
  }

  public void removeListener(ModelListener listener) {
    listeners.remove(listener);
  }

  private void commit(ModelState next, ModelDelta delta, ModelChange.Kind kind, String label) {
    state = next;
    sinceClean = sinceClean.then(delta);
    notifyListeners(new ModelChange(kind, next, label, delta, isDirty()));
  }

  private void notifyListeners(ModelChange change) {
    notifying = true;
    try {
      for (var listener : listeners) {
        try {
          listener.modelChanged(change);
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
