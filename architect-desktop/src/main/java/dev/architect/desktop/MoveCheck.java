package dev.architect.desktop;

import dev.architect.commands.ModelState;
import dev.architect.model.*;
import java.util.*;

/**
 * Explains, before anything is executed, why a containment move is not allowed. It mirrors the
 * owner-kind and cycle rules the {@code Move} command enforces, so drag and drop can refuse a drop
 * with a reason. The command engine remains authoritative: a move it rejects for another reason
 * (for example a relationship reference rule) is reported from its {@code CommandException}.
 */
public final class MoveCheck {
  private MoveCheck() {}

  /** Why moving {@code ids} under {@code targetId} is invalid, or empty if it is allowed. */
  public static Optional<String> explain(
      ModelState state, Collection<TreeRef> refs, UUID targetId) {
    if (refs.isEmpty()) return Optional.of("Nothing is selected");
    var snapshot = state.snapshot();
    var target = snapshot.elements().get(targetId);
    if (target == null)
      return Optional.of(
          snapshot.diagrams().containsKey(targetId)
              ? "A diagram cannot contain model elements or other diagrams"
              : "The target no longer exists");
    for (var ref : refs) {
      var reason = explain(state, ref, target);
      if (reason.isPresent()) return reason;
    }
    return Optional.empty();
  }

  private static Optional<String> explain(ModelState state, TreeRef ref, Element target) {
    var snapshot = state.snapshot();
    if (ref.diagram()) {
      var diagram = snapshot.diagrams().get(ref.id());
      if (diagram == null) return Optional.of("The diagram no longer exists");
      if (diagram.ownerId().equals(target.id()))
        return Optional.of("'" + diagram.name() + "' is already owned by '" + target.label() + "'");
      if (!UmlRules.DIAGRAM_OWNERS.contains(target.kind()))
        return Optional.of(
            "A diagram cannot be owned by a "
                + Labels.kind(target.kind())
                + "; allowed owners: "
                + names(UmlRules.DIAGRAM_OWNERS));
      return Optional.empty();
    }
    var element = snapshot.elements().get(ref.id());
    if (element == null) return Optional.of("The element no longer exists");
    if (element.ownerId() == null) return Optional.of("The model root cannot be moved");
    var what = Labels.kind(element.kind()) + " '" + element.label() + "'";
    if (element.ownerId().equals(target.id()))
      return Optional.of(what + " is already owned by '" + target.label() + "'");
    if (!UmlRules.canOwn(target.kind(), element.kind()))
      return Optional.of(
          "A "
              + Labels.kind(element.kind())
              + " cannot be owned by a "
              + Labels.kind(target.kind())
              + "; allowed owners: "
              + names(UmlRules.allowedOwners(element.kind())));
    var seen = new HashSet<UUID>();
    for (var current = target;
        current != null && seen.add(current.id());
        current = current.ownerId() == null ? null : snapshot.elements().get(current.ownerId()))
      if (current.id().equals(element.id()))
        return Optional.of(what + " cannot be moved into itself or one of its descendants");
    return Optional.empty();
  }

  private static String names(Set<ElementKind> kinds) {
    return String.join(", ", kinds.stream().sorted().map(Labels::kind).toList());
  }
}
