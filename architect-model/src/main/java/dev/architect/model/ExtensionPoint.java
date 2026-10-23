package dev.architect.model;

import java.util.UUID;

/** A named point in the owning use case where extending use cases may add behavior. */
public record ExtensionPoint(
    UUID id, UUID ownerId, String name, String documentation, Extensions extensions)
    implements Element {
  public ExtensionPoint {
    Element.requireValues(id, ownerId, name, documentation, extensions);
  }

  @Override
  public ElementKind kind() {
    return ElementKind.EXTENSION_POINT;
  }

  @Override
  public String label() {
    return name;
  }
}
