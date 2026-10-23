package dev.architect.model;

import java.util.*;

/**
 * «manifest»: the owning artifact is the physical realization of {@code utilizedElementId}. Owned
 * by the artifact, as UML specifies.
 */
public record Manifestation(
    UUID id, UUID ownerId, UUID utilizedElementId, String documentation, Extensions extensions)
    implements Element {
  public Manifestation {
    Element.requireValues(id, ownerId, utilizedElementId, documentation, extensions);
  }

  @Override
  public ElementKind kind() {
    return ElementKind.MANIFESTATION;
  }

  @Override
  public String label() {
    return "Manifestation";
  }

  @Override
  public List<Reference> references() {
    return List.of(new Reference("utilizedElementId", utilizedElementId));
  }
}
