package dev.architect.commands;

import static dev.architect.commands.Problems.*;

import dev.architect.model.*;
import java.util.*;

/**
 * Sets one property of an element ({@link ElementProperties} names and types) or of a diagram
 * ({@code name}, {@code documentation}). Setting a relationship's end reference (for example {@code
 * generalId} or {@code ends[1].typeId}) is a relationship change: edge views that no longer show
 * the relationship's ends are removed in the same transaction. A tagged value ({@code
 * values[<tagId>]}) must name an existing tag definition; null removes it.
 */
public record SetProperty(UUID id, String property, Object value) implements Command {
  public SetProperty {
    Objects.requireNonNull(id);
    Objects.requireNonNull(property);
  }

  @Override
  public void execute(EditContext ctx) {
    var diagram = ctx.diagram(id);
    if (diagram.isPresent()) {
      ctx.put(setOnDiagram(diagram.get()));
      return;
    }
    var element = ctx.requireElement(id);
    var descriptor =
        ElementProperties.find(element.kind(), property)
            .orElseThrow(
                () ->
                    reject(
                        UNKNOWN_PROPERTY,
                        element.kind().jsonName() + " has no editable property '" + property + "'",
                        id));
    Element updated;
    try {
      updated = ElementProperties.with(element, property, value);
    } catch (IllegalArgumentException e) {
      throw reject(INVALID_VALUE, e.getMessage(), id);
    }
    if (descriptor.type().isReference()
        || (value != null && ElementProperties.tagDefinition(property).isPresent()))
      CommandSupport.checkReference(ctx, updated, property);
    ctx.put(updated);
    if (descriptor.type().isReference() && element.kind().isRelationship()) ctx.endsChanged(id);
  }

  private Diagram setOnDiagram(Diagram d) {
    try {
      return switch (property) {
        case "name" ->
            new Diagram(
                d.id(),
                d.ownerId(),
                d.kind(),
                UmlRules.checkName(string()),
                d.documentation(),
                d.extensions());
        case "documentation" ->
            new Diagram(
                d.id(),
                d.ownerId(),
                d.kind(),
                d.name(),
                UmlRules.checkText(string()),
                d.extensions());
        default ->
            throw reject(
                UNKNOWN_PROPERTY, "Diagrams have no editable property '" + property + "'", id);
      };
    } catch (IllegalArgumentException e) {
      throw reject(INVALID_VALUE, "Property '" + property + "': " + e.getMessage(), id);
    }
  }

  private String string() {
    if (value instanceof String s) return s;
    throw new IllegalArgumentException("requires a String");
  }

  @Override
  public String label() {
    return "Set " + property;
  }
}
