package dev.architect.mcp;

import dev.architect.application.ApplicationRuntime;
import dev.architect.application.OpenModels;
import dev.architect.commands.generic.Session;
import dev.architect.profiles.ProfileEnvironment;
import dev.architect.project.Project;
import dev.architect.project.ProjectException;
import java.io.IOException;
import java.util.*;

/** The {@link ProjectTools.Host}s of a server that holds its own models (stdio). */
final class ProjectHosts {
  private ProjectHosts() {}

  /** Editing sessions, opened with the models' writer locks through {@link OpenModels}. */
  static final class Live implements ProjectTools.Host, AutoCloseable {
    private final OpenModels models;
    private final Map<Session, ProfileSource> sources = new IdentityHashMap<>();

    Live(OpenModels models) {
      this.models = Objects.requireNonNull(models);
    }

    OpenModels models() {
      return models;
    }

    @Override
    public Project project() {
      return models.project();
    }

    @Override
    public synchronized SequencedMap<UUID, ProfileSource> open() {
      var out = new LinkedHashMap<UUID, ProfileSource>();
      var all = models.all();
      sources.keySet().retainAll(all.values());
      for (var e : all.entrySet())
        out.put(
            e.getKey(),
            sources.computeIfAbsent(
                e.getValue(), s -> ProfileSource.live(s, "standalone-session")));
      return out;
    }

    @Override
    public ProfileSource open(UUID model) throws IOException {
      models.open(model);
      return open().get(model);
    }

    @Override
    public ProfileSource create(String name, ProfileEnvironment environment) throws IOException {
      var session = models.create(name, environment);
      return open().get(session.state().snapshot().modelId());
    }

    @Override
    public void close(UUID model) throws IOException {
      models.close(model);
    }

    /** True while any open model has unsaved changes. */
    boolean dirty() {
      return models.all().values().stream().anyMatch(Session::isDirty);
    }

    @Override
    public void close() throws IOException {
      models.close();
    }
  }

  /** Verified disk snapshots of the models, without their locks (read-only). */
  static final class Disk implements ProjectTools.Host {
    private final Project project;
    private final ApplicationRuntime runtime;
    private final SequencedMap<UUID, ProfileSource> open = new LinkedHashMap<>();

    Disk(Project project, ApplicationRuntime runtime) {
      this.project = Objects.requireNonNull(project);
      this.runtime = Objects.requireNonNull(runtime);
    }

    @Override
    public Project project() {
      return project;
    }

    @Override
    public synchronized SequencedMap<UUID, ProfileSource> open() {
      return new LinkedHashMap<>(open);
    }

    @Override
    public synchronized ProfileSource open(UUID model) throws IOException {
      var existing = open.get(model);
      if (existing != null) return existing;
      var entry =
          project
              .model(model)
              .orElseThrow(
                  () -> new ProjectException("NOT_FOUND", "The project has no model " + model));
      var source = ProfileSource.disk(project.folder(entry), runtime);
      try {
        source.view();
      } catch (ToolError e) {
        throw new IOException(e.getMessage(), e);
      }
      open.put(model, source);
      return source;
    }

    @Override
    public ProfileSource create(String name, ProfileEnvironment environment) {
      throw new ToolError("ACCESS_DENIED", "This server is read-only; models cannot be created");
    }

    @Override
    public synchronized void close(UUID model) {
      open.remove(model);
    }
  }
}
