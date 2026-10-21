package dev.architect.commands;

import dev.architect.model.*;
import dev.architect.storage.*;
import java.io.IOException;
import java.nio.file.Path;
import java.util.*;
import java.util.function.Supplier;

/**
 * An editable model directory: a {@link ModelEditor} bound to a locked {@link ModelStore}.
 *
 * <ul>
 *   <li><b>Lock</b>: opening takes the model's exclusive writer lock until {@link #close()}.
 *   <li><b>Dirty state</b>: the session is dirty while the in-memory state differs from the files
 *       it last loaded or saved. Undoing back to the saved state makes it clean again.
 *   <li><b>Saving</b>: {@link #save()} writes only changed records through the journaled storage
 *       transaction. It never creates a Git commit and never overwrites files changed on disk since
 *       they were loaded: it fails with {@link ExternalChangeException} instead.
 *   <li><b>External changes</b>: {@link #checkDisk()} compares the files with the session's
 *       baseline; {@link #reload()} merges external changes with unsaved edits record by record and
 *       reports conflicting records instead of choosing a side. A {@link ExternalChangeWatcher} can
 *       trigger the check.
 *   <li><b>Recovery</b>: a save that fails during its journaled transaction puts the session in
 *       {@link Status#RECOVERY_REQUIRED}: editing and saving are blocked until {@link #recover()}
 *       completes the interrupted transaction and reconciles the in-memory edits with the result.
 * </ul>
 *
 * Undo history lives in memory only. It survives saves and is cleared by reloads, whose external
 * changes may invalidate it.
 */
public final class ModelSession implements AutoCloseable {
  public enum Status {
    OPEN,
    /** A save failed; only {@link #recover()}, {@link #saveCopy} and {@link #close()} work. */
    RECOVERY_REQUIRED,
    CLOSED
  }

  private final Path root;
  private final ModelEditor editor;

  /** Null only after a failed save closed it for journal recovery. */
  private ModelStore store;

  /** The content of the files as last loaded, saved or adopted: the base for reconciliation. */
  private ModelSnapshot clean;

  private Status status = Status.OPEN;

  /** How the store writes; replaced only by fault-injection tests. */
  interface Saver {
    SaveResult save(ModelStore store, ModelSnapshot snapshot) throws IOException;
  }

  Saver saver = ModelStore::save;

  private ModelSession(ModelStore store, Supplier<UUID> ids, int historyLimit) {
    this.root = store.root();
    this.store = store;
    this.clean = store.snapshot();
    this.editor = new ModelEditor(clean, ids, historyLimit);
  }

  /** Creates a new model directory (absent or empty) and opens it. */
  public static ModelSession create(Path root, String name) throws IOException {
    return create(root, UUID.randomUUID(), name, UUID::randomUUID);
  }

  public static ModelSession create(Path root, UUID modelId, String name, Supplier<UUID> ids)
      throws IOException {
    ModelEditor.validateConfiguration(ids, ModelEditor.DEFAULT_HISTORY_LIMIT);
    try {
      UmlRules.checkName(name);
    } catch (IllegalArgumentException e) {
      throw new IllegalArgumentException("Invalid model name: " + e.getMessage(), e);
    }
    return fromStore(
        ModelStore.create(root, modelId, name), ids, ModelEditor.DEFAULT_HISTORY_LIMIT);
  }

  /**
   * Opens a model for editing.
   *
   * @throws ModelLockedException if another session holds the model's lock
   * @throws ModelNotWritableException if the model has storage errors or an interrupted save
   *     (diagnostic {@code RECOVERY_PENDING}: run {@link #recoverDirectory} first)
   */
  public static ModelSession open(Path root) throws IOException {
    return open(root, UUID::randomUUID, ModelEditor.DEFAULT_HISTORY_LIMIT);
  }

  public static ModelSession open(Path root, Supplier<UUID> ids, int historyLimit)
      throws IOException {
    ModelEditor.validateConfiguration(ids, historyLimit);
    return fromStore(ModelStore.open(root), ids, historyLimit);
  }

  private static ModelSession fromStore(ModelStore store, Supplier<UUID> ids, int historyLimit)
      throws IOException {
    try {
      return new ModelSession(store, ids, historyLimit);
    } catch (RuntimeException | Error failure) {
      try {
        store.close();
      } catch (IOException closeFailure) {
        failure.addSuppressed(closeFailure);
      }
      throw failure;
    }
  }

  /** Completes or rolls back interrupted saves of a model that is not open. */
  public static RecoveryResult recoverDirectory(Path root) throws IOException {
    return Journal.recover(root);
  }

  public Path root() {
    return root;
  }

  public synchronized Status status() {
    return status;
  }

  /** Storage warnings from opening (for example non-canonical files). */
  public synchronized List<Diagnostic> storageDiagnostics() {
    requireStore();
    return store.diagnostics();
  }

  // Editing: delegated to the editor while the session is open.

  public ModelState state() {
    return editor.state();
  }

  public synchronized CommitResult execute(Command command) {
    requireOpen();
    return editor.execute(command);
  }

  public synchronized CommitResult execute(String label, List<? extends Command> commands) {
    requireOpen();
    return editor.execute(label, commands);
  }

  public synchronized CommitResult execute(
      String label, Long expectedRevision, List<? extends Command> commands) {
    requireOpen();
    return editor.execute(label, expectedRevision, commands);
  }

  public Preview preview(List<? extends Command> commands) {
    return editor.preview(commands);
  }

  public DeletionImpact previewDelete(Collection<UUID> ids) {
    return editor.previewDelete(ids);
  }

  public synchronized Optional<CommitResult> undo() {
    requireOpen();
    return editor.undo();
  }

  public synchronized Optional<CommitResult> redo() {
    requireOpen();
    return editor.redo();
  }

  /** Reverts one specific transaction; see {@link ModelEditor#undoTransaction}. */
  public synchronized CommitResult undoTransaction(
      UUID transactionId, String label, Long expectedRevision) {
    requireOpen();
    return editor.undoTransaction(transactionId, label, expectedRevision);
  }

  public boolean canUndo() {
    return editor.canUndo();
  }

  public boolean canRedo() {
    return editor.canRedo();
  }

  public Optional<Transaction> nextUndo() {
    return editor.nextUndo();
  }

  public Optional<Transaction> nextRedo() {
    return editor.nextRedo();
  }

  public List<Transaction> history() {
    return editor.history();
  }

  public void addListener(ModelListener listener) {
    editor.addListener(listener);
  }

  public void removeListener(ModelListener listener) {
    editor.removeListener(listener);
  }

  public boolean isDirty() {
    return editor.isDirty();
  }

  /** Every unsaved change, whoever made it; this is exactly what {@link #save()} will persist. */
  public ModelDelta pendingChanges() {
    return editor.pendingChanges();
  }

  // Persistence.

  /**
   * Saves the current state. Writes only changed records; an unchanged model writes nothing.
   *
   * @throws ExternalChangeException if files the save would touch changed on disk; nothing is
   *     overwritten and the session stays dirty ({@link #reload()} to reconcile)
   * @throws IOException if the journaled transaction failed; check {@link #status()}: if it is
   *     {@link Status#RECOVERY_REQUIRED}, call {@link #recover()}
   */
  public synchronized SaveResult save() throws IOException {
    requireOpen();
    editor.checkNotNotifying();
    var snapshot = editor.state().snapshot();
    try {
      var result = saver.save(store, snapshot);
      clean = snapshot;
      editor.markSaved();
      return result;
    } catch (IOException | RuntimeException e) {
      if (store.isRecoveryRequired()) status = Status.RECOVERY_REQUIRED;
      throw e;
    }
  }

  /**
   * Writes the current in-memory state as a new model in an absent or empty directory, without
   * changing this session. Use it to keep unsaved work before discarding it.
   */
  public SaveResult saveCopy(Path target) throws IOException {
    var snapshot = editor.state().snapshot();
    var root = (UmlModel) snapshot.elements().get(snapshot.modelId());
    try (var copy = ModelStore.create(target, snapshot.modelId(), root.name())) {
      return copy.save(snapshot);
    }
  }

  /** Model-relative files that differ on disk from what this session last loaded or saved. */
  public synchronized SortedSet<String> checkDisk() {
    requireStore();
    return store.changedOnDisk(ModelReader.load(root));
  }

  /**
   * Reconciles external changes: records changed only on disk are taken, records changed only in
   * memory stay as unsaved edits, and records changed on both sides are reported as conflicts
   * without changing anything. A successful reload clears undo history.
   */
  public synchronized ReloadResult reload() throws IOException {
    requireOpen();
    return reconcile(false);
  }

  /**
   * Replaces the in-memory state with the disk content, discarding unsaved edits and undo history.
   * Also allowed after a save failure once {@link #recover()} has resolved the journal.
   */
  public synchronized ReloadResult reloadDiscardingChanges() throws IOException {
    requireStore();
    if (store.isRecoveryRequired())
      throw new IllegalStateException("Recover the interrupted save first");
    var result = reconcile(true);
    if (result.outcome() != ReloadResult.Outcome.BLOCKED) status = Status.OPEN;
    return result;
  }

  private ReloadResult reconcile(boolean discardLocal) throws IOException {
    editor.checkNotNotifying();
    var disk = ModelReader.load(root);
    var changed = store.changedOnDisk(disk);
    if (!disk.writable())
      return new ReloadResult(
          ReloadResult.Outcome.BLOCKED,
          changed,
          new TreeSet<>(),
          disk.diagnostics().stream().filter(Diagnostic::isError).toList(),
          ModelDelta.EMPTY);
    if (!disk.snapshot().modelId().equals(editor.state().snapshot().modelId()))
      return new ReloadResult(
          ReloadResult.Outcome.BLOCKED,
          changed,
          new TreeSet<>(),
          List.of(
              Diagnostic.error(
                  "MODEL_REPLACED",
                  ModelLayout.MANIFEST,
                  "The directory now holds a different model; close and open it instead")),
          ModelDelta.EMPTY);
    var current = editor.state().snapshot();
    if (changed.isEmpty() && !discardLocal)
      return new ReloadResult(
          ReloadResult.Outcome.UNCHANGED, changed, new TreeSet<>(), List.of(), ModelDelta.EMPTY);
    ModelSnapshot next;
    if (discardLocal) {
      next = disk.snapshot();
    } else {
      var merge = ThreeWay.merge(clean, current, disk.snapshot());
      if (!merge.clean())
        return new ReloadResult(
            ReloadResult.Outcome.CONFLICT, changed, merge.conflicts(), List.of(), ModelDelta.EMPTY);
      next = merge.merged();
    }
    store.adopt(disk);
    clean = disk.snapshot();
    var applied = ModelDelta.between(current, next);
    editor.reload(
        next, disk.snapshot(), discardLocal ? "Reload from disk" : "Reload external changes");
    return new ReloadResult(
        ReloadResult.Outcome.RELOADED, changed, new TreeSet<>(), List.of(), applied);
  }

  /**
   * After a failed save: completes or rolls back the interrupted journaled transaction, reopens the
   * files and merges the unsaved in-memory edits with the recovered content record by record (as
   * {@link #reload()} does). The session is open again when both steps succeed. If the journal is
   * blocked (files hold unexpected content) nothing changes and the model stays unlocked until a
   * later attempt succeeds. If the merge finds conflicts the session stays in {@link
   * Status#RECOVERY_REQUIRED}: keep work with {@link #saveCopy}, then {@link
   * #reloadDiscardingChanges()}.
   */
  public synchronized RecoveryOutcome recover() throws IOException {
    editor.checkNotNotifying();
    if (status != Status.RECOVERY_REQUIRED)
      throw new IllegalStateException("The session does not need recovery");
    var journal = new RecoveryResult(List.of(), List.of());
    if (store != null && store.isRecoveryRequired()) {
      // Journal recovery takes the model lock itself.
      store.close();
      store = null;
    }
    if (store == null) {
      journal = Journal.recover(root);
      if (!journal.resolved()) return new RecoveryOutcome(journal, null);
      store = ModelStore.open(root);
    }
    var disk = store.snapshot();
    var current = editor.state().snapshot();
    var merge = ThreeWay.merge(clean, current, disk);
    if (!merge.clean())
      return new RecoveryOutcome(
          journal,
          new ReloadResult(
              ReloadResult.Outcome.CONFLICT,
              new TreeSet<>(),
              merge.conflicts(),
              List.of(),
              ModelDelta.EMPTY));
    clean = disk;
    editor.reload(merge.merged(), disk, "Recover interrupted save");
    status = Status.OPEN;
    return new RecoveryOutcome(
        journal,
        new ReloadResult(
            ReloadResult.Outcome.RELOADED,
            new TreeSet<>(),
            new TreeSet<>(),
            List.of(),
            ModelDelta.between(current, merge.merged())));
  }

  /**
   * @param journal what recovery did with the interrupted transaction
   * @param reload the reconciliation of in-memory edits, or null if the journal was blocked
   */
  public record RecoveryOutcome(RecoveryResult journal, ReloadResult reload) {
    /** True when the session is open again. */
    public boolean resolved() {
      return reload != null && reload.outcome() == ReloadResult.Outcome.RELOADED;
    }
  }

  @Override
  public synchronized void close() throws IOException {
    if (status == Status.CLOSED) return;
    editor.checkNotNotifying();
    status = Status.CLOSED;
    if (store != null) store.close();
  }

  private void requireOpen() {
    if (status == Status.CLOSED) throw new IllegalStateException("The session is closed");
    if (status == Status.RECOVERY_REQUIRED)
      throw new IllegalStateException("A save failed; recover the session before editing");
  }

  private void requireStore() {
    if (status == Status.CLOSED) throw new IllegalStateException("The session is closed");
    if (store == null)
      throw new IllegalStateException("The interrupted save is not recovered; call recover()");
  }
}
