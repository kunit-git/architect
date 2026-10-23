package dev.architect.model;

import java.util.*;

/**
 * «deploy»: {@code deployedArtifactId} is deployed to the owning node, device or execution
 * environment (the deployment target, which owns its deployments as UML specifies). Drawn from the
 * artifact to the target.
 */
public record Deployment(
    UUID id, UUID ownerId, UUID deployedArtifactId, String documentation, Extensions extensions)
    implements Element {
  public Deployment {
    Element.requireValues(id, ownerId, deployedArtifactId, documentation, extensions);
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
    return List.of(new Reference("deployedArtifactId", deployedArtifactId));
  }
}
