package dev.architect.mcp;

import dev.architect.commands.*;
import dev.architect.model.Diagnostic;
import dev.architect.storage.*;
import java.nio.file.Path;
import java.util.*;

/**
 * Where an MCP server reads the model from. Every tool call takes one {@link #state()}, an
 * immutable value, so multi-step analysis in one call never sees mixed revisions.
 */
public sealed interface ModelSource permits ModelSource.Live, ModelSource.DiskSnapshot {
  /** The current consistent state. */
  ModelState state();

  /** The editing session that changes go through; empty for a read-only disk snapshot. */
  Optional<ModelSession> session();

  /** {@code desktop-session}, {@code standalone-session} or {@code disk-snapshot}. */
  String kind();

  /** False for a disk snapshot, which cannot see a desktop's unsaved edits. */
  boolean includesUnsavedEdits();

  /** Storage findings of the files (for example non-canonical records). */
  List<Diagnostic> storageDiagnostics();

  /** Computes a change set's result in isolation; see {@link ModelEditor#preview}. */
  Preview preview(List<? extends Command> commands);

  /** A live editing session: the desktop's, or one a standalone writable server opened. */
  static ModelSource live(ModelSession session, String kind) {
    return new Live(session, kind);
  }

  /** A verified, read-only snapshot of the files, without taking the model lock. */
  static ModelSource diskSnapshot(Path root) {
    return new DiskSnapshot(root);
  }

  final class Live implements ModelSource {
    private final ModelSession session;
    private final String kind;

    private Live(ModelSession session, String kind) {
      this.session = Objects.requireNonNull(session);
      this.kind = Objects.requireNonNull(kind);
    }

    @Override
    public ModelState state() {
      requireOpen();
      return session.state();
    }

    @Override
    public Optional<ModelSession> session() {
      requireOpen();
      return Optional.of(session);
    }

    private void requireOpen() {
      if (session.status() == ModelSession.Status.CLOSED)
        throw new ToolError("SESSION_CLOSED", "The model was closed; reconnect to the open model");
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

    @Override
    public Preview preview(List<? extends Command> commands) {
      requireOpen();
      return session.preview(commands);
    }
  }

  /**
   * Reads the files without locking them. A state is adopted only when two consecutive reads see
   * identical record hashes and no save is in progress, so results never mix records from before
   * and after a concurrent save. Unchanged files cost one read per call; revisions increase when
   * the files change.
   */
  final class DiskSnapshot implements ModelSource {
    private static final int ATTEMPTS = 4;
    private final Path root;
    private ModelEditor editor;
    private Map<String, String> baseline;
    private List<Diagnostic> diagnostics = List.of();

    private DiskSnapshot(Path root) {
      this.root = Objects.requireNonNull(root);
    }

    @Override
    public synchronized ModelState state() {
      for (int attempt = 0; attempt < ATTEMPTS; attempt++) {
        var first = ModelReader.load(root);
        if (first.snapshot() == null)
          throw new ToolError(
              "MODEL_UNREADABLE",
              first.diagnostics().stream()
                  .filter(Diagnostic::isError)
                  .map(Diagnostic::message)
                  .findFirst()
                  .orElse("The model cannot be read"));
        if (savePending(first)) {
          pause(attempt);
          continue;
        }
        if (editor != null && first.baseline().equals(baseline)) return editor.state();
        var second = ModelReader.load(root);
        if (second.snapshot() == null
            || savePending(second)
            || !second.baseline().equals(first.baseline())) {
          pause(attempt);
          continue;
        }
        if (editor == null) editor = new ModelEditor(second.snapshot());
        else editor.reload(second.snapshot(), second.snapshot(), "Files changed on disk");
        baseline = second.baseline();
        diagnostics = second.diagnostics();
        return editor.state();
      }
      throw new ToolError(
          "SNAPSHOT_UNAVAILABLE",
          "The model files changed while being read, or a save is in progress or was interrupted;"
              + " retry later (run 'architect recover' if a save was interrupted)");
    }

    private static boolean savePending(LoadResult load) {
      return load.diagnostics().stream().anyMatch(d -> d.code().equals("RECOVERY_PENDING"));
    }

    private static void pause(int attempt) {
      try {
        Thread.sleep(25L << attempt);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        throw new ToolError("SNAPSHOT_UNAVAILABLE", "Interrupted while reading the model");
      }
    }

    @Override
    public Optional<ModelSession> session() {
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

    @Override
    public synchronized Preview preview(List<? extends Command> commands) {
      state();
      return editor.preview(commands);
    }
  }
}
