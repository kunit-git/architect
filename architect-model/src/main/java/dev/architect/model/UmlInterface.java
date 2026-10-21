package dev.architect.model;

import java.util.UUID;

public record UmlInterface(
    UUID id,
    UUID ownerId,
    String name,
    Visibility visibility,
    String documentation,
    Extensions extensions)
    implements Element {
  public UmlInterface {
    Element.requireValues(id, ownerId, name, visibility, documentation, extensions);
  }

  @Override
  public ElementKind kind() {
    return ElementKind.INTERFACE;
  }

  @Override
  public String label() {
    return name;
  }
}
