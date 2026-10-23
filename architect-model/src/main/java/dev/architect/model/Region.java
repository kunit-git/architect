package dev.architect.model;

import java.util.UUID;

/**
 * An orthogonal part of a state machine or of a composite state: it owns states, pseudostates,
 * final states and transitions. {@code name} is empty when unnamed.
 */
public record Region(
    UUID id, UUID ownerId, String name, String documentation, Extensions extensions)
    implements Element {
  public Region {
    Element.requireValues(id, ownerId, name, documentation, extensions);
  }

  @Override
  public ElementKind kind() {
    return ElementKind.REGION;
  }

  @Override
  public String label() {
    return name.isEmpty() ? "Region" : name;
  }
}
