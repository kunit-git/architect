package dev.architect.model;

import java.util.UUID;

public record UmlPackage(
    UUID id,
    UUID ownerId,
    String name,
    Visibility visibility,
    String documentation,
    Extensions extensions)
    implements Element {
  public UmlPackage {
    Element.requireValues(id, ownerId, name, visibility, documentation, extensions);
  }

  @Override
  public ElementKind kind() {
    return ElementKind.PACKAGE;
  }

  @Override
  public String label() {
    return name;
  }
}
