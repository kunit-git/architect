package dev.architect.commands.generic;

import dev.architect.model.generic.Diagram;
import dev.architect.model.generic.DiagramTypeId;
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
    scope.require(owner);
    var diagram = new Diagram(scope.claim(id), owner, type, name, null);
    // A table or matrix keeps its own copy of its type's presets, so a profile upgrade that changes
    // them leaves existing views as they were.
    if (t.table() != null) diagram = ViewSpecs.with(diagram, ViewSpecs.preset(t.table()));
    if (t.matrix() != null) diagram = ViewSpecs.with(diagram, ViewSpecs.preset(t.matrix()));
    scope.put(diagram);
    scope.created(diagram.id());
  }

  @Override
  public String label() {
    return "Create diagram";
  }
}
