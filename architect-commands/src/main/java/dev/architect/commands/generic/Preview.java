package dev.architect.commands.generic;

import dev.architect.profiles.Finding;
import dev.architect.profiles.model.Delta;
import java.util.*;

/**
 * What a transaction would do, computed in isolation. A preview is tied to its base revision and
 * environment digest; executing it later re-runs the edits against the then-current state, and a
 * caller that requires the previewed state passes both to {@link Editor#execute}.
 */
public record Preview(State base, State result, Delta delta, List<UUID> created) {
  public Preview {
    created = List.copyOf(created);
  }

  /** The environment digest the preview was computed under. */
  public String environment() {
    return base.environment();
  }

  /** Findings of the resulting state that the base state does not have. */
  public List<Finding> newFindings() {
    var before = new HashSet<List<Object>>();
    for (var f : base.findings()) before.add(Editor.identity(f));
    return result.findings().stream().filter(f -> !before.contains(Editor.identity(f))).toList();
  }
}
