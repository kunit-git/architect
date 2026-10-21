package dev.architect.commands;

import static dev.architect.commands.Problems.*;

import dev.architect.model.*;
import java.util.*;

/**
 * Creates an empty diagram owned by a model, package, class or component. Diagrams are model
 * resources shown in the containment tree; their views are separate records.
 *
 * @param id the diagram's ID, or null to generate one
 */
public record CreateDiagram(UUID id, UUID ownerId, DiagramKind kind, String name)
    implements Command {
  public CreateDiagram {
    Objects.requireNonNull(ownerId);
    Objects.requireNonNull(kind);
    Objects.requireNonNull(name);
  }

  @Override
  public void execute(EditContext ctx) {
    var owner = ctx.requireElement(ownerId);
    var newId = id == null ? ctx.newId() : id;
    if (ctx.inUse(newId)) throw reject(DUPLICATE_ID, "ID " + newId + " is already in use", newId);
    if (!UmlRules.DIAGRAM_OWNERS.contains(owner.kind()))
      throw reject(
          INVALID_OWNER_KIND, "A diagram cannot be owned by a " + owner.kind().jsonName(), newId);
    try {
      UmlRules.checkName(name);
    } catch (IllegalArgumentException e) {
      throw reject(INVALID_VALUE, e.getMessage(), newId);
    }
    ctx.put(new Diagram(newId, ownerId, kind, name, "", Extensions.NONE));
    ctx.created(newId);
  }

  @Override
  public String label() {
    return "Create diagram '" + name + "'";
  }
}
