package dev.architect.git;

import dev.architect.git.RepositoryStatus.FileStatus;
import java.nio.file.Path;
import java.util.*;

/**
 * Changed files of the work tree holding a project, grouped as the project sees them: each model
 * folder with changes, the project's own files (the project file, its profile library and anything
 * else under the project folder) and files of the repository outside the project.
 *
 * @param prefix the project folder relative to the work tree, with a trailing {@code /}, or ""
 * @param models the model folders with changes, by folder
 */
public record ProjectStatus(
    RepositoryState state,
    String prefix,
    List<ModelChanges> models,
    List<FileStatus> projectFiles,
    List<FileStatus> outsideFiles) {
  /**
   * The changes of one model folder.
   *
   * @param folder the folder relative to the project, for example {@code models/orders}
   * @param ownRepository the work tree of the model folder's own Git repository, or null when it is
   *     part of the project's: its files cannot be staged or committed from the project, and their
   *     paths are relative to that repository
   * @param files changed files with the model path and record each one stores
   */
  public record ModelChanges(
      String folder, UUID modelId, String name, Path ownRepository, List<FileStatus> files) {
    public ModelChanges {
      files = List.copyOf(files);
    }

    public boolean separate() {
      return ownRepository != null;
    }

    public boolean conflicted() {
      return files.stream().anyMatch(FileStatus::unmerged);
    }
  }

  public ProjectStatus {
    models = List.copyOf(models);
    projectFiles = List.copyOf(projectFiles);
    outsideFiles = List.copyOf(outsideFiles);
  }

  /** The project-relative path of a file of the project's repository. */
  public String projectPath(FileStatus f) {
    return f.path().startsWith(prefix) ? f.path().substring(prefix.length()) : null;
  }

  public boolean clean() {
    return models.isEmpty() && projectFiles.isEmpty() && outsideFiles.isEmpty();
  }

  /** The files of the project's repository that belong to the project: models and project files. */
  public List<FileStatus> projectChanges() {
    var out = new ArrayList<FileStatus>();
    for (var m : models) if (!m.separate()) out.addAll(m.files());
    out.addAll(projectFiles);
    return out;
  }

  /** Every file of the project's repository: models (not separate ones), project and outside. */
  public List<FileStatus> repositoryFiles() {
    var out = projectChanges();
    out.addAll(outsideFiles);
    return out;
  }

  /** Project files (models and project) with a change that is not staged, conflicts excluded. */
  public List<String> unstagedProjectPaths() {
    return projectChanges().stream()
        .filter(f -> !f.unmerged() && f.hasUnstagedChange())
        .map(FileStatus::path)
        .toList();
  }

  /** Every staged path of the project's repository, sorted. */
  public List<String> stagedPaths() {
    var out = new TreeSet<String>();
    for (var f : repositoryFiles()) if (f.staged()) out.add(f.path());
    return List.copyOf(out);
  }

  /** Every conflicted path of the project's repository. */
  public List<FileStatus> unmerged() {
    return repositoryFiles().stream().filter(FileStatus::unmerged).toList();
  }

  /** The models of the project's repository with conflicts. */
  public List<ModelChanges> conflictedModels() {
    return models.stream().filter(m -> !m.separate() && m.conflicted()).toList();
  }

  /** The conflicted project files (the project file, the profile library, …). */
  public List<FileStatus> conflictedProjectFiles() {
    return projectFiles.stream().filter(FileStatus::unmerged).toList();
  }

  /** The model folders that are Git repositories of their own. */
  public List<ModelChanges> separateModels() {
    return models.stream().filter(ModelChanges::separate).toList();
  }
}
