package dev.architect.desktop;

import dev.architect.git.*;
import java.io.IOException;
import java.nio.file.Path;
import java.util.*;
import java.util.function.Consumer;

/**
 * The desktop's Git workflows for the open model's repository: semantic conflict resolution,
 * staging and commits. History-changing operations (merge, rebase, checkout, push) stay with the
 * user's Git client; the external-change watcher picks up what they change. Call on the event
 * dispatch thread.
 */
public final class GitActions {
  static final List<String> RESOLVER_BUTTONS = List.of("Apply and stage", "Save draft", "Cancel");

  private final ModelHost host;
  private final Dialogs dialogs;
  private final Consumer<String> status;
  private Map<String, String> environment = Map.of();

  public GitActions(ModelHost host, Consumer<String> status) {
    this.host = host;
    this.dialogs = host.dialogs();
    this.status = status;
  }

  /** What the window installs, for reading revisions under their pinned profiles. */
  dev.architect.commands.generic.ProfileRuntime runtime() {
    return host.workspace().runtime();
  }

  /** Variables added to Git's environment (tests isolate the user's configuration). */
  public void setEnvironment(Map<String, String> environment) {
    this.environment = Map.copyOf(environment);
  }

  /** The repository of a model directory; throws if Git is unavailable or it is not in one. */
  public Git repository(Path modelDir) throws GitException {
    return Git.open(modelDir, environment);
  }

  /**
   * Makes a new model directory a repository unless it is already in one; a note for the status
   * line, or null when nothing changed. Missing Git is reported, not thrown: the model is usable.
   */
  String initRepository(Path modelDir) {
    try {
      return Git.init(modelDir, environment) ? "initialized a Git repository" : null;
    } catch (GitException e) {
      return "no Git repository (" + e.getMessage() + ")";
    }
  }

  /** The repository of the open model, or empty (no model, no Git, not in a work tree). */
  public Optional<Git> repository() {
    var workspace = host.workspace();
    if (!workspace.isOpen()) return Optional.empty();
    try {
      return Optional.of(repository(workspace.session().root()));
    } catch (GitException e) {
      return Optional.empty();
    }
  }

  // ---- conflict resolution ----------------------------------------------------------------

  /**
   * Resolves the Git conflicts of the open model's repository. The model is closed first (its files
   * on disk are being replaced); unsaved edits can be kept as a copy. After applying, the resolved
   * model is opened again.
   */
  public boolean resolveOpenModel() {
    var workspace = host.workspace();
    if (!workspace.isOpen()) {
      dialogs.error("Resolve Git conflicts", "Open the model whose repository has conflicts.");
      return false;
    }
    var dir = workspace.session().root();
    if (workspace.session().isDirty()) {
      int choice =
          dialogs.choose(
              "Unsaved edits",
              "Resolving replaces the model files on disk, so the model is closed first. Your"
                  + " unsaved edits are not part of the merge.",
              List.of("Save a copy, then resolve", "Discard unsaved edits and resolve", "Cancel"));
      if (choice == 0 && !host.saveCopy()) return false;
      if (choice != 0 && choice != 1) return false;
    }
    try {
      workspace.close();
    } catch (IOException e) {
      dialogs.error("Close failed", e.getMessage());
      return false;
    }
    var resolved = resolve(dir);
    if (!host.open(dir)) return false;
    if (resolved != null) status.accept(resolved);
    return resolved != null;
  }

  /**
   * Shows the conflict resolver for a model directory that is not open. Cancelling or failing
   * leaves every file and Git's state unchanged; a draft keeps the decisions for later.
   *
   * @return what was done, for the status bar, when the resolved model was written and staged; null
   *     otherwise
   */
  public String resolve(Path dir) {
    GenericConflictSession session;
    var runtime = host.workspace().runtime();
    try {
      session =
          GenericConflictSession.start(repository(dir), runtime.capabilities(), runtime.checks());
    } catch (IOException | IllegalArgumentException e) {
      dialogs.error("Cannot resolve conflicts", e.getMessage());
      return null;
    }
    if (session.result().profileConflict()) {
      var c = session.result().conflicts().getFirst();
      int side =
          dialogs.choose(
              "Profile versions differ",
              c.message()
                  + ". The records are merged under the profile version you choose; the other"
                  + " side's records are read under it too.",
              List.of("Use ours", "Use theirs", "Cancel"));
      if (side != 0 && side != 1) {
        status.accept("Conflict resolution cancelled; nothing was changed");
        return null;
      }
      session = session.withProfile(side == 0 ? Resolution.Side.OURS : Resolution.Side.THEIRS);
    }
    var panel = new ConflictPanel(session, session.loadDraft(), dialogs);
    while (true) {
      int button = dialogs.showPanel("Resolve Git conflicts", panel, RESOLVER_BUTTONS);
      if (button == 1) {
        try {
          session.saveDraft(panel.decisions());
          status.accept(
              "Saved " + panel.decisions().size() + " decision(s); nothing else was changed");
        } catch (IOException e) {
          dialogs.error("Cannot save the draft", e.getMessage());
        }
        return null;
      }
      if (button != 0) {
        status.accept("Conflict resolution cancelled; nothing was changed");
        return null;
      }
      if (panel.undecided() > 0) {
        dialogs.error(
            "Resolve Git conflicts", panel.undecided() + " conflict(s) still need a decision.");
        continue;
      }
      var preview = panel.preview();
      if (preview.isEmpty()) {
        dialogs.error("Resolve Git conflicts", panel.problem());
        continue;
      }
      boolean allowInvalid = false;
      if (!preview.get().valid()) {
        var errors =
            preview.get().findings().stream()
                .filter(f -> f.blocking())
                .limit(10)
                .map(f -> f.diagnostic().toString())
                .toList();
        if (!dialogs.confirm(
            "Merged model has errors",
            "The resolved model has validation errors:\n"
                + String.join("\n", errors)
                + "\n\nApply anyway and repair them by editing afterwards?")) continue;
        allowInvalid = true;
      }
      try {
        var applied = session.apply(panel.decisions(), allowInvalid);
        var message =
            "Resolved: "
                + applied.written().size()
                + " file(s) written, "
                + applied.deleted().size()
                + " deleted, "
                + applied.staged().size()
                + " staged. "
                + finishHint(session.inputs().operation());
        status.accept(message);
        return message;
      } catch (GenericMerge.ResolutionException | GenericConflictSession.InvalidResultException e) {
        dialogs.error("Resolve Git conflicts", e.getMessage());
      } catch (IOException e) {
        dialogs.error("Cannot write the resolved model", e.getMessage());
        return null;
      }
    }
  }

  static String finishHint(RepositoryState.Operation operation) {
    return switch (operation) {
      case MERGE -> "Commit to finish the merge.";
      case REBASE -> "Continue the rebase in Git (git rebase --continue).";
      case CHERRY_PICK -> "Continue the cherry-pick in Git (git cherry-pick --continue).";
      case REVERT -> "Continue the revert in Git (git revert --continue).";
      case NONE -> "";
    };
  }

  // ---- staging and commits ----------------------------------------------------------------

  /** Stages every changed model file (other files of the repository are left alone). */
  public boolean stageModelChanges() {
    var git = requireRepository();
    if (git == null) return false;
    try {
      var paths =
          git.status().unstagedModelFiles().stream()
              .filter(f -> !f.unmerged())
              .map(RepositoryStatus.FileStatus::path)
              .toList();
      git.stage(paths);
      status.accept(
          paths.isEmpty()
              ? "No model changes to stage"
              : "Staged " + paths.size() + " model file(s)");
      return true;
    } catch (IOException e) {
      dialogs.error("Cannot stage", e.getMessage());
      return false;
    }
  }

  /** Unstages every staged model file. */
  public boolean unstageModelChanges() {
    var git = requireRepository();
    if (git == null) return false;
    try {
      var paths =
          git.status().modelFiles().stream()
              .filter(RepositoryStatus.FileStatus::staged)
              .map(RepositoryStatus.FileStatus::path)
              .toList();
      git.unstage(paths);
      status.accept("Unstaged " + paths.size() + " model file(s)");
      return true;
    } catch (IOException e) {
      dialogs.error("Cannot unstage", e.getMessage());
      return false;
    }
  }

  /**
   * Commits the staged files after showing exactly which they are; unsaved edits are not on disk,
   * so the user saves first or commits without them.
   */
  public boolean commit() {
    var git = requireRepository();
    if (git == null) return false;
    var workspace = host.workspace();
    if (workspace.session().isDirty()) {
      int choice =
          dialogs.choose(
              "Unsaved edits",
              "The model has unsaved edits, which a commit cannot include.",
              List.of("Save, then review the commit", "Commit without them", "Cancel"));
      if (choice == 0 && !host.save()) return false;
      if (choice != 0 && choice != 1) return false;
    }
    try {
      var current = git.status();
      var staged = current.stagedPaths();
      var merge = current.state().operation() == RepositoryState.Operation.MERGE;
      if (staged.isEmpty() && !merge) {
        dialogs.error(
            "Nothing to commit", "Stage model changes first (Git view, Stage model changes).");
        return false;
      }
      var other = new TreeSet<String>();
      for (var f : current.otherFiles()) if (f.staged()) other.add(f.path());
      var message =
          dialogs.askText(
              merge ? "Commit merge" : "Commit",
              "This commit will contain exactly these "
                  + staged.size()
                  + " file(s):\n"
                  + String.join("\n", staged)
                  + (other.isEmpty()
                      ? ""
                      : "\n\n"
                          + other.size()
                          + " of them are outside the model (staged elsewhere).")
                  + "\nUnstaged changes stay in the work tree.\n\nCommit message:",
              merge ? "Merge" : "");
      if (message == null) return false;
      var commit = git.commit(message, staged);
      status.accept("Committed " + staged.size() + " file(s) as " + commit.substring(0, 7));
      return true;
    } catch (IOException e) {
      dialogs.error("Commit failed", e.getMessage());
      return false;
    }
  }

  private Git requireRepository() {
    var workspace = host.workspace();
    if (!workspace.isOpen()) {
      dialogs.error("Git", "Open a model first.");
      return null;
    }
    try {
      return repository(workspace.session().root());
    } catch (GitException e) {
      dialogs.error("Git", e.getMessage());
      return null;
    }
  }
}
