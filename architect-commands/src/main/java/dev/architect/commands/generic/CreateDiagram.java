package dev.architect.commands.generic;

import dev.architect.model.generic.Diagram;
import dev.architect.model.generic.DiagramTypeId;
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
    if (scope.env().diagramType(type).isEmpty())
      throw Reject.of(Reject.UNKNOWN_DIAGRAM_TYPE, type + " is not in the profile");
    scope.require(owner);
    var diagram = new Diagram(scope.claim(id), owner, type, name, null);
    scope.put(diagram);
    scope.created(diagram.id());
  }

  @Override
  public String label() {
    return "Create diagram";
  }
}
