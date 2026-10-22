package dev.architect.model;

import java.util.*;

/**
 * A link between two connectable elements in the internal structure of the owning component: its
 * ports, the components it owns (its parts) and their ports. Whether it is an assembly or a
 * delegation is derived ({@link ComponentRules#connectorKind}); {@code name} is empty when unnamed.
 */
public record Connector(
    UUID id,
    UUID ownerId,
    String name,
    UUID sourceId,
    UUID targetId,
    String documentation,
    Extensions extensions)
    implements Element {
  public Connector {
    Element.requireValues(id, ownerId, name, sourceId, targetId, documentation, extensions);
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
    return List.of(new Reference("sourceId", sourceId), new Reference("targetId", targetId));
  }
}
