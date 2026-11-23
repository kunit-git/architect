package dev.architect.desktop;

import dev.architect.application.ApplicationRuntime;
import dev.architect.application.ModelSessions;
import dev.architect.commands.ExternalChangeWatcher;
import dev.architect.commands.generic.*;
import dev.architect.profiles.ProfileEnvironment;
import dev.architect.storage.SaveResult;
import java.io.IOException;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import javax.swing.SwingUtilities;

/**
 * One open format-2 model of a profile window: one {@link Session} (holding the model's writer
 * lock) and the UI listeners. Every edit of the model goes through the session's generic command
 * engine, so tree, canvas, palette and property edits share one undo history per model and the same
 * profile rules as headless commands and MCP. A window holds one or, inside a project, several
 * ({@link ProfileModelWorkspace}). Call on the event dispatch thread; listeners are notified there.
 */
final class ModelWorkspace implements AutoCloseable {
  interface Listener {
    /** The model's state changed (edit, undo, redo, reload or save). */
    default void modelChanged(Event event) {}

    /** A model was opened or closed, or the session status changed. */
    default void workspaceChanged() {}

    /** The watcher verified that model files changed on disk since they were loaded or saved. */
    default void externalChange(SortedSet<String> paths) {}
  }

  private final ApplicationRuntime runtime;
  private final List<Listener> listeners = new CopyOnWriteArrayList<>();
  private final Event.Listener sessionListener = e -> onEdt(() -> fire(e));
  private Session session;
  private ExternalChangeWatcher watcher;
  private final long watchSettleMillis;

  /** How the session is closed: by itself, or through the project's open models. */
  interface Closer {
    void close(Session session) throws IOException;
  }

  private Closer closer = Session::close;

  /**
   * @param watchSettleMillis quiet period before verifying file events; negative disables the
   *     watcher (saves verify the files regardless)
   */
  ModelWorkspace(ApplicationRuntime runtime, long watchSettleMillis) {
    this.runtime = Objects.requireNonNull(runtime);
    this.watchSettleMillis = watchSettleMillis;
  }

  ApplicationRuntime runtime() {
    return runtime;
  }

  void addListener(Listener l) {
    listeners.add(Objects.requireNonNull(l));
  }

  void removeListener(Listener l) {
    listeners.remove(l);
  }

  /** The open model's ID, or null when none is open. */
  java.util.UUID modelId() {
    return session == null ? null : session.state().snapshot().modelId();
  }

  /** The model's name, or "" when none is open. */
  String name() {
    if (session == null) return "";
    var s = session.state().snapshot();
    return dev.architect.profiles.model.Names.name(s, s.modelId());
  }

  /**
   * Takes over a session opened elsewhere (the project's open models), closed by {@code closer}.
   */
  void adopt(Session opened, Closer closer) {
    requireNoneOpen();
    this.closer = Objects.requireNonNull(closer);
    install(opened);
  }

  boolean isOpen() {
    return session != null;
  }

  Session session() {
    if (session == null) throw new IllegalStateException("No model is open");
    return session;
  }

  /** The current state, or null when no model is open. */
  State state() {
    return session == null ? null : session.state();
  }

  void create(Path directory, String name, ProfileEnvironment environment) throws IOException {
    requireNoneOpen();
    install(new ModelSessions(runtime).create(directory, name, environment));
  }

  /**
   * Opens a model with the runtime; its project, if any, resolves its references to the project's
   * other models before anyone sees the session.
   */
  void open(Path directory) throws IOException {
    requireNoneOpen();
    long start = System.nanoTime();
    var opened = new ModelSessions(runtime).open(directory);
    dev.architect.storage.Trace.log("session open: %.0f ms", dev.architect.storage.Trace.ms(start));
    install(opened);
  }

  private void install(Session opened) {
    session = opened;
    session.editor().addListener(sessionListener);
    if (watchSettleMillis >= 0) {
      var watched = opened;
      try {
        watcher =
            ExternalChangeWatcher.start(
                opened.root(),
                () -> {
                  try {
                    return watched.checkDisk();
                  } catch (RuntimeException e) {
                    return new TreeSet<>();
                  }
                },
                paths -> onEdt(() -> fireExternal(watched, paths)),
                watchSettleMillis);
      } catch (IOException e) {
        // File events are only hints; saves and explicit reloads still verify the files.
        watcher = null;
      }
    }
    for (var l : listeners) l.workspaceChanged();
  }

  private void fireExternal(Session from, SortedSet<String> paths) {
    if (session != from) return;
    for (var l : listeners) l.externalChange(paths);
  }

  /** Saves the current state as a new model in an absent or empty directory. */
  SaveResult saveCopy(Path target) throws IOException {
    return session().saveCopy(target);
  }

  Reload reloadDiscardingChanges() throws IOException {
    try {
      return session().reloadDiscardingChanges();
    } finally {
      for (var l : listeners) l.workspaceChanged();
    }
  }

  Reload recover() throws IOException {
    try {
      return session().recover();
    } finally {
      for (var l : listeners) l.workspaceChanged();
    }
  }

  /*
   * Every edit of the window ends here, from the tree, form, diagrams, tables and matrices alike;
   * with statistics on, each is timed including the refresh its listeners run.
   */

  CommitResult execute(String label, List<? extends Edit> edits) {
    try (var t = dev.architect.storage.Trace.Stats.start("edit (including refresh)")) {
      return session().execute(label, edits);
    }
  }

  CommitResult execute(Edit edit) {
    try (var t = dev.architect.storage.Trace.Stats.start("edit (including refresh)")) {
      return session().execute(edit);
    }
  }

  Optional<CommitResult> undo() {
    try (var t = dev.architect.storage.Trace.Stats.start("undo (including refresh)")) {
      return session().undo();
    }
  }

  Optional<CommitResult> redo() {
    try (var t = dev.architect.storage.Trace.Stats.start("redo (including refresh)")) {
      return session().redo();
    }
  }

  SaveResult save() throws IOException {
    try {
      return session().save();
    } finally {
      for (var l : listeners) l.workspaceChanged();
    }
  }

  Reload reload() throws IOException {
    return session().reload();
  }

  @Override
  public void close() throws IOException {
    if (session == null) return;
    var closing = session;
    session = null;
    closing.editor().removeListener(sessionListener);
    try {
      if (watcher != null) watcher.close();
    } catch (IOException e) {
      // Stopping the watcher is best effort.
    }
    watcher = null;
    var closeWith = closer;
    closer = Session::close;
    try {
      closeWith.close(closing);
    } finally {
      for (var l : listeners) l.workspaceChanged();
    }
  }

  void requireNoneOpen() {
    if (session != null) throw new IllegalStateException("Close the open model first");
  }

  private void fire(Event e) {
    if (session == null || !session.state().sessionId().equals(e.state().sessionId())) return;
    for (var l : listeners) l.modelChanged(e);
  }

  private static void onEdt(Runnable action) {
    if (SwingUtilities.isEventDispatchThread()) action.run();
    else SwingUtilities.invokeLater(action);
  }
}
