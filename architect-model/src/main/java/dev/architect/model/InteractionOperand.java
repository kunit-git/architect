package dev.architect.model;

import java.util.UUID;

/**
 * An operand of a combined fragment, in {@code order}: it owns messages and nested combined
 * fragments, in order. {@code guard} is plain text, {@code ""} when absent.
 */
public record InteractionOperand(
    UUID id,
    UUID ownerId,
    OrderKey order,
    String guard,
    String documentation,
    Extensions extensions)
    implements Element, Element.Ordered {
  public InteractionOperand {
    Element.requireValues(id, ownerId, order, guard, documentation, extensions);
  }

  @Override
  public ElementKind kind() {
    return ElementKind.INTERACTION_OPERAND;
  }

  @Override
  public String label() {
    return guard.isEmpty() ? "Operand" : "[" + guard.lines().findFirst().orElse("") + "]";
  }
}
