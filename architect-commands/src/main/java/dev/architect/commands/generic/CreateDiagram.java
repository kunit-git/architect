package dev.architect.commands.generic;

import dev.architect.model.generic.Diagram;
import dev.architect.model.generic.DiagramTypeId;
import dev.architect.model.generic.Value;
import dev.architect.profiles.views.ViewSpecs;
import java.util.*;

/** Creates a diagram of a profile diagram type, owned by an item the type permits. */
public record CreateDiagram(UUID id, DiagramTypeId type, UUID owner, String name) implements Edit {
  public CreateDiagram {
    Objects.requireNonNull(type);
    Objects.requireNonNull(owner);
    Objects.requireNonNull(name);
  }

  public CreateDiagram(DiagramTypeId type, UUID owner, String name) {
    this(null, type, owner, name);
  }

  @Override
  public void execute(EditScope scope) {
    var t =
        scope
            .env()
            .diagramType(type)
            .orElseThrow(
                () -> Reject.of(Reject.UNKNOWN_DIAGRAM_TYPE, type + " is not in the profile"));
    var requestedOwner = scope.require(owner);
    if (!scope.env().isAnyOf(requestedOwner.stereotype(), t.owners()))
      throw Reject.of(
          "DIAGRAM_OWNER_NOT_ALLOWED",
          requestedOwner.stereotype() + " cannot own a " + t.label(),
          owner);
    var diagramId = scope.claim(id);
    // Keep the diagram first in the result, even when its subject and frame are also created.
    scope.created(diagramId);
    var diagramOwner = owner;
    if (t.subject() != null
        && !scope.env().isA(requestedOwner.stereotype(), t.subject().stereotype())) {
      new CreateItem(
              t.subject().stereotype(),
              owner,
              Map.of(t.subject().nameProperty(), new Value.Text(name)))
          .execute(scope);
      diagramOwner = scope.createdIds().getLast();
    }
    var diagram = new Diagram(diagramId, diagramOwner, type, name, null);
    // A table or matrix keeps its own copy of its type's presets, so a profile upgrade that changes
    // them leaves existing views as they were.
    if (t.table() != null) diagram = ViewSpecs.with(diagram, ViewSpecs.preset(t.table()));
    if (t.matrix() != null) diagram = ViewSpecs.with(diagram, ViewSpecs.preset(t.matrix()));
    scope.put(diagram);
    if (t.subject() != null)
      new AddNode(null, diagram.id(), diagramOwner, t.subject().presentation(), null, null)
          .execute(scope);
  }

  @Override
  public String label() {
    return "Create diagram";
  }
}
