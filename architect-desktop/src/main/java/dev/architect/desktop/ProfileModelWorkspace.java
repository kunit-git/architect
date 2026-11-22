package dev.architect.desktop;

import dev.architect.application.ApplicationRuntime;
import dev.architect.application.ModelSessions;
import dev.architect.application.OpenModels;
import dev.architect.commands.generic.*;
import dev.architect.profiles.ProfileEnvironment;
import dev.architect.project.Project;
import dev.architect.storage.SaveResult;
import java.io.IOException;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import javax.swing.SwingUtilities;

/**
 * The open models of a profile window: one standalone model, or any number of models of the
 * window's project (docs/projects.md), each a {@link ModelWorkspace} with its own session, lock and
 * undo history. One of them is <em>active</em> (the model of the selected editor or tree row):
 * {@link #state()}, {@link #execute}, {@link #save()} and the other per-model calls act on it, so
 * window commands keep working on "the" model. Diagram editors bind to their own model.
 *
 * <p>Inside a project the models are opened through {@link OpenModels}: each sees the others as
 * saved, and a save renews the others' view. Call on the event dispatch thread; listeners are
 * notified there.
 *
 * <p>A save is one {@linkplain #batch batch}: the events it causes (its own, each other model's
 * renewed view) reach the listeners as one {@link Listener#workspaceChanged}, so the window
 * refreshes once per save rather than once per open model.
 */
final class ProfileModelWorkspace implements AutoCloseable {
  interface Listener {
    /** A model's state changed (edit, undo, redo, reload or save); any open model. */
    default void modelChanged(Event event) {}

    /**
     * A model was opened or closed, the active model changed, a session status changed, or a
     * model's view of the other models was renewed.
     */
    default void workspaceChanged() {}

    /** The watcher verified that the files of {@code model} changed on disk. */
    default void externalChange(ModelWorkspace model, SortedSet<String> paths) {}
  }

  private final ApplicationRuntime runtime;
  private final long watchSettleMillis;
  private final List<Listener> listeners = new CopyOnWriteArrayList<>();
  private final List<ModelWorkspace> models = new ArrayList<>();

  /** What {@link #active()} returns while no model is open. */
  private final ModelWorkspace idle;

  private ModelWorkspace active;
  private Project project;
  private OpenModels openModels;

  /** How many {@link #batch} calls are running; their events wait until the outermost ends. */
  private int batchDepth;

  /** A {@link Listener#workspaceChanged} waits for the batch to end. */
  private boolean workspacePending;

  /** The last model event held by the batch, or null. */
  private Event modelPending;

  private final OpenModels.Listener refreshes =
      new OpenModels.Listener() {
        public void opened(UUID model, Session session) {}

        public void closed(UUID model) {}

        public void refreshed(UUID model) {
          onEdt(() -> fireWorkspaceChanged());
        }
      };

  ProfileModelWorkspace(ApplicationRuntime runtime) {
    this(runtime, -1);
  }

  /**
   * @param watchSettleMillis quiet period before verifying file events; negative disables the
   *     watchers (saves verify the files regardless)
   */
  ProfileModelWorkspace(ApplicationRuntime runtime, long watchSettleMillis) {
    this.runtime = Objects.requireNonNull(runtime);
    this.watchSettleMillis = watchSettleMillis;
    this.idle = new ModelWorkspace(runtime, watchSettleMillis);
    this.active = idle;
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

  // --- The project ---

  /** The window's project, or null. */
  Project project() {
    return project;
  }

  /** The project's open models, or null outside a project. */
  OpenModels openModels() {
    return openModels;
  }

  /**
   * Sets the window's project; null leaves it. Another project (or none) needs every model closed
   * first; a newer value of the same project keeps the open models and renews their view.
   */
  void setProject(Project next) {
    if (next != null && project != null && next.root().equals(project.root())) {
      project = next;
      try {
        openModels.reloadProject();
      } catch (IOException | RuntimeException e) {
        // The models keep their current view; the next save renews it.
      }
      return;
    }
    if (next == null && project == null) return;
    if (!models.isEmpty())
      throw new IllegalStateException("Close the open models before changing the project");
    if (openModels != null) openModels.removeListener(refreshes);
    project = next;
    openModels = next == null ? null : new OpenModels(next, new ModelSessions(runtime));
    if (openModels != null) openModels.addListener(refreshes);
    fireWorkspaceChanged();
  }

  /** Whether {@code dir} is a listed model folder of the window's project. */
  boolean inProject(Path dir) {
    return project != null && project.modelAt(dir).isPresent();
  }

  // --- The open models ---

  /** True while at least one model is open. */
  boolean isOpen() {
    return !models.isEmpty();
  }

  /** The open models in opening order. */
  List<ModelWorkspace> models() {
    return List.copyOf(models);
  }

  /** The active model; an empty workspace (not open) while none is. */
  ModelWorkspace active() {
    return active;
  }

  Optional<ModelWorkspace> model(UUID modelId) {
    return models.stream().filter(m -> modelId.equals(m.modelId())).findFirst();
  }

  /** The open model whose snapshot holds {@code id} (an item, member or diagram). */
  Optional<ModelWorkspace> owner(UUID id) {
    if (active.isOpen() && active.state().snapshot().contains(id)) return Optional.of(active);
    return models.stream().filter(m -> m.state().snapshot().contains(id)).findFirst();
  }

  /** Makes an open model the active one; false when it is not open. */
  boolean activate(UUID modelId) {
    var target = model(modelId).orElse(null);
    if (target == null) return false;
    if (target != active) {
      active = target;
      fireWorkspaceChanged();
    }
    return true;
  }

  /**
   * Opens a model folder and makes it active. A model of the window's project opens beside the
   * others (or is activated when already open); any other folder needs every model closed first.
   */
  void open(Path directory) throws IOException {
    if (inProject(directory)) {
      var id = project.modelAt(directory).orElseThrow().id();
      if (activate(id)) return;
      long start = System.nanoTime();
      var session = openModels.open(id);
      dev.architect.storage.Trace.log(
          "session open: %.0f ms", dev.architect.storage.Trace.ms(start));
      adopt(session, s -> openModels.close(id));
      return;
    }
    requireNoneOpen();
    var model = new ModelWorkspace(runtime, watchSettleMillis);
    model.open(directory);
    add(model);
  }

  /** Creates a standalone model in an absent or empty directory and opens it. */
  void create(Path directory, String name, ProfileEnvironment environment) throws IOException {
    requireNoneOpen();
    var model = new ModelWorkspace(runtime, watchSettleMillis);
    model.create(directory, name, environment);
    add(model);
  }

  /** Creates a model in the window's project and opens it beside the others. */
  ModelWorkspace createInProject(String name, ProfileEnvironment environment) throws IOException {
    if (openModels == null) throw new IllegalStateException("No project is open");
    var session = openModels.create(name, environment);
    project = openModels.project();
    var id = session.state().snapshot().modelId();
    return adopt(session, s -> openModels.close(id));
  }

  private ModelWorkspace adopt(Session session, ModelWorkspace.Closer closer) {
    var model = new ModelWorkspace(runtime, watchSettleMillis);
    try {
      model.adopt(session, closer);
    } catch (RuntimeException e) {
      try {
        closer.close(session);
      } catch (IOException closeFailure) {
        e.addSuppressed(closeFailure);
      }
      throw e;
    }
    add(model);
    return model;
  }

  private void add(ModelWorkspace model) {
    model.addListener(forwarder(model));
    models.add(model);
    active = model;
    fireWorkspaceChanged();
  }

  /** Closes one model, discarding unsaved changes; the last opened other model becomes active. */
  void close(ModelWorkspace model) throws IOException {
    if (!models.remove(model)) return;
    if (active == model) active = models.isEmpty() ? idle : models.getLast();
    try {
      model.close();
    } finally {
      fireWorkspaceChanged();
    }
  }

  /** Closes every open model, discarding unsaved changes. */
  @Override
  public void close() throws IOException {
    IOException failure = null;
    for (var model : List.copyOf(models)) {
      try {
        close(model);
      } catch (IOException e) {
        if (failure == null) failure = e;
        else failure.addSuppressed(e);
      }
    }
    if (failure != null) throw failure;
  }

  private void requireNoneOpen() {
    if (!models.isEmpty()) throw new IllegalStateException("Close the open model first");
  }

  // --- The active model ---

  Session session() {
    return active.session();
  }

  /** The active model's state, or null when no model is open. */
  State state() {
    return active.state();
  }

  SaveResult saveCopy(Path target) throws IOException {
    return active.saveCopy(target);
  }

  Reload reloadDiscardingChanges() throws IOException {
    return active.reloadDiscardingChanges();
  }

  Reload recover() throws IOException {
    return active.recover();
  }

  CommitResult execute(String label, List<? extends Edit> edits) {
    return active.execute(label, edits);
  }

  CommitResult execute(Edit edit) {
    return active.execute(edit);
  }

  Optional<CommitResult> undo() {
    return active.undo();
  }

  Optional<CommitResult> redo() {
    return active.redo();
  }

  SaveResult save() throws IOException {
    return save(active);
  }

  /** Saves one open model, as one {@linkplain #batch batch}; the active model stays as it is. */
  SaveResult save(ModelWorkspace model) throws IOException {
    return batch(model::save);
  }

  /** Work whose listener events are held back, then sent once when the outermost batch ends. */
  interface Batch<T> {
    T run() throws IOException;
  }

  /**
   * Runs {@code work} holding back listener events, then sends them at once: one {@link
   * Listener#workspaceChanged} when any was due, which listeners answer with a full refresh, so the
   * model events it would repeat are dropped; else the last {@link Listener#modelChanged}. Batches
   * nest; only the outermost sends. Events still reach the listeners when {@code work} fails.
   */
  <T> T batch(Batch<T> work) throws IOException {
    batchDepth++;
    try {
      return work.run();
    } finally {
      if (--batchDepth == 0) flush();
    }
  }

  private void flush() {
    boolean workspace = workspacePending;
    var model = modelPending;
    workspacePending = false;
    modelPending = null;
    if (workspace) fireWorkspaceChanged();
    else if (model != null) fireModelChanged(model);
  }

  Reload reload() throws IOException {
    return active.reload();
  }

  // --- Events ---

  private ModelWorkspace.Listener forwarder(ModelWorkspace model) {
    return new ModelWorkspace.Listener() {
      @Override
      public void modelChanged(Event event) {
        fireModelChanged(event);
      }

      @Override
      public void workspaceChanged() {
        // A model's own open and close are reported by add and close, after the list changed.
        if (models.contains(model) && model.isOpen()) fireWorkspaceChanged();
      }

      @Override
      public void externalChange(SortedSet<String> paths) {
        for (var l : listeners) l.externalChange(model, paths);
      }
    };
  }

  private void fireWorkspaceChanged() {
    if (batchDepth > 0) {
      workspacePending = true;
      return;
    }
    for (var l : listeners) l.workspaceChanged();
  }

  private void fireModelChanged(Event event) {
    if (batchDepth > 0) {
      modelPending = event;
      return;
    }
    for (var l : listeners) l.modelChanged(event);
  }

  private static void onEdt(Runnable action) {
    if (SwingUtilities.isEventDispatchThread()) action.run();
    else SwingUtilities.invokeLater(action);
  }
}
