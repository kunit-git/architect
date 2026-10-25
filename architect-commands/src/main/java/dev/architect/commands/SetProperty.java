package dev.architect.commands;

import static dev.architect.commands.Problems.*;

import dev.architect.model.*;
import java.util.*;

/**
 * Sets one property of an element ({@link ElementProperties} names and types) or of a diagram
 * ({@code name}, {@code documentation}). Setting a relationship's end reference (for example {@code
 * generalId} or {@code ends[1].typeId}) is a relationship change: edge views that no longer show
 * the relationship's ends are removed in the same transaction. An association's {@code
 * ends[0].typeId} is its owner, so setting it is a {@link Move}; setting a message's {@code
 * enclosingId} moves it to the end of that interaction's or operand's fragments. A tagged value
 * ({@code values[<tagId>]}) must name an existing tag definition; null removes it.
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
      var d = diagram.get();
      var owner = ctx.element(d.ownerId()).orElse(null);
      var paired = Interactions.diagramOf(owner, ctx.diagramsOwnedBy(d.ownerId()));
      ctx.put(setOnDiagram(d));
      if (property.equals("name") && paired.filter(p -> p.id().equals(id)).isPresent())
        ctx.put(ElementProperties.with(owner, "name", value));
      return;
    }
    var element = ctx.requireElement(id);
    if (element instanceof Association && property.equals("ends[0].typeId")) {
      if (!(value instanceof UUID owner))
        throw reject(INVALID_VALUE, "Property 'ends[0].typeId' requires a UUID", id);
      new Move(id, owner, null).execute(ctx);
      return;
    }
    if (element instanceof Message && property.equals("enclosingId") && value instanceof UUID to) {
      if (!(ctx.requireElement(to) instanceof UmlInteraction
          || ctx.requireElement(to) instanceof InteractionOperand))
        throw reject(
            INVALID_REFERENCE_KIND,
            "message enclosingId must be an Interaction or InteractionOperand",
            id,
            to);
      new Move(id, to, null).execute(ctx);
      return;
    }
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
    var paired =
        property.equals("name")
            ? Interactions.diagramOf(element, ctx.diagramsOwnedBy(id))
            : Optional.<Diagram>empty();
    ctx.put(updated);
    paired.ifPresent(
        d ->
            ctx.put(
                new Diagram(
                    d.id(),
                    d.ownerId(),
                    d.kind(),
                    ((UmlInteraction) updated).name(),
                    d.documentation(),
                    d.extensions())));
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
