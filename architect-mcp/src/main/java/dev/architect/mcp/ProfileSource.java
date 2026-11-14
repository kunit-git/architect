package dev.architect.mcp;

import dev.architect.commands.generic.ProfileRuntime;
import dev.architect.commands.generic.Session;
import dev.architect.model.Diagnostic;
import dev.architect.profiles.Finding;
import dev.architect.profiles.model.Index;
import dev.architect.profiles.model.Snapshot;
import dev.architect.storage.GenericReader;
import dev.architect.validation.SnapshotValidator;
import java.nio.file.Path;
import java.util.*;

/**
 * Where profile tools read a format-2 model from: a live editing {@link Session} (the desktop's, or
 * one a standalone read-write server opened) or verified disk snapshots read without the lock.
 * Every call takes one immutable {@link View}.
 */
public sealed interface ProfileSource permits ProfileSource.Live, ProfileSource.Disk {
  /** The model folder this source reads. */
  Path root();

  /**
   * One consistent state: its session and revision (revisions increase with every change), the
   * snapshot with its index, every finding, semantic ones included, and the snapshot as its
   * diagrams show it (with the other models' items they show, docs/projects.md).
   */
  record View(
      UUID sessionId,
      long revision,
      Snapshot snapshot,
      Index index,
      List<Finding> findings,
      Snapshot shown) {
    public String environment() {
      return snapshot.binding().digest();
    }
  }

  View view();

  Optional<Session> session();

  String kind();

  boolean includesUnsavedEdits();

  List<Diagnostic> storageDiagnostics();

  static ProfileSource live(Session session, String kind) {
    return new Live(session, kind);
  }

  static ProfileSource disk(Path root, ProfileRuntime runtime) {
    return new Disk(root, runtime);
  }

  final class Live implements ProfileSource {
    private final Session session;
    private final String kind;

    private Live(Session session, String kind) {
      this.session = Objects.requireNonNull(session);
      this.kind = Objects.requireNonNull(kind);
    }

    @Override
    public Path root() {
      return session.root();
    }

    @Override
    public View view() {
      if (session.status() == Session.Status.CLOSED)
        throw new ToolError("SESSION_CLOSED", "The model was closed; reconnect to the open model");
      var s = session.state();
      return new View(
          s.sessionId(), s.revision(), s.snapshot(), s.index(), s.findings(), s.shown());
    }

    @Override
    public Optional<Session> session() {
      return Optional.of(session);
    }

    @Override
    public String kind() {
      return kind;
    }

    @Override
    public boolean includesUnsavedEdits() {
      return true;
    }

    @Override
    public List<Diagnostic> storageDiagnostics() {
      try {
        return session.storageDiagnostics();
      } catch (IllegalStateException e) {
        return List.of();
      }
    }
  }

  /**
   * Reads the files without locking them; a state is adopted only when two consecutive reads see
   * the same file hashes, so a result never mixes files from before and after a concurrent save.
   */
  final class Disk implements ProfileSource {
    private static final int ATTEMPTS = 4;
    private final Path root;
    private final ProfileRuntime runtime;
    private final UUID sessionId = UUID.randomUUID();
    private Map<String, String> baseline;
    private View current;
    private List<Diagnostic> diagnostics = List.of();

    private Disk(Path root, ProfileRuntime runtime) {
      this.root = Objects.requireNonNull(root);
      this.runtime = Objects.requireNonNull(runtime);
    }

    @Override
    public Path root() {
      return root;
    }

    @Override
    public synchronized View view() {
      for (int attempt = 0; attempt < ATTEMPTS; attempt++) {
        var first = GenericReader.load(root, runtime.capabilities());
        if (first.snapshot() == null)
          throw new ToolError(
              "MODEL_UNREADABLE",
              first.diagnostics().stream()
                  .filter(Diagnostic::isError)
                  .map(Diagnostic::toString)
                  .reduce((a, b) -> a + "; " + b)
                  .orElse("The model cannot be read"));
        if (first.baseline().equals(baseline) && current != null) return current;
        var second = GenericReader.load(root, runtime.capabilities());
        if (!first.baseline().equals(second.baseline()) || second.snapshot() == null) continue;
        var snapshot = second.snapshot();
        long revision = current == null ? 0 : current.revision() + 1;
        var foreign =
            dev.architect.project.ProjectModels.forModel(
                root, snapshot.modelId(), runtime.capabilities());
        current =
            new View(
                sessionId,
                revision,
                snapshot,
                Index.of(snapshot),
                new SnapshotValidator(runtime.checks(), foreign).all(snapshot),
                dev.architect.profiles.model.ModelContext.shown(snapshot, foreign));
        baseline = second.baseline();
        diagnostics = second.diagnostics();
        return current;
      }
      throw new ToolError(
          "SNAPSHOT_UNAVAILABLE", "The model files keep changing; retry when the save completes");
    }

    @Override
    public Optional<Session> session() {
      return Optional.empty();
    }

    @Override
    public String kind() {
      return "disk-snapshot";
    }

    @Override
    public boolean includesUnsavedEdits() {
      return false;
    }

    @Override
    public synchronized List<Diagnostic> storageDiagnostics() {
      return diagnostics;
    }
  }
}
