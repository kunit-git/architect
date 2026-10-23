package dev.architect.model;

import java.util.UUID;

/**
 * A behavior specified as messages exchanged between lifelines (ADR 0008 §11). It owns its
 * lifelines and, in order, its messages and combined fragments; owned by a package, or by a class,
 * component or use case whose behavior it describes.
 */
public record UmlInteraction(
    UUID id,
    UUID ownerId,
    String name,
    Visibility visibility,
    String documentation,
    Extensions extensions)
    implements Element {
  public UmlInteraction {
    Element.requireValues(id, ownerId, name, visibility, documentation, extensions);
  }

  @Override
  public ElementKind kind() {
    return ElementKind.INTERACTION;
  }

  @Override
  public String label() {
    return name;
  }
}
