package dev.architect.application;

import dev.architect.commands.generic.Editor;
import dev.architect.commands.generic.Session;
import dev.architect.profiles.ProfileEnvironment;
import dev.architect.project.ProjectModels;
import dev.architect.storage.GenericLoad;
import dev.architect.storage.GenericReader;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * The one way to open a model for editing (FIX_ARCH.md C1, P2): with the runtime's capabilities,
 * and with the model's project, when it is in one, resolving its references to the project's other
 * models before anyone sees the session. Every front end opens models here, so a model is validated
 * with the same inputs whether the desktop, the CLI or MCP opened it.
 */
public final class ModelSessions {
  /** How a session is opened: the ID supplier for new records and the undo history limit. */
  public record OpenOptions(Supplier<UUID> ids, int historyLimit) {
    public static final OpenOptions DEFAULT =
        new OpenOptions(UUID::randomUUID, Editor.DEFAULT_HISTORY_LIMIT);

    public OpenOptions {
      Objects.requireNonNull(ids);
      if (historyLimit < 1) throw new IllegalArgumentException("History limit must be positive");
    }
  }

  private final ApplicationRuntime runtime;

  public ModelSessions(ApplicationRuntime runtime) {
    this.runtime = Objects.requireNonNull(runtime);
  }

  public ApplicationRuntime runtime() {
    return runtime;
  }

  /** {@link #open(Path, OpenOptions)} with the default options. */
  public Session open(Path model) throws IOException {
    return open(model, OpenOptions.DEFAULT);
  }

  /**
   * Opens {@code model} for editing and attaches the other models of its project. A failure after
   * the lock was taken releases it.
   *
   * @throws dev.architect.storage.ModelLockedException if another session holds the lock
   * @throws dev.architect.storage.ModelNotWritableException if the model cannot be edited
   */
  public Session open(Path model, OpenOptions options) throws IOException {
    var session =
        Session.open(model, runtime.capabilities(), options.ids(), options.historyLimit());
    return attached(session, model);
  }

  /**
   * Opens {@code model} for editing, seeing the other models of its project through {@code foreign}
   * (the project's shared saved models, {@link OpenModels}).
   */
  public Session open(
      Path model, OpenOptions options, dev.architect.profiles.model.ForeignModels foreign)
      throws IOException {
    var session =
        Session.open(model, runtime.capabilities(), options.ids(), options.historyLimit());
    return attached(session, () -> foreign);
  }

  /**
   * Creates a model selecting {@code environment}'s root profile in an absent or empty directory,
   * and opens it as {@link #open} does.
   */
  public Session create(Path dir, String name, ProfileEnvironment environment, OpenOptions options)
      throws IOException {
    var session = Session.create(dir, UUID.randomUUID(), name, environment, options.ids());
    return attached(session, dir);
  }

  /** {@link #create(Path, String, ProfileEnvironment, OpenOptions)} with the default options. */
  public Session create(Path dir, String name, ProfileEnvironment environment) throws IOException {
    return create(dir, name, environment, OpenOptions.DEFAULT);
  }

  /**
   * Reads {@code model} without opening it for editing: no lock, no journal recovery, nothing
   * written.
   */
  public GenericLoad inspect(Path model) {
    return GenericReader.load(model, runtime.capabilities());
  }

  private Session attached(Session session, Path folder) throws IOException {
    return attached(
        session,
        () ->
            ProjectModels.forModel(
                folder, session.state().snapshot().modelId(), runtime.capabilities()));
  }

  private Session attached(
      Session session, Supplier<dev.architect.profiles.model.ForeignModels> foreign)
      throws IOException {
    try {
      session.setForeignModels(foreign.get());
      return session;
    } catch (RuntimeException | Error e) {
      try {
        session.close();
      } catch (IOException closeFailure) {
        e.addSuppressed(closeFailure);
      }
      throw e;
    }
  }
}
