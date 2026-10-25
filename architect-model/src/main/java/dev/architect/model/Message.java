package dev.architect.model;

import java.util.*;

/**
 * A message of an interaction from the owning lifeline (its source) to lifeline {@code targetId}.
 * It is a fragment of {@code enclosingId}, the interaction or an interaction operand of it, and its
 * {@code order} places it among the messages and combined fragments of that fragment owner (ADR
 * 0009); {@code name} (for example {@code pay(total)}) is empty when unnamed.
 */
public record Message(
    UUID id,
    UUID ownerId,
    UUID enclosingId,
    OrderKey order,
    String name,
    MessageSort messageSort,
    UUID targetId,
    String documentation,
    Extensions extensions)
    implements Element, Element.Ordered {
  public Message {
    Element.requireValues(
        id, ownerId, enclosingId, order, name, messageSort, targetId, documentation, extensions);
  }

  @Override
  public UUID orderScope() {
    return enclosingId;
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
    return List.of(new Reference("enclosingId", enclosingId), new Reference("targetId", targetId));
  }
}
