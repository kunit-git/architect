package dev.architect.desktop;

import dev.architect.commands.*;
import dev.architect.storage.SaveResult;
import java.io.IOException;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import javax.swing.SwingUtilities;

/**
 * The desktop's single open model: one {@link ModelSession} (holding the model's writer lock), its
 * external-change watcher and the UI listeners. Every edit made through the desktop goes through
 * the session's command engine, so tree, property and (later) agent edits share one undo history.
 *
 * <p>Call methods on the Swing event dispatch thread. Listeners are notified on that thread, even
 * when a change was made on another thread (for example by an attached agent).
 */
public final class Workspace implements AutoCloseable {
  /** Receives workspace notifications on the event dispatch thread. */
  public interface Listener {
    /** The model's state changed (edit, undo, redo, reload or save). */
    default void modelChanged(ModelChange change) {}

    /** A model was opened or closed, or the session status changed. */
    default void workspaceChanged() {}

    /** The watcher verified that model files changed on disk since they were loaded or saved. */
    default void externalChange(SortedSet<String> paths) {}
  }

  private final List<Listener> listeners = new CopyOnWriteArrayList<>();
  private final long watchSettleMillis;
  private ModelSession session;
  private ExternalChangeWatcher watcher;
  private final ModelListener sessionListener = change -> onEdt(() -> fireModelChanged(change));

  /**
   * @param watchSettleMillis quiet period before verifying file events; negative disables the
   *     watcher (saves verify the files regardless)
   */
  public Workspace(long watchSettleMillis) {
    this.watchSettleMillis = watchSettleMillis;
  }

  public void addListener(Listener listener) {
    listeners.add(Objects.requireNonNull(listener));
  }

  public void removeListener(Listener listener) {
    listeners.remove(listener);
  }

  public boolean isOpen() {
    return session != null;
  }

  /** The open session; throws if none is open. */
  public ModelSession session() {
    if (session == null) throw new IllegalStateException("No model is open");
    return session;
  }

  public Optional<ModelSession> current() {
    return Optional.ofNullable(session);
  }

  /** The current state, or null when no model is open. */
  public ModelState state() {
    return session == null ? null : session.state();
  }

  /** Creates a model in an absent or empty directory and opens it. */
  public void create(Path directory, String name) throws IOException {
    requireNoneOpen();
    install(ModelSession.create(directory, name));
  }

  /**
   * Opens a model.
   *
   * @throws dev.architect.storage.ModelLockedException if another session holds its lock
   * @throws dev.architect.storage.ModelNotWritableException if it has storage errors or an
   *     interrupted save
   */
  public void open(Path directory) throws IOException {
    requireNoneOpen();
    install(ModelSession.open(directory));
  }

  /** Installs a session opened elsewhere (for example on a background thread). */
  public void install(ModelSession opened) {
    requireNoneOpen();
    session = opened;
    session.addListener(sessionListener);
    if (watchSettleMillis >= 0) {
      try {
        watcher =
            ExternalChangeWatcher.start(
                session, paths -> onEdt(() -> fireExternalChange(paths)), watchSettleMillis);
      } catch (IOException e) {
        // File events are only hints; saves and explicit reloads still verify the files.
        watcher = null;
      }
    }
    fireWorkspaceChanged();
  }

  /** Closes the model without saving and releases its lock. */
  @Override
  public void close() throws IOException {
    if (session == null) return;
    var closing = session;
    session = null;
    try {
      if (watcher != null) watcher.close();
    } finally {
      watcher = null;
      closing.removeListener(sessionListener);
      try {
        closing.close();
      } finally {
        fireWorkspaceChanged();
      }
    }
  }

  /** Executes commands as one undoable transaction; a rejected transaction changes nothing. */
  public CommitResult execute(String label, List<? extends Command> commands) {
    return session().execute(label, commands);
  }

  public CommitResult execute(Command command) {
    return session().execute(command);
  }

  public Optional<CommitResult> undo() {
    return session().undo();
  }

  public Optional<CommitResult> redo() {
    return session().redo();
  }

  public SaveResult save() throws IOException {
    try {
      return session().save();
    } finally {
      // A failed save may have changed the session status.
      fireWorkspaceChanged();
    }
  }

  public ReloadResult reload() throws IOException {
    return session().reload();
  }

  public ReloadResult reloadDiscardingChanges() throws IOException {
    try {
      return session().reloadDiscardingChanges();
    } finally {
      fireWorkspaceChanged();
    }
  }

  public ModelSession.RecoveryOutcome recover() throws IOException {
    try {
      return session().recover();
    } finally {
      fireWorkspaceChanged();
    }
  }

  private void requireNoneOpen() {
    if (session != null) throw new IllegalStateException("Close the open model first");
  }

  void fireWorkspaceChanged() {
    for (var l : listeners) l.workspaceChanged();
  }

  private void fireModelChanged(ModelChange change) {
    // A change from another thread may arrive after this model was closed.
    if (session == null || !session.state().sessionId().equals(change.state().sessionId())) return;
    for (var l : listeners) l.modelChanged(change);
  }

  private void fireExternalChange(SortedSet<String> paths) {
    if (session == null) return;
    for (var l : listeners) l.externalChange(paths);
  }

  private static void onEdt(Runnable action) {
    if (SwingUtilities.isEventDispatchThread()) action.run();
    else SwingUtilities.invokeLater(action);
  }
}
