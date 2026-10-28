package dev.architect.desktop;

import dev.architect.commands.generic.*;
import dev.architect.profiles.ProfileEnvironment;
import dev.architect.storage.SaveResult;
import java.io.IOException;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import javax.swing.SwingUtilities;

/**
 * The single open format-2 model of a profile window: one {@link Session} (holding the model's
 * writer lock) and the UI listeners. Every edit of the window goes through the session's generic
 * command engine, so tree, canvas, palette and property edits share one undo history and the same
 * profile rules as headless commands and MCP. Call on the event dispatch thread; listeners are
 * notified there.
 */
final class ProfileModelWorkspace implements AutoCloseable {
  interface Listener {
    /** The model's state changed (edit, undo, redo, reload or save). */
    default void modelChanged(Event event) {}

    /** A model was opened or closed. */
    default void workspaceChanged() {}
  }

  private final ProfileRuntime runtime;
  private final List<Listener> listeners = new CopyOnWriteArrayList<>();
  private final Event.Listener sessionListener = e -> onEdt(() -> fire(e));
  private Session session;

  ProfileModelWorkspace(ProfileRuntime runtime) {
    this.runtime = Objects.requireNonNull(runtime);
  }

  ProfileRuntime runtime() {
    return runtime;
  }

  void addListener(Listener l) {
    listeners.add(Objects.requireNonNull(l));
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
    install(Session.create(directory, name, environment));
  }

  void open(Path directory) throws IOException {
    requireNoneOpen();
    install(
        Session.open(
            directory,
            runtime.capabilities(),
            runtime.checks(),
            UUID::randomUUID,
            Editor.DEFAULT_HISTORY_LIMIT));
  }

  private void install(Session opened) {
    session = opened;
    session.editor().addListener(sessionListener);
    for (var l : listeners) l.workspaceChanged();
  }

  CommitResult execute(String label, List<? extends Edit> edits) {
    return session().execute(label, edits);
  }

  CommitResult execute(Edit edit) {
    return session().execute(edit);
  }

  Optional<CommitResult> undo() {
    return session().undo();
  }

  Optional<CommitResult> redo() {
    return session().redo();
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
      closing.close();
    } finally {
      for (var l : listeners) l.workspaceChanged();
    }
  }

  private void requireNoneOpen() {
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
