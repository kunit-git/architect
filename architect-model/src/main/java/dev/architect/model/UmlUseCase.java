package dev.architect.model;

import java.util.UUID;

/**
 * A behavior its subject offers to actors. A use case owned by a class or component has that
 * classifier as its subject (ADR 0008); one owned by a package or the model has none.
 */
public record UmlUseCase(
    UUID id,
    UUID ownerId,
    String name,
    Visibility visibility,
    boolean isAbstract,
    String documentation,
    Extensions extensions)
    implements Element {
  public UmlUseCase {
    Element.requireValues(id, ownerId, name, visibility, documentation, extensions);
  }

  @Override
  public ElementKind kind() {
    return ElementKind.USE_CASE;
  }

  @Override
  public String label() {
    return name;
  }
}
