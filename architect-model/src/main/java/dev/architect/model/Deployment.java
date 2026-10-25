package dev.architect.model;

import java.util.*;

/**
 * «deploy»: the owning artifact (its source) is deployed to {@code locationId}, a node, device or
 * execution environment. Drawn from the artifact to the target.
 */
public record Deployment(
    UUID id, UUID ownerId, UUID locationId, String documentation, Extensions extensions)
    implements Element {
  public Deployment {
    Element.requireValues(id, ownerId, locationId, documentation, extensions);
  }

  @Override
  public ElementKind kind() {
    return ElementKind.DEPLOYMENT;
  }

  @Override
  public String label() {
    return "Deployment";
  }

  @Override
  public List<Reference> references() {
    return List.of(new Reference("locationId", locationId));
  }
}
