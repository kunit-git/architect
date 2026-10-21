package dev.architect.model;

import java.util.*;

/** Owned by the specific classifier; {@code generalId} is the more general classifier. */
public record Generalization(
    UUID id, UUID ownerId, UUID generalId, String documentation, Extensions extensions)
    implements Element {
  public Generalization {
    Element.requireValues(id, ownerId, generalId, documentation, extensions);
  }

  @Override
  public ElementKind kind() {
    return ElementKind.GENERALIZATION;
  }

  @Override
  public String label() {
    return "Generalization";
  }

  @Override
  public List<Reference> references() {
    return List.of(new Reference("generalId", generalId));
  }
}
