package dev.architect.model;

import java.util.UUID;

/**
 * A behavior specified as a graph of actions, control nodes and object nodes connected by flows
 * (ADR 0008 §9). It owns its nodes, flows and partitions; owned by a package, or by a class,
 * component or use case whose behavior it describes.
 */
public record UmlActivity(
    UUID id,
    UUID ownerId,
    String name,
    Visibility visibility,
    String documentation,
    Extensions extensions)
    implements Element {
  public UmlActivity {
    Element.requireValues(id, ownerId, name, visibility, documentation, extensions);
  }

  @Override
  public ElementKind kind() {
    return ElementKind.ACTIVITY;
  }

  @Override
  public String label() {
    return name;
  }
}
