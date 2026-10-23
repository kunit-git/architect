package dev.architect.model;

import java.util.*;

/**
 * «include»: the owning (including) use case always performs {@code additionId}'s behavior. Owned
 * by the including case, as a generalization is owned by the specific classifier.
 */
public record Include(
    UUID id, UUID ownerId, UUID additionId, String documentation, Extensions extensions)
    implements Element {
  public Include {
    Element.requireValues(id, ownerId, additionId, documentation, extensions);
  }

  @Override
  public ElementKind kind() {
    return ElementKind.INCLUDE;
  }

  @Override
  public String label() {
    return "Include";
  }

  @Override
  public List<Reference> references() {
    return List.of(new Reference("additionId", additionId));
  }
}
