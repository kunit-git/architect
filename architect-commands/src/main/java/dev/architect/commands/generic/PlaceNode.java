package dev.architect.commands.generic;

import dev.architect.model.Bounds;
import java.util.*;

/**
 * Moves a node view as a drag and drop does: to {@code bounds}, relative to {@code parent} (null
 * for the top level), nested in it only as the diagram type's nesting rules allow. A rule that
 * declares {@code ownsChild} also makes the parent's item the owner of the view's item, in the same
 * transaction; that is the only semantic effect a drop has (PLAN_PROFILE.md §8.1). Rejected with
 * {@code NESTING_NOT_ALLOWED} when no rule lets the parent hold the view.
 */
public record PlaceNode(UUID view, UUID parent, Bounds bounds) implements Edit {
  public PlaceNode {
    Objects.requireNonNull(view);
    Objects.requireNonNull(bounds);
  }

  @Override
  public void execute(EditScope scope) {
    var s = scope.snapshot();
    var node = s.nodes().get(view);
    if (node == null) throw Reject.of(Reject.NOT_FOUND, "No node view " + view, view);
    new SetBounds(view, parent, bounds).execute(scope);
    if (parent == null) return;
    var host = s.nodes().get(parent);
    if (host == null || !host.diagramId().equals(node.diagramId()))
      throw Reject.of(Reject.NOT_FOUND, "No node view " + parent + " on this diagram", parent);
    var env = scope.env();
    var item = scope.require(node.itemId());
    var hostItem = scope.require(host.itemId());
    var type =
        env.diagramType(scope.requireDiagram(node.diagramId()).type())
            .orElseThrow(() -> Reject.of(Reject.UNKNOWN_DIAGRAM_TYPE, "Unknown diagram type"));
    var rule = env.nesting(type, hostItem.stereotype(), item.stereotype());
    if (rule.isEmpty())
      throw Reject.of(
          "NESTING_NOT_ALLOWED",
          type.label()
              + " diagrams do not draw "
              + item.stereotype().name()
              + " inside "
              + hostItem.stereotype().name(),
          view,
          parent);
    if (rule.get().ownsChild()
        && !hostItem.id().equals(item.ownerId())
        && !Support.owns(scope.snapshot(), item.id(), hostItem.id()))
      new MoveItem(item.id(), hostItem.id()).execute(scope);
  }

  @Override
  public String label() {
    return "Move shape";
  }
}
