package dev.architect.commands;

import static dev.architect.commands.Problems.*;

import dev.architect.model.*;
import java.util.*;

/**
 * Writes complete element records prepared outside the editor, such as a reviewed XMI import (ADR
 * 0008 §6): each record either creates an element under an unused ID or replaces the existing
 * element of the same kind with that ID. The transaction is checked like any other, so records that
 * would add structural errors reject the whole import and leave the model unchanged.
 */
public record ImportElements(String description, List<Element> records) implements Command {
  public ImportElements {
    Objects.requireNonNull(description);
    records = List.copyOf(records);
  }

  @Override
  public void execute(EditContext ctx) {
    var seen = new HashSet<UUID>();
    for (var e : records) {
      if (!seen.add(e.id()))
        throw reject(DUPLICATE_ID, "The import names element " + e.id() + " twice", e.id());
      if (e instanceof UmlModel)
        throw reject(ROOT_IMMUTABLE, "An import cannot replace the model root", e.id());
      var existing = ctx.element(e.id());
      if (existing.isPresent()) {
        if (existing.get().kind() != e.kind())
          throw reject(
              INVALID_VALUE,
              "Element "
                  + e.id()
                  + " is a "
                  + existing.get().kind().jsonName()
                  + ", not a "
                  + e.kind().jsonName(),
              e.id());
        if (e.kind().isRelationship()
            && !UmlRules.relationshipEnds(existing.get()).equals(UmlRules.relationshipEnds(e)))
          ctx.endsChanged(e.id());
        ctx.put(e);
      } else {
        if (ctx.inUse(e.id())) throw reject(DUPLICATE_ID, "ID " + e.id() + " is in use", e.id());
        if (e instanceof Association a)
          for (var end : a.ends())
            if (ctx.inUse(end.id()))
              throw reject(DUPLICATE_ID, "ID " + end.id() + " is in use", e.id(), end.id());
        ctx.put(e);
        ctx.created(e.id());
      }
    }
  }

  @Override
  public String label() {
    return description;
  }
}
