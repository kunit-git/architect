package dev.architect.model;

import java.util.UUID;

public record UmlPrimitiveType(
    UUID id,
    UUID ownerId,
    String name,
    Visibility visibility,
    String documentation,
    Extensions extensions)
    implements Element {
  public UmlPrimitiveType {
    Element.requireValues(id, ownerId, name, visibility, documentation, extensions);
  }

  @Override
  public ElementKind kind() {
    return ElementKind.PRIMITIVE_TYPE;
  }

  @Override
  public String label() {
    return name;
  }
}
