package dev.architect.commands.generic;

import java.util.*;

/**
 * Removes views and diagrams without deleting any item: removing a view leaves the item in the
 * model (docs/profile-definition.md). Edges attached to a removed view go with it; node views
 * nested in it are lifted to its parent. IDs may name node views, edge views or diagrams.
 */
public record RemoveViews(Set<UUID> views) implements Edit {
  public RemoveViews {
    views = Collections.unmodifiableSortedSet(new TreeSet<>(views));
  }

  @Override
  public void execute(EditScope scope) {
    var s = scope.snapshot();
    var plain = new TreeSet<UUID>();
    for (var id : views) {
      if (s.diagrams().containsKey(id)) scope.removeDiagram(id);
      else if (s.nodes().containsKey(id) || s.edges().containsKey(id)) plain.add(id);
      else throw Reject.of(Reject.NOT_FOUND, "No view or diagram " + id, id);
    }
    plain.removeIf(
        id ->
            !scope.snapshot().nodes().containsKey(id) && !scope.snapshot().edges().containsKey(id));
    Support.removeViews(scope, plain);
  }

  @Override
  public String label() {
    return "Remove from diagram";
  }
}
