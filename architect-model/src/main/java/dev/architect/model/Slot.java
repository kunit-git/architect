package dev.architect.model;

import java.util.*;

/**
 * The value of attribute {@code definingFeatureId} in the owning object, as text ({@code ""} = no
 * value given). It is deleted with its attribute (ADR 0008 §13).
 */
public record Slot(
    UUID id,
    UUID ownerId,
    UUID definingFeatureId,
    String value,
    String documentation,
    Extensions extensions)
    implements Element {
  public Slot {
    Element.requireValues(id, ownerId, definingFeatureId, value, documentation, extensions);
  }

  @Override
  public ElementKind kind() {
    return ElementKind.SLOT;
  }

  @Override
  public String label() {
    return "Slot";
  }

  @Override
  public List<Reference> references() {
    return List.of(new Reference("definingFeatureId", definingFeatureId));
  }
}
