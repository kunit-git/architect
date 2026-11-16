package dev.architect.commands.generic;

import dev.architect.model.Bounds;
import dev.architect.model.generic.Item;
import dev.architect.profiles.DiagramType;
import java.util.*;

/**
 * Moves a node view as a drag and drop does: to {@code bounds}, relative to {@code parent} (null
 * for the top level), nested in it only as the diagram type's nesting rules allow. The rule's
 * semantic effects apply in the same transaction (docs/profile-definition.md): {@code ownsChild}
 * makes the parent's item the owner of the view's item, and {@code sets} sets the item's reference
 * of that key to the parent's item (a lane assignment), or adds it to a many-valued reference.
 * Leaving a parent whose rule set a reference removes the parent's item from it, unless the new
 * parent sets the same single reference; nothing else a drop does is semantic. Rejected with {@code
 * NESTING_NOT_ALLOWED} when no rule lets the parent hold the view.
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
    var env = scope.env();
    var item = scope.requireShown(node.itemId());
    var type =
        env.diagramType(scope.requireDiagram(node.diagramId()).type())
            .orElseThrow(() -> Reject.of(Reject.UNKNOWN_DIAGRAM_TYPE, "Unknown diagram type"));
    var left = rule(scope, type, node.parentId(), item).orElse(null);
    new SetBounds(view, parent, bounds).execute(scope);
    DiagramType.Nesting rule = null;
    Item hostItem = null;
    if (parent != null) {
      var host = s.nodes().get(parent);
      if (host == null || !host.diagramId().equals(node.diagramId()))
        throw Reject.of(Reject.NOT_FOUND, "No node view " + parent + " on this diagram", parent);
      hostItem = scope.requireShown(host.itemId());
      rule =
          env.nesting(type, hostItem.stereotype(), item.stereotype())
              .orElseThrow(
                  () ->
                      Reject.of(
                          "NESTING_NOT_ALLOWED",
                          type.label()
                              + " diagrams do not draw "
                              + item.stereotype().name()
                              + " inside "
                              + scope
                                  .requireShown(s.nodes().get(parent).itemId())
                                  .stereotype()
                                  .name(),
                          view,
                          parent));
    }
    if (left != null && left.rule().sets() != null && !Objects.equals(parent, node.parentId())) {
      var key = left.rule().sets();
      boolean stillSet =
          rule != null && key.equals(rule.sets()) && !Support.many(scope, item.id(), key);
      if (!stillSet) Support.unassign(scope, item.id(), key, left.item().id());
    }
    if (rule == null) return;
    if (rule.ownsChild()
        && !hostItem.id().equals(item.ownerId())
        && !Support.owns(scope.snapshot(), item.id(), hostItem.id()))
      new MoveItem(item.id(), hostItem.id()).execute(scope);
    if (rule.sets() != null) Support.assign(scope, item.id(), rule.sets(), hostItem.id());
  }

  private record Applied(DiagramType.Nesting rule, Item item) {}

  /** The nesting rule under which the view is drawn inside the view {@code parentView}, if any. */
  private static Optional<Applied> rule(
      EditScope scope, DiagramType type, UUID parentView, Item item) {
    if (parentView == null) return Optional.empty();
    var host = scope.snapshot().nodes().get(parentView);
    if (host == null) return Optional.empty();
    var hostItem = scope.snapshot().item(host.itemId()).orElse(null);
    if (hostItem == null) return Optional.empty();
    return scope
        .env()
        .nesting(type, hostItem.stereotype(), item.stereotype())
        .map(r -> new Applied(r, hostItem));
  }

  @Override
  public String label() {
    return "Move shape";
  }
}
