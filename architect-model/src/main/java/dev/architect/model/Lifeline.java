package dev.architect.model;

import java.util.*;

/**
 * A participant of an interaction, optionally typed by the classifier it is an instance of ({@code
 * typeId}, null when untyped). {@code name} is empty when unnamed (an anonymous {@code :Type}).
 */
public record Lifeline(
    UUID id, UUID ownerId, String name, UUID typeId, String documentation, Extensions extensions)
    implements Element {
  public Lifeline {
    Element.requireValues(id, ownerId, name, documentation, extensions);
  }

  @Override
  public ElementKind kind() {
    return ElementKind.LIFELINE;
  }

  @Override
  public String label() {
    return name.isEmpty() ? "Lifeline" : name;
  }

  @Override
  public List<Reference> references() {
    return typeId == null ? List.of() : List.of(new Reference("typeId", typeId));
  }
}
