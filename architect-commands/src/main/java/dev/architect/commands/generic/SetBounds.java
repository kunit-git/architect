package dev.architect.commands.generic;

import dev.architect.model.Bounds;
import java.util.*;

/**
 * Moves or resizes a node view, and optionally nests it in another node view of the same diagram
 * ({@code parent}; null keeps it top-level). Bounds are relative to the parent. Nesting is
 * presentation only.
 */
public record SetBounds(UUID view, UUID parent, Bounds bounds) implements Edit {
  public SetBounds {
    Objects.requireNonNull(view);
    Objects.requireNonNull(bounds);
  }

  @Override
  public void execute(EditScope scope) {
    var n = scope.snapshot().nodes().get(view);
    if (n == null) throw Reject.of(Reject.NOT_FOUND, "No node view " + view, view);
    var next = n.withParent(parent, bounds);
    if (!next.equals(n)) scope.put(next);
  }

  @Override
  public String label() {
    return "Move shape";
  }
}
