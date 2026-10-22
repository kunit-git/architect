package dev.architect.git;

import java.util.*;

/**
 * Changed files of the work tree, split into the model's files (with the record each one stores)
 * and other files of a mixed repository.
 */
public record RepositoryStatus(
    RepositoryState state, List<FileStatus> modelFiles, List<FileStatus> otherFiles) {
  /**
   * One changed path, as Git reports it.
   *
   * @param path repository-relative path with {@code /} separators
   * @param originalPath the source of a rename or copy, or null
   * @param index the staged change: {@code .} none, {@code M A D R C T}, or {@code ?} untracked
   * @param workTree the unstaged change, with the same letters
   * @param modelPath the path inside the model directory, or null for files outside it
   * @param record the record stored at the path, or null for other files
   */
  public record FileStatus(
      String path,
      String originalPath,
      char index,
      char workTree,
      boolean unmerged,
      String modelPath,
      RecordRef record) {
    public boolean untracked() {
      return index == '?';
    }

    /** True when the index holds a change of this path that a commit would include. */
    public boolean staged() {
      return !unmerged && index != '.' && index != '?';
    }

    /** True when the work tree has a change that is not staged. */
    public boolean hasUnstagedChange() {
      return unmerged || workTree != '.';
    }

    /** A word for people: conflicted, untracked, added, deleted, renamed or modified. */
    public String description() {
      if (unmerged) return "conflicted";
      if (untracked()) return "untracked";
      char c = index != '.' ? index : workTree;
      return switch (c) {
        case 'A' -> "added";
        case 'D' -> "deleted";
        case 'R' -> "renamed";
        case 'C' -> "copied";
        case 'T' -> "type changed";
        default -> "modified";
      };
    }
  }

  public RepositoryStatus {
    modelFiles = List.copyOf(modelFiles);
    otherFiles = List.copyOf(otherFiles);
  }

  public boolean clean() {
    return modelFiles.isEmpty() && otherFiles.isEmpty();
  }

  public List<FileStatus> unmerged() {
    var out = new ArrayList<FileStatus>();
    for (var f : modelFiles) if (f.unmerged()) out.add(f);
    for (var f : otherFiles) if (f.unmerged()) out.add(f);
    return out;
  }

  /** Model files with a change that is not staged (including untracked files). */
  public List<FileStatus> unstagedModelFiles() {
    return modelFiles.stream().filter(FileStatus::hasUnstagedChange).toList();
  }

  /** Every staged path, model and other, sorted. */
  public List<String> stagedPaths() {
    var out = new TreeSet<String>();
    for (var f : modelFiles) if (f.staged()) out.add(f.path());
    for (var f : otherFiles) if (f.staged()) out.add(f.path());
    return List.copyOf(out);
  }
}
