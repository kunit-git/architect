package dev.architect.model;

import java.util.UUID;

/**
 * A behavior specified as states and transitions between them (ADR 0008 §10). It owns its regions,
 * which own its states, pseudostates and transitions; owned by a package, or by a class, component
 * or use case whose behavior it describes.
 */
public record UmlStateMachine(
    UUID id,
    UUID ownerId,
    String name,
    Visibility visibility,
    String documentation,
    Extensions extensions)
    implements Element {
  public UmlStateMachine {
    Element.requireValues(id, ownerId, name, visibility, documentation, extensions);
  }

  @Override
  public ElementKind kind() {
    return ElementKind.STATE_MACHINE;
  }

  @Override
  public String label() {
    return name;
  }
}
