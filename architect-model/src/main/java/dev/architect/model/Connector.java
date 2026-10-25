package dev.architect.model;

import java.util.*;

/**
 * A link from the owning connectable element (its source) to {@code targetId}, in the internal
 * structure of one component ({@link ComponentRules#connectorOwner}): its ports, the components it
 * owns (its parts) and their ports. Whether it is an assembly or a delegation is derived ({@link
 * ComponentRules#connectorKind}); {@code name} is empty when unnamed.
 */
public record Connector(
    UUID id, UUID ownerId, String name, UUID targetId, String documentation, Extensions extensions)
    implements Element {
  public Connector {
    Element.requireValues(id, ownerId, name, targetId, documentation, extensions);
  }

  @Override
  public ElementKind kind() {
    return ElementKind.CONNECTOR;
  }

  @Override
  public String label() {
    return name.isEmpty() ? "Connector" : name;
  }

  @Override
  public List<Reference> references() {
    return List.of(new Reference("targetId", targetId));
  }
}
