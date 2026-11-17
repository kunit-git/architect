package dev.architect.application;

import dev.architect.application.ModelSessions.OpenOptions;
import dev.architect.commands.generic.Session;
import dev.architect.profiles.ProfileEnvironment;
import dev.architect.project.Project;
import dev.architect.project.ProjectException;
import dev.architect.project.ProjectManifest.ModelEntry;
import dev.architect.project.ProjectModels;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * The models of one project open for editing side by side (docs/projects.md): the desktop window
 * and an MCP server each hold one. Every model is opened through {@link ModelSessions}; another
 * model is seen as saved, so a save of one model (or a model added to the project) gives every
 * other open model a fresh view of the project.
 *
 * <p>Closing never asks about unsaved changes: the caller decides (the desktop prompts, MCP
 * refuses).
 */
public final class OpenModels implements AutoCloseable {
  /** What happened to the set of open models; called on the thread that caused it. */
  public interface Listener {
    void opened(UUID model, Session session);

    void closed(UUID model);

    /** {@code model}'s view of the other models was renewed (its {@code foreign()} changed). */
    default void refreshed(UUID model) {}
  }

  private final ModelSessions sessions;
  private Project project;
  private final Map<UUID, Session> open = new LinkedHashMap<>();
  private final Map<UUID, Runnable> saveHooks = new HashMap<>();
  private final List<Listener> listeners = new CopyOnWriteArrayList<>();

  public OpenModels(Project project, ModelSessions sessions) {
    this.project = Objects.requireNonNull(project);
    this.sessions = Objects.requireNonNull(sessions);
  }

  public void addListener(Listener listener) {
    listeners.add(Objects.requireNonNull(listener));
  }

  public void removeListener(Listener listener) {
    listeners.remove(listener);
  }

  public synchronized Project project() {
    return project;
  }

  /** Re-reads the project file, after the project was changed elsewhere. */
  public void reloadProject() throws IOException {
    synchronized (this) {
      project = Project.open(project.root());
    }
    refreshAll(null);
  }

  /** The open models in opening order. */
  public synchronized Map<UUID, Session> all() {
    return Collections.unmodifiableMap(new LinkedHashMap<>(open));
  }

  public synchronized Optional<Session> get(UUID model) {
    return Optional.ofNullable(open.get(model));
  }

  public synchronized boolean isOpen(UUID model) {
    return open.containsKey(model);
  }

  /**
   * Opens a model of the project, or returns it when it is already open.
   *
   * @throws ProjectException {@code NOT_FOUND} when the project lists no such model
   * @throws dev.architect.storage.ModelLockedException if another session holds its lock
   * @throws dev.architect.storage.ModelNotWritableException if it cannot be edited
   */
  public Session open(UUID model) throws IOException {
    return open(model, OpenOptions.DEFAULT);
  }

  public Session open(UUID model, OpenOptions options) throws IOException {
    Session session;
    synchronized (this) {
      var existing = open.get(model);
      if (existing != null) return existing;
      var entry =
          project
              .model(model)
              .orElseThrow(
                  () -> new ProjectException("NOT_FOUND", "The project has no model " + model));
      session = sessions.open(project.folder(entry), options);
      add(model, session);
    }
    for (var l : listeners) l.opened(model, session);
    return session;
  }

  /**
   * Creates a model of {@code environment} in the project and opens it; the other open models see
   * it from now on.
   */
  public Session create(String name, ProfileEnvironment environment) throws IOException {
    ModelEntry entry;
    synchronized (this) {
      var created = project.createModel(name, environment);
      project = created.project();
      entry = created.model();
    }
    var session = open(entry.id());
    refreshAll(entry.id());
    return session;
  }

  /** Closes {@code model}, discarding unsaved changes; nothing happens when it is not open. */
  public void close(UUID model) throws IOException {
    Session session;
    synchronized (this) {
      session = open.remove(model);
      if (session == null) return;
      var hook = saveHooks.remove(model);
      if (hook != null) session.removeSaveListener(hook);
    }
    try {
      session.close();
    } finally {
      for (var l : listeners) l.closed(model);
    }
  }

  /** Closes every open model, discarding unsaved changes. */
  @Override
  public void close() throws IOException {
    IOException failure = null;
    for (var model : all().keySet()) {
      try {
        close(model);
      } catch (IOException e) {
        if (failure == null) failure = e;
        else failure.addSuppressed(e);
      }
    }
    if (failure != null) throw failure;
  }

  private void add(UUID model, Session session) {
    open.put(model, session);
    Runnable hook = () -> refreshAll(model);
    saveHooks.put(model, hook);
    session.addSaveListener(hook);
  }

  /** Gives every open model except {@code saved} a fresh view of the other models as saved. */
  private void refreshAll(UUID saved) {
    Map<UUID, Session> others;
    Project current;
    synchronized (this) {
      others = new LinkedHashMap<>(open);
      current = project;
    }
    others.remove(saved);
    var caps = sessions.runtime().capabilities();
    for (var e : others.entrySet()) {
      e.getValue().setForeignModels(new ProjectModels(current, e.getKey(), caps));
      for (var l : listeners) l.refreshed(e.getKey());
    }
  }
}
