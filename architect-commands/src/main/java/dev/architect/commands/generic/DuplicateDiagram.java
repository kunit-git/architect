package dev.architect.commands.generic;

import java.util.*;

/**
 * Copies a diagram with its views, which show the same items, into {@code owner} (null: the
 * original's owner), named "name copy" when a sibling diagram has its name. {@code copyId} may be
 * null to generate one.
 */
public record DuplicateDiagram(UUID diagram, UUID owner, UUID copyId) implements Edit {
  public DuplicateDiagram {
    Objects.requireNonNull(diagram);
  }

  @Override
  public void execute(EditScope scope) {
    var d = scope.requireDiagram(diagram);
    var target = owner == null ? d.ownerId() : owner;
    var host = scope.require(target);
    var type = scope.env().diagramType(d.type()).orElse(null);
    if (type == null || !scope.env().isAnyOf(host.stereotype(), type.owners()))
      throw Reject.of(
          Reject.INVALID_VALUE, host.stereotype() + " items cannot own " + d.type() + " diagrams");
    var taken = new HashSet<String>();
    for (var sibling : scope.index().diagrams(target))
      taken.add(scope.snapshot().diagrams().get(sibling).name());
    var id = scope.claim(copyId);
    Support.copyDiagram(
        scope, d, id, target, Support.uniqueCopyName(d.name(), taken), Map.of(), Map.of());
    scope.created(id);
  }

  @Override
  public String label() {
    return "Duplicate diagram";
  }
}
