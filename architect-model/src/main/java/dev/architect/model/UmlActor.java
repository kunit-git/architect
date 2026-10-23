package dev.architect.model;

import java.util.UUID;

/** A role played by a user or another system that interacts with use cases. */
public record UmlActor(
    UUID id,
    UUID ownerId,
    String name,
    Visibility visibility,
    boolean isAbstract,
    String documentation,
    Extensions extensions)
    implements Element {
  public UmlActor {
    Element.requireValues(id, ownerId, name, visibility, documentation, extensions);
  }

  @Override
  public ElementKind kind() {
    return ElementKind.ACTOR;
  }

  @Override
  public String label() {
    return name;
  }
}
