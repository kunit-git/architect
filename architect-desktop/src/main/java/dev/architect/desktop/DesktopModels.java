package dev.architect.desktop;

import dev.architect.commands.generic.Session;
import dev.architect.mcp.ProfileSource;
import dev.architect.mcp.ProjectTools;
import dev.architect.profiles.ProfileEnvironment;
import dev.architect.project.Project;
import dev.architect.project.ProjectException;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.util.*;
import java.util.concurrent.Callable;
import javax.swing.SwingUtilities;

/**
 * The window's project models as agents see them (docs/mcp.md): the models open in the window, with
 * their shared sessions, so agents see unsaved edits and share undo. A model an agent opens or
 * creates appears in the window's tree; the user's active model stays active. Server threads hop to
 * the event dispatch thread.
 */
final class DesktopModels implements ProjectTools.Host {
  private final ProfileModelWorkspace workspace;
  private final Map<Session, ProfileSource> sources = new IdentityHashMap<>();

  DesktopModels(ProfileModelWorkspace workspace) {
    this.workspace = Objects.requireNonNull(workspace);
  }

  @Override
  public Project project() {
    return edt(
        () -> {
          var project = workspace.project();
          if (project == null) throw new ProjectException("NOT_IN_PROJECT", "No project is open");
          return project;
        });
  }

  @Override
  public SequencedMap<UUID, ProfileSource> open() {
    return edt(this::openNow);
  }

  private SequencedMap<UUID, ProfileSource> openNow() {
    var out = new LinkedHashMap<UUID, ProfileSource>();
    var sessions = new ArrayList<Session>();
    for (var m : workspace.models()) {
      var session = m.session();
      sessions.add(session);
      out.put(
          m.modelId(),
          sources.computeIfAbsent(session, s -> ProfileSource.live(s, "desktop-session")));
    }
    sources.keySet().retainAll(sessions);
    return out;
  }

  @Override
  public ProfileSource open(UUID model) throws IOException {
    return edtIo(
        () -> {
          if (workspace.model(model).isEmpty()) {
            var project = workspace.project();
            var entry =
                project
                    .model(model)
                    .orElseThrow(
                        () ->
                            new ProjectException("NOT_FOUND", "The project has no model " + model));
            keepingActive(() -> workspace.open(project.folder(entry)));
          }
          return openNow().get(model);
        });
  }

  @Override
  public ProfileSource create(String name, ProfileEnvironment environment) throws IOException {
    return edtIo(
        () -> {
          var created = new ModelWorkspace[1];
          keepingActive(() -> created[0] = workspace.createInProject(name, environment));
          return openNow().get(created[0].modelId());
        });
  }

  @Override
  public void close(UUID model) throws IOException {
    edtIo(
        () -> {
          var open = workspace.model(model).orElse(null);
          if (open != null) workspace.close(open);
          return null;
        });
  }

  private interface IoAction {
    void run() throws IOException;
  }

  /** Runs {@code action}, then makes the model that was active before active again. */
  private void keepingActive(IoAction action) throws IOException {
    var active = workspace.isOpen() ? workspace.active().modelId() : null;
    try {
      action.run();
    } finally {
      if (active != null) workspace.activate(active);
    }
  }

  private static <T> T edt(Callable<T> call) {
    try {
      return edtIo(call);
    } catch (IOException e) {
      throw new java.io.UncheckedIOException(e);
    }
  }

  private static <T> T edtIo(Callable<T> call) throws IOException {
    if (SwingUtilities.isEventDispatchThread()) return run(call);
    var result = new ArrayList<T>(1);
    try {
      SwingUtilities.invokeAndWait(
          () -> {
            try {
              result.add(run(call));
            } catch (IOException e) {
              throw new java.io.UncheckedIOException(e);
            }
          });
    } catch (InvocationTargetException e) {
      var cause = e.getCause();
      if (cause instanceof java.io.UncheckedIOException u) throw u.getCause();
      if (cause instanceof RuntimeException r) throw r;
      if (cause instanceof Error err) throw err;
      throw new IOException(cause);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IOException("Interrupted while waiting for the window", e);
    }
    return result.getFirst();
  }

  private static <T> T run(Callable<T> call) throws IOException {
    try {
      return call.call();
    } catch (IOException | RuntimeException e) {
      throw e;
    } catch (Exception e) {
      throw new IOException(e);
    }
  }
}
