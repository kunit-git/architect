package dev.architect.git;

import java.util.*;

/**
 * Where the repository stands: branch, commit, upstream distance and an operation in progress.
 *
 * @param branch the checked-out branch, or null when HEAD is detached
 * @param head the commit ID of HEAD, or null before the first commit
 * @param upstream the upstream branch, or null
 * @param inputs the three revisions of an operation that is waiting for conflict resolution, or
 *     null
 */
public record RepositoryState(
    String branch,
    String head,
    Operation operation,
    String upstream,
    int ahead,
    int behind,
    MergeInputs inputs) {
  /** A history operation Git has started and not finished. */
  public enum Operation {
    NONE("No operation in progress"),
    MERGE("Merge in progress"),
    REBASE("Rebase in progress"),
    CHERRY_PICK("Cherry-pick in progress"),
    REVERT("Revert in progress");

    private final String label;

    Operation(String label) {
      this.label = label;
    }

    public String label() {
      return label;
    }
  }

  /**
   * The three revisions of an operation, with what "ours" and "theirs" mean in it: in a merge ours
   * is the checked-out branch; in a rebase ours is the branch being rebased onto, with the commits
   * already replayed, and theirs is your commit being replayed.
   */
  public record MergeInputs(
      Operation operation,
      String base,
      String ours,
      String theirs,
      String baseLabel,
      String oursLabel,
      String theirsLabel) {
    public MergeInputs {
      Objects.requireNonNull(base);
      Objects.requireNonNull(ours);
      Objects.requireNonNull(theirs);
    }

    /** Several lines explaining the revisions, for people. */
    public List<String> explanation() {
      return List.of(
          operation.label() + ".",
          "Base:   " + baseLabel + " (" + shortId(base) + ")",
          "Ours:   " + oursLabel + " (" + shortId(ours) + ")",
          "Theirs: " + theirsLabel + " (" + shortId(theirs) + ")");
    }
  }

  public RepositoryState {
    Objects.requireNonNull(operation);
  }

  public boolean detached() {
    return branch == null;
  }

  /** One line such as "main (a1b2c3d), 2 ahead of origin/main; merge in progress". */
  public String summary() {
    var out = new StringBuilder();
    out.append(branch == null ? "detached HEAD" : branch);
    out.append(head == null ? " (no commits yet)" : " (" + shortId(head) + ")");
    if (upstream != null) {
      if (ahead == 0 && behind == 0) out.append(", up to date with ").append(upstream);
      else {
        out.append(", ");
        if (ahead > 0) out.append(ahead).append(" ahead");
        if (ahead > 0 && behind > 0) out.append(", ");
        if (behind > 0) out.append(behind).append(" behind");
        out.append(" of ").append(upstream);
      }
    }
    if (operation != Operation.NONE)
      out.append("; ").append(operation.label().toLowerCase(Locale.ROOT));
    return out.toString();
  }

  static String shortId(String id) {
    return id == null ? "none" : id.substring(0, Math.min(7, id.length()));
  }
}
