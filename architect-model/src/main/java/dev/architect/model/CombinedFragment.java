package dev.architect.model;

import java.util.UUID;

/**
 * A combined fragment of an interaction: an {@code interactionOperator} applied to its ordered
 * operands. Its {@code order} places it among the messages and combined fragments of its owner, the
 * interaction or an operand of an enclosing fragment (ADR 0008 §11).
 */
public record CombinedFragment(
    UUID id,
    UUID ownerId,
    OrderKey order,
    InteractionOperator interactionOperator,
    String documentation,
    Extensions extensions)
    implements Element, Element.Ordered {
  public CombinedFragment {
    Element.requireValues(id, ownerId, order, interactionOperator, documentation, extensions);
  }

  @Override
  public ElementKind kind() {
    return ElementKind.COMBINED_FRAGMENT;
  }

  @Override
  public String label() {
    return interactionOperator.label();
  }
}
