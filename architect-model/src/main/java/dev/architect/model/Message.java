package dev.architect.model;

import java.util.*;

/**
 * A message of an interaction from lifeline {@code sourceId} to lifeline {@code targetId}, owned by
 * the interaction or by an interaction operand of it. Its {@code order} places it among the
 * messages and combined fragments of its owner (ADR 0008 §11); {@code name} (for example {@code
 * pay(total)}) is empty when unnamed.
 */
public record Message(
    UUID id,
    UUID ownerId,
    OrderKey order,
    String name,
    MessageSort messageSort,
    UUID sourceId,
    UUID targetId,
    String documentation,
    Extensions extensions)
    implements Element, Element.Ordered {
  public Message {
    Element.requireValues(
        id, ownerId, order, name, messageSort, sourceId, targetId, documentation, extensions);
  }

  @Override
  public ElementKind kind() {
    return ElementKind.MESSAGE;
  }

  @Override
  public String label() {
    return name.isEmpty() ? "Message" : name;
  }

  @Override
  public List<Reference> references() {
    return List.of(new Reference("sourceId", sourceId), new Reference("targetId", targetId));
  }
}
