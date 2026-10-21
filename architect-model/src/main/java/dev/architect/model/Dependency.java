package dev.architect.model;

import java.util.*;

/** Owned by a package; {@code name} is empty when unnamed. */
public record Dependency(
    UUID id,
    UUID ownerId,
    String name,
    UUID clientId,
    UUID supplierId,
    String documentation,
    Extensions extensions)
    implements Element {
  public Dependency {
    Element.requireValues(id, ownerId, name, clientId, supplierId, documentation, extensions);
  }

  @Override
  public ElementKind kind() {
    return ElementKind.DEPENDENCY;
  }

  @Override
  public String label() {
    return name.isEmpty() ? "Dependency" : name;
  }

  @Override
  public List<Reference> references() {
    return List.of(new Reference("clientId", clientId), new Reference("supplierId", supplierId));
  }
}
