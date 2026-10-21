package dev.architect.model;

import java.util.UUID;

public record UmlComponent(
    UUID id,
    UUID ownerId,
    String name,
    Visibility visibility,
    boolean isAbstract,
    String documentation,
    Extensions extensions)
    implements Element {
  public UmlComponent {
    Element.requireValues(id, ownerId, name, visibility, documentation, extensions);
  }

  @Override
  public ElementKind kind() {
    return ElementKind.COMPONENT;
  }

  @Override
  public String label() {
    return name;
  }
}
