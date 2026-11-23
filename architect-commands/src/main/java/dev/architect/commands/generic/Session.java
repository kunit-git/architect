package dev.architect.commands.generic;

import dev.architect.commands.CommandException;
import dev.architect.model.Diagnostic;
import dev.architect.profiles.*;
import dev.architect.profiles.model.*;
import dev.architect.storage.*;
import java.io.IOException;
import java.nio.file.Path;
import java.util.*;
import java.util.function.Supplier;

/**
 * An editable format-2 model directory: an {@link Editor} bound to a locked {@link GenericStore},
 * with the lock, dirty-state, save, external-change and recovery behaviour of an editable model.
 * The profile binding is part of the content: a save after a profile change writes the package
 * copies, lock and manifest with the records in one journaled transaction; a reload or recovery
 * that changes the binding validates the reconciled records under the resulting environment and
 * reports their blocking findings instead of adopting them.
 */
public final class Session implements AutoCloseable {
  public enum Status {
    OPEN,
    /** A save failed; only {@link #recover()}, {@link #saveCopy} and {@link #close()} work. */
    RECOVERY_REQUIRED,
    CLOSED
  }

  private final Path root;
  private final Capabilities capabilities;
  private final Editor editor;
  private GenericStore store;

  /** The state as last loaded or saved; read without the session's lock. */
  private volatile Snapshot clean;

  private Status status = Status.OPEN;

  /** How the store writes; replaced only by fault-injection tests. */
  interface Saver {
    SaveResult save(GenericStore store, Snapshot snapshot) throws IOException;
  }

  Saver saver = GenericStore::save;

  private final List<Runnable> savedListeners = new java.util.concurrent.CopyOnWriteArrayList<>();

  /**
   * Runs {@code listener} whenever the {@linkplain #savedSnapshot saved state} changed: after every
   * successful {@link #save()}, and after a reload or recovery that adopted the files. Runs on the
   * thread that changed it, holding the session's lock.
   */
  public void addSavedListener(Runnable listener) {
    savedListeners.add(Objects.requireNonNull(listener));
  }

  public void removeSavedListener(Runnable listener) {
    savedListeners.remove(listener);
  }

  /**
   * The model as last loaded or saved: what the files hold, as far as this session knows, and what
   * the project's other models see (docs/projects.md). Immutable and read without I/O or the
   * session's lock; a later save, reload or recovery replaces it.
   */
  public Snapshot savedSnapshot() {
    return clean;
  }

  private void savedChanged() {
    for (var listener : savedListeners) listener.run();
  }

  private Session(
      GenericStore store, Capabilities capabilities, Supplier<UUID> ids, int historyLimit) {
    this.root = store.root();
    this.store = store;
    this.capabilities = capabilities;
    this.clean = store.snapshot();
    this.editor = new Editor(clean, ids, historyLimit);
  }

  /**
   * Creates a model selecting {@code environment}'s root profile in an absent or empty directory.
   */
  public static Session create(Path root, String name, ProfileEnvironment environment)
      throws IOException {
    return create(root, UUID.randomUUID(), name, environment, UUID::randomUUID);
  }

  public static Session create(
      Path root, UUID modelId, String name, ProfileEnvironment environment, Supplier<UUID> ids)
      throws IOException {
    var initial = Snapshot.create(modelId, name, environment, ids);
    var problems = new dev.architect.validation.SnapshotValidator().structural(initial);
    if (!problems.isEmpty())
      throw new CommandException(problems.stream().map(Finding::diagnostic).toList());
    var store = GenericStore.create(root, initial);
    // The environment was compiled with these capabilities; a reload or recovery recompiles the
    // profile with them.
    return from(store, environment.capabilities(), ids, Editor.DEFAULT_HISTORY_LIMIT);
  }

  /**
   * Opens a model for editing.
   *
   * @throws ModelLockedException if another session holds the lock
   * @throws ModelNotWritableException if the model has storage or profile errors, is of another
   *     format version, or has an interrupted save
   */
  public static Session open(Path root) throws IOException {
    return open(root, Capabilities.none(), UUID::randomUUID, Editor.DEFAULT_HISTORY_LIMIT);
  }

  public static Session open(
      Path root, Capabilities capabilities, Supplier<UUID> ids, int historyLimit)
      throws IOException {
    return from(GenericStore.open(root, capabilities), capabilities, ids, historyLimit);
  }

  private static Session from(
      GenericStore store, Capabilities capabilities, Supplier<UUID> ids, int historyLimit)
      throws IOException {
    try {
      return new Session(store, capabilities, ids, historyLimit);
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

  public synchronized List<Diagnostic> storageDiagnostics() {
    requireStore();
    return store.diagnostics();
  }

  public Editor editor() {
    return editor;
  }

  public State state() {
    return editor.state();
  }

  /** Resolves references to other models of the project from now on (docs/projects.md). */
  public void setForeignModels(dev.architect.profiles.model.ForeignModels foreign) {
    editor.setForeignModels(foreign);
  }

  public synchronized CommitResult execute(Edit edit) {
    requireOpen();
    return editor.execute(edit);
  }

  public synchronized CommitResult execute(String label, List<? extends Edit> edits) {
    requireOpen();
    return editor.execute(label, edits);
  }

  public synchronized CommitResult execute(
      String label, Long expectedRevision, String expectedEnvironment, List<? extends Edit> edits) {
    requireOpen();
    return editor.execute(label, expectedRevision, expectedEnvironment, edits);
  }

  public Preview preview(List<? extends Edit> edits) {
    return editor.preview(edits);
  }

  public synchronized Optional<CommitResult> undo() {
    requireOpen();
    return editor.undo();
  }

  /** Reverts one specific transaction; see {@link Editor#undoTransaction}. */
  public synchronized CommitResult undoTransaction(
      UUID transactionId, String label, Long expectedRevision) {
    requireOpen();
    return editor.undoTransaction(transactionId, label, expectedRevision);
  }

  public synchronized Optional<CommitResult> redo() {
    requireOpen();
    return editor.redo();
  }

  public boolean isDirty() {
    return editor.isDirty();
  }

  public Delta pendingChanges() {
    return editor.pendingChanges();
  }

  /**
   * Saves the current state, writing only changed files; an unchanged model writes nothing and an
   * ordinary edit never rewrites the lock or the package copies.
   */
  public synchronized SaveResult save() throws IOException {
    requireOpen();
    editor.checkNotNotifying();
    refreshReferences();
    var snapshot = editor.state().snapshot();
    SaveResult result;
    try (var t = Trace.Stats.start("save › write files")) {
      result = saver.save(store, snapshot);
      clean = snapshot;
      editor.markSaved();
    } catch (IOException | RuntimeException e) {
      if (store.isRecoveryRequired()) status = Status.RECOVERY_REQUIRED;
      throw e;
    }
    savedChanged();
    return result;
  }

  /**
   * Updates the table of references to other models before a save ({@link RefreshReferences}), as
   * its own undoable transaction; nothing happens when it is up to date. A rejection (which a
   * table-only change should never cause) leaves the table as it is.
   */
  private void refreshReferences() {
    if (dev.architect.profiles.model.ForeignRefs.of(editor.state().snapshot()).isEmpty()) return;
    try {
      editor.execute(new RefreshReferences());
    } catch (dev.architect.commands.CommandException e) {
      // Saved with the table as it is.
    }
  }

  /** Writes the current state as a new model in an absent or empty directory. */
  public SaveResult saveCopy(Path target) throws IOException {
    var snapshot = editor.state().snapshot();
    try (var copy = GenericStore.create(target, snapshot)) {
      return new SaveResult(new ArrayList<>(GenericRecords.all(snapshot).keySet()), List.of());
    }
  }

  public synchronized SortedSet<String> checkDisk() {
    requireStore();
    try (var t = Trace.Stats.start("disk check (file watcher)")) {
      return store.changedOnDisk(GenericReader.load(root, capabilities));
    }
  }

  /**
   * Reconciles external changes record by record; unchanged records are adopted, records changed on
   * both sides conflict.
   */
  public synchronized Reload reload() throws IOException {
    requireOpen();
    return reconcile(false);
  }

  /** Replaces the in-memory state with the disk content, discarding unsaved edits and history. */
  public synchronized Reload reloadDiscardingChanges() throws IOException {
    requireStore();
    if (store.isRecoveryRequired())
      throw new IllegalStateException("Recover the interrupted save first");
    var result = reconcile(true);
    if (result.outcome() != Reload.Outcome.BLOCKED) status = Status.OPEN;
    return result;
  }

  private Reload reconcile(boolean discardLocal) throws IOException {
    editor.checkNotNotifying();
    var disk = GenericReader.load(root, capabilities);
    var changed = store.changedOnDisk(disk);
    if (!disk.writable())
      return blocked(changed, disk.diagnostics().stream().filter(Diagnostic::isError).toList());
    if (!disk.snapshot().modelId().equals(editor.state().snapshot().modelId()))
      return blocked(
          changed,
          List.of(
              Diagnostic.error(
                  "MODEL_REPLACED",
                  ModelLayout.MANIFEST,
                  "The directory now holds a different model; close and open it instead")));
    var current = editor.state().snapshot();
    if (changed.isEmpty() && !discardLocal)
      return new Reload(Reload.Outcome.UNCHANGED, changed, new TreeSet<>(), List.of(), Delta.EMPTY);
    Snapshot next;
    if (discardLocal) next = disk.snapshot();
    else {
      var merge = ThreeWay.merge(clean, current, disk.snapshot());
      if (!merge.clean())
        return new Reload(
            Reload.Outcome.CONFLICT, changed, merge.conflicts(), List.of(), Delta.EMPTY);
      next = merge.merged();
      var introduced = introduced(disk.snapshot(), next);
      if (!introduced.isEmpty()) return blocked(changed, introduced);
    }
    store.adopt(disk);
    clean = disk.snapshot();
    var applied = Delta.between(current, next);
    editor.reload(
        next, disk.snapshot(), discardLocal ? "Reload from disk" : "Reload external changes");
    savedChanged();
    return new Reload(Reload.Outcome.RELOADED, changed, new TreeSet<>(), List.of(), applied);
  }

  /** Blocking findings of a reconciled state that neither the disk nor memory had alone. */
  private List<Diagnostic> introduced(Snapshot disk, Snapshot merged) {
    var validator = new dev.architect.validation.SnapshotValidator();
    var before = new ArrayList<>(validator.structural(disk));
    before.addAll(editor.state().structuralFindings());
    return Validation.introduced(before, validator.structural(merged)).stream()
        .map(Finding::diagnostic)
        .toList();
  }

  private static Reload blocked(SortedSet<String> changed, List<Diagnostic> diagnostics) {
    return new Reload(Reload.Outcome.BLOCKED, changed, new TreeSet<>(), diagnostics, Delta.EMPTY);
  }

  /**
   * After a failed save: completes or rolls back the journaled transaction, which covers profile
   * files and records alike, reopens the files and reconciles the unsaved edits with the result.
   */
  public synchronized Reload recover() throws IOException {
    editor.checkNotNotifying();
    if (status != Status.RECOVERY_REQUIRED)
      throw new IllegalStateException("The session does not need recovery");
    if (store != null && store.isRecoveryRequired()) {
      store.close();
      store = null;
    }
    if (store == null) {
      var journal = Journal.recover(root);
      if (!journal.resolved())
        return blocked(
            new TreeSet<>(),
            journal.problems().stream()
                .map(p -> Diagnostic.error("RECOVERY_BLOCKED", null, p))
                .toList());
      store = GenericStore.open(root, capabilities);
    }
    var disk = store.snapshot();
    var current = editor.state().snapshot();
    var merge = ThreeWay.merge(clean, current, disk);
    if (!merge.clean())
      return new Reload(
          Reload.Outcome.CONFLICT, new TreeSet<>(), merge.conflicts(), List.of(), Delta.EMPTY);
    clean = disk;
    editor.reload(merge.merged(), disk, "Recover interrupted save");
    status = Status.OPEN;
    savedChanged();
    return new Reload(
        Reload.Outcome.RELOADED,
        new TreeSet<>(),
        new TreeSet<>(),
        List.of(),
        Delta.between(current, merge.merged()));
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
