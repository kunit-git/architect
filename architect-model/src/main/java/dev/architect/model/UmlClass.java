package dev.architect.model;

import java.util.UUID;

public record UmlClass(
    UUID id,
    UUID ownerId,
    String name,
    Visibility visibility,
    boolean isAbstract,
    String documentation,
    Extensions extensions)
    implements Element {
  public UmlClass {
    Element.requireValues(id, ownerId, name, visibility, documentation, extensions);
  }

  @Override
  public ElementKind kind() {
    return ElementKind.CLASS;
  }

  @Override
  public String label() {
    return name;
  }
}
