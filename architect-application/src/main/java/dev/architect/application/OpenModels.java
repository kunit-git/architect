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
 * model is seen as saved.
 *
 * <p>All open models share one {@link SavedModels}: each sees the others through a {@link
 * ProjectModels} view of it, which serves open models from memory and reads a model that is not
 * open once. When a model's saved state changes (save, reload, recovery), only the open models
 * whose reference table points into it are {@linkplain Listener#refreshed refreshed}: their cached
 * findings are dropped. The others keep their state.
 *
 * <p>Closing never asks about unsaved changes: the caller decides (the desktop prompts, MCP
 * refuses).
 */
public final class OpenModels implements AutoCloseable {
  /** What happened to the set of open models; called on the thread that caused it. */
  public interface Listener {
    void opened(UUID model, Session session);

    void closed(UUID model);

    /**
     * Another model that {@code model} references or shows changed as saved, or the project's
     * models changed: {@code model}'s findings and drawn foreign items are computed again.
     */
    default void refreshed(UUID model) {}
  }

  private final ModelSessions sessions;
  private final SavedModels saved;
  private Project project;
  private final Map<UUID, Session> open = new LinkedHashMap<>();
  private final Map<UUID, ProjectModels> views = new HashMap<>();
  private final Map<UUID, Runnable> saveHooks = new HashMap<>();
  private final List<Listener> listeners = new CopyOnWriteArrayList<>();

  public OpenModels(Project project, ModelSessions sessions) {
    this.project = Objects.requireNonNull(project);
    this.sessions = Objects.requireNonNull(sessions);
    this.saved = new SavedModels(this::project, this::get, sessions.runtime().capabilities());
    saved.onChanged(this::changedOnDisk);
  }

  /** The project's models as saved, shared by the open models' views (open ones from memory). */
  public SavedModels saved() {
    return saved;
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
    saved.refresh();
    refresh(all().keySet());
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
      var view = new ProjectModels(saved, model);
      session = sessions.open(project.folder(entry), options, view);
      saved.forget(model);
      add(model, session, view);
    }
    for (var l : listeners) l.opened(model, session);
    saved.refresh();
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
    // No open model can reference the new one yet; their views list it from now on.
    return open(entry.id());
  }

  /** Closes {@code model}, discarding unsaved changes; nothing happens when it is not open. */
  public void close(UUID model) throws IOException {
    Session session;
    synchronized (this) {
      session = open.remove(model);
      if (session == null) return;
      views.remove(model);
      var hook = saveHooks.remove(model);
      if (hook != null) session.removeSavedListener(hook);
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

  private void add(UUID model, Session session, ProjectModels view) {
    open.put(model, session);
    views.put(model, view);
    Runnable hook = () -> savedChanged(model);
    saveHooks.put(model, hook);
    session.addSavedListener(hook);
  }

  /**
   * {@code changed}'s saved state changed: refreshes the open models that depend on it, by their
   * current reference table (which lists every target of their unsaved edits too).
   */
  private void savedChanged(UUID changed) {
    refresh(dependents(Set.of(changed)));
    // A save is also when models that are not open are checked against their files, as each save
    // renewed every view before (changedOnDisk refreshes their dependents).
    saved.refresh();
  }

  /** Models that are not open changed on disk: refreshes the open models that depend on them. */
  private void changedOnDisk(Set<UUID> changed) {
    refresh(dependents(changed));
  }

  /** The open models, other than {@code changed}, whose reference table points into one of them. */
  private List<UUID> dependents(Set<UUID> changed) {
    var out = new ArrayList<UUID>();
    for (var e : all().entrySet()) {
      if (changed.contains(e.getKey())) continue;
      var references =
          dev.architect.profiles.model.ForeignRefs.models(e.getValue().state().snapshot());
      if (changed.stream().anyMatch(references::contains)) out.add(e.getKey());
    }
    return out;
  }

  /** Drops the cached findings of {@code models}, which see the others through their views. */
  private void refresh(Collection<UUID> models) {
    for (var model : models) {
      Session session;
      ProjectModels view;
      synchronized (this) {
        session = open.get(model);
        view = views.get(model);
      }
      if (session == null) continue;
      session.setForeignModels(view);
      for (var l : listeners) l.refreshed(model);
    }
  }
}
