package dev.architect.desktop;

import dev.architect.git.*;
import dev.architect.profiles.model.Names;
import dev.architect.project.Project;
import dev.architect.project.ProjectException;
import dev.architect.project.ProjectManifest;
import java.io.IOException;
import java.nio.file.Path;
import java.util.*;
import java.util.function.Consumer;

/**
 * The desktop's Git workflows: semantic conflict resolution, staging and commits. Their scope is
 * the window's project when one is open (one repository for all its models, the project file and
 * its profile library), else the open model. History-changing operations (merge, rebase, checkout,
 * push) stay with the user's Git client; the external-change watcher picks up what they change.
 * Call on the event dispatch thread.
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
  dev.architect.application.ApplicationRuntime runtime() {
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

  /** The window's project, or null. */
  Project project() {
    return host.workspace().project();
  }

  /** The folder Git works on: the project's, else the open model's; empty when neither is open. */
  public Optional<Path> scope() {
    var workspace = host.workspace();
    if (workspace.project() != null) return Optional.of(workspace.project().root());
    if (workspace.isOpen()) return Optional.of(workspace.session().root());
    return Optional.empty();
  }

  /**
   * The repository of the project, or of the open model outside a project; empty when neither is
   * open, Git is missing, or the folder is not in a work tree.
   */
  public Optional<Git> repository() {
    var dir = scope();
    if (dir.isEmpty()) return Optional.empty();
    try {
      return Optional.of(repository(dir.get()));
    } catch (GitException e) {
      return Optional.empty();
    }
  }

  /** The repository opened at the active model's folder, for its semantic review. */
  public Optional<Git> modelRepository() {
    var workspace = host.workspace();
    if (!workspace.isOpen()) return Optional.empty();
    try {
      return Optional.of(repository(workspace.session().root()));
    } catch (GitException e) {
      return Optional.empty();
    }
  }

  /** The state of an open model, or empty when it is not open. */
  Optional<dev.architect.commands.generic.State> openState(UUID modelId) {
    return host.workspace()
        .model(modelId)
        .filter(ModelWorkspace::isOpen)
        .map(ModelWorkspace::state);
  }

  /** Opens a model folder of the project beside the others; false when it failed. */
  boolean openModel(Path dir) {
    return host.open(dir);
  }

  /**
   * The project's model folders, named, for {@link Git#projectStatus}: an open model by its
   * session, the others by their {@linkplain Project#name summary}. No model is loaded.
   */
  List<Git.ModelFolder> folders(Project project) {
    var out = new ArrayList<Git.ModelFolder>();
    for (var entry : project.models()) {
      var name =
          openState(entry.id())
              .map(s -> Names.name(s.snapshot(), s.snapshot().modelId()))
              .orElseGet(() -> project.name(entry));
      out.add(new Git.ModelFolder(entry.path(), entry.id(), name));
    }
    return out;
  }

  /** The project's status in {@code git} (opened at the project folder). */
  ProjectStatus projectStatus(Git git, Project project) throws IOException {
    return git.projectStatus(folders(project));
  }

  /**
   * Makes the project folder a repository, unless it is already inside one; a note for the status
   * line, or null when nothing changed.
   */
  public String initializeRepository() {
    var dir = scope();
    if (dir.isEmpty()) {
      dialogs.error("Git", "Open a project or a model first.");
      return null;
    }
    var note = initRepository(dir.get());
    if (note != null)
      status.accept(note.substring(0, 1).toUpperCase(Locale.ROOT) + note.substring(1));
    return note;
  }

  // ---- conflict resolution ----------------------------------------------------------------

  /**
   * Resolves the Git conflicts of the window's scope. In a project the project file is merged by
   * model (models added, moved or removed on either side), other conflicted project files are
   * listed for the user's Git client, and each conflicted model is resolved in the resolver: the
   * only one, or the one chosen. Outside a project this is {@link #resolveOpenModel}.
   *
   * @return true when something was resolved
   */
  public boolean resolveConflicts() {
    var project = project();
    if (project == null) return resolveOpenModel();
    var git = requireRepository();
    if (git == null) return false;
    ProjectStatus current;
    try {
      current = projectStatus(git, project);
    } catch (IOException e) {
      dialogs.error("Resolve Git conflicts", e.getMessage());
      return false;
    }
    if (current.unmerged().isEmpty()) {
      dialogs.error("Resolve Git conflicts", "The project has no conflicts.");
      return false;
    }
    boolean resolved = false;
    var others = new ArrayList<String>();
    for (var f : current.conflictedProjectFiles()) {
      if (ProjectManifest.FILE.equals(current.projectPath(f))) {
        var note = mergeProjectFile(git, f.path());
        if (note == null) return false;
        resolved = true;
      } else {
        others.add(f.path());
      }
    }
    for (var f : current.outsideFiles()) if (f.unmerged()) others.add(f.path());
    if (!others.isEmpty())
      dialogs.error(
          "Resolve Git conflicts",
          "These files are not model files; resolve them with your Git client:\n"
              + String.join("\n", others));
    var models = current.conflictedModels();
    if (models.isEmpty()) {
      if (resolved)
        status.accept(
            "Merged the project file and staged it. " + finishHint(current.state().operation()));
      return resolved;
    }
    var chosen = models.getFirst();
    if (models.size() > 1) {
      var names = new ArrayList<String>();
      for (var m : models) names.add(m.name() + " (" + m.folder() + ")");
      names.add("Cancel");
      int choice =
          dialogs.choose(
              "Resolve Git conflicts",
              models.size() + " models have conflicts. Which one do you want to resolve now?",
              names);
      if (choice < 0 || choice >= models.size()) return resolved;
      chosen = models.get(choice);
    }
    return resolveModel(project.root().resolve(chosen.folder())) || resolved;
  }

  /**
   * Merges the conflicted project file from Git's base, ours and theirs and stages it; a note, or
   * null (after telling the user) when the two sides cannot be merged.
   */
  String mergeProjectFile(Git git, String path) {
    try {
      var merged =
          ProjectManifest.merge(git.indexStage(1, path), stage(git, 2, path), stage(git, 3, path));
      git.writeResolved(path, merged.bytes());
      var workspace = host.workspace();
      if (workspace.project() != null)
        workspace.setProject(Project.open(workspace.project().root()));
      var note = "Merged the project file (" + merged.models().size() + " model(s)) and staged it";
      status.accept(note);
      return note;
    } catch (ProjectException e) {
      dialogs.error(
          "Cannot merge the project file",
          e.getMessage() + "\n\nResolve " + path + " with your Git client.");
      return null;
    } catch (IOException e) {
      dialogs.error("Cannot merge the project file", e.getMessage());
      return null;
    }
  }

  /**
   * Offers to merge a project file that Git left conflicted, so that the project at {@code root}
   * can be opened; true when it was merged. False (saying nothing) when the project file is not
   * conflicted, so the caller reports its own error.
   */
  boolean offerProjectFileMerge(Path root) {
    Git git;
    String path;
    try {
      git = repository(root);
      path = git.repositoryPath(ProjectManifest.FILE);
      if (git.status().unmerged().stream().noneMatch(f -> f.path().equals(path))) return false;
    } catch (IOException e) {
      return false;
    }
    int choice =
        dialogs.choose(
            "Unresolved Git conflicts",
            "The project file has Git conflicts, so the project cannot be opened. Merge it by"
                + " model (models added, moved or removed on either side)?",
            List.of("Merge project file", "Cancel"));
    return choice == 0 && mergeProjectFile(git, path) != null;
  }

  private static byte[] stage(Git git, int stage, String path) throws IOException {
    var bytes = git.indexStage(stage, path);
    if (bytes == null)
      throw new ProjectException(
          "PROJECT_MERGE_CONFLICT", (stage == 2 ? "Ours" : "Theirs") + " deleted the project file");
    return bytes;
  }

  /**
   * Resolves one model folder of the project: an open model is closed first (keeping unsaved edits
   * as a copy if wanted) and opened again after.
   */
  private boolean resolveModel(Path dir) {
    var workspace = host.workspace();
    var open =
        workspace.models().stream()
            .filter(m -> m.session().root().equals(dir.toAbsolutePath().normalize()))
            .findFirst()
            .orElse(null);
    if (open != null) {
      if (open != workspace.active()) workspace.activate(open.modelId());
      return resolveOpenModel();
    }
    var resolved = resolve(dir);
    if (resolved != null) status.accept(resolved);
    return resolved != null;
  }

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
      workspace.close(workspace.active());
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
      session = GenericConflictSession.start(repository(dir), runtime.capabilities());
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

  /**
   * Stages every change of the scope: in a project its models and project files (not files of the
   * repository outside the project, nor models in repositories of their own); else the model's
   * files.
   */
  public boolean stageModelChanges() {
    var git = requireRepository();
    if (git == null) return false;
    try {
      var project = project();
      var paths =
          project != null
              ? projectStatus(git, project).unstagedProjectPaths()
              : git.status().unstagedModelFiles().stream()
                  .filter(f -> !f.unmerged())
                  .map(RepositoryStatus.FileStatus::path)
                  .toList();
      git.stage(paths);
      status.accept(
          paths.isEmpty()
              ? "No changes to stage"
              : "Staged " + paths.size() + (project != null ? " project" : " model") + " file(s)");
      return true;
    } catch (IOException e) {
      dialogs.error("Cannot stage", e.getMessage());
      return false;
    }
  }

  /** Stages the given repository paths (conflicted ones excluded by the caller). */
  public boolean stage(Collection<String> paths) {
    var git = requireRepository();
    if (git == null) return false;
    try {
      git.stage(paths);
      status.accept("Staged " + paths.size() + " file(s)");
      return true;
    } catch (IOException e) {
      dialogs.error("Cannot stage", e.getMessage());
      return false;
    }
  }

  /** Unstages the given repository paths. */
  public boolean unstage(Collection<String> paths) {
    var git = requireRepository();
    if (git == null) return false;
    try {
      git.unstage(paths);
      status.accept("Unstaged " + paths.size() + " file(s)");
      return true;
    } catch (IOException e) {
      dialogs.error("Cannot unstage", e.getMessage());
      return false;
    }
  }

  /** Unstages every staged file of the scope (the project's, or the model's). */
  public boolean unstageModelChanges() {
    var git = requireRepository();
    if (git == null) return false;
    try {
      var project = project();
      var files =
          project != null
              ? projectStatus(git, project).projectChanges()
              : git.status().modelFiles();
      var paths =
          files.stream()
              .filter(RepositoryStatus.FileStatus::staged)
              .map(RepositoryStatus.FileStatus::path)
              .toList();
      git.unstage(paths);
      status.accept("Unstaged " + paths.size() + " file(s)");
      return true;
    } catch (IOException e) {
      dialogs.error("Cannot unstage", e.getMessage());
      return false;
    }
  }

  /**
   * Commits the staged files after showing exactly which they are, grouped by model; unsaved edits
   * of any open model are not on disk, so the user saves first or commits without them.
   */
  public boolean commit() {
    var git = requireRepository();
    if (git == null) return false;
    var workspace = host.workspace();
    var dirty = workspace.models().stream().filter(m -> m.session().isDirty()).count();
    if (dirty > 0) {
      int choice =
          dialogs.choose(
              "Unsaved edits",
              (dirty == 1 && workspace.models().size() == 1
                      ? "The model has unsaved edits"
                      : dirty + " open model(s) have unsaved edits")
                  + ", which a commit cannot include.",
              List.of("Save, then review the commit", "Commit without them", "Cancel"));
      if (choice == 0 && !host.saveAll()) return false;
      if (choice != 0 && choice != 1) return false;
    }
    try {
      var project = project();
      List<String> staged;
      boolean merge;
      int outside = 0;
      java.util.function.Function<String, String> group;
      if (project != null) {
        var current = projectStatus(git, project);
        staged = current.stagedPaths();
        merge = current.state().operation() == RepositoryState.Operation.MERGE;
        for (var f : current.outsideFiles()) if (f.staged()) outside++;
        group = groups(current);
      } else {
        var current = git.status();
        staged = current.stagedPaths();
        merge = current.state().operation() == RepositoryState.Operation.MERGE;
        for (var f : current.otherFiles()) if (f.staged()) outside++;
        var prefix = git.modelPrefix();
        group = p -> p.startsWith(prefix) ? "Model" : "Outside the model";
      }
      if (staged.isEmpty() && !merge) {
        dialogs.error("Nothing to commit", "Stage changes first (Git view, Stage).");
        return false;
      }
      var panel = new CommitPanel(staged, outside, merge ? "Merge" : "", group, project != null);
      if (dialogs.showPanel(merge ? "Commit merge" : "Commit", panel, List.of("Commit", "Cancel"))
          != 0) return false;
      var message = panel.message();
      var commit = git.commit(message, staged);
      status.accept("Committed " + staged.size() + " file(s) as " + commit.substring(0, 7));
      return true;
    } catch (IOException e) {
      dialogs.error("Commit failed", e.getMessage());
      return false;
    }
  }

  /** The group a repository path of a project status belongs to, for people. */
  static java.util.function.Function<String, String> groups(ProjectStatus status) {
    var byPath = new HashMap<String, String>();
    for (var m : status.models())
      if (!m.separate()) for (var f : m.files()) byPath.put(f.path(), "Model " + m.name());
    for (var f : status.projectFiles()) byPath.put(f.path(), "Project");
    return p -> byPath.getOrDefault(p, "Outside the project");
  }

  private Git requireRepository() {
    var dir = scope();
    if (dir.isEmpty()) {
      dialogs.error("Git", "Open a project or a model first.");
      return null;
    }
    try {
      return repository(dir.get());
    } catch (GitException e) {
      dialogs.error("Git", e.getMessage());
      return null;
    }
  }
}
