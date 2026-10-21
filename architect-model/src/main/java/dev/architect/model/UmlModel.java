package dev.architect.model;

import java.util.UUID;

/** Containment root; its ID is the model ID recorded in the manifest. */
public record UmlModel(UUID id, String name, String documentation, Extensions extensions)
    implements Element {
  public UmlModel {
    Element.requireValues(id, name, documentation, extensions);
  }

  @Override
  public ElementKind kind() {
    return ElementKind.MODEL;
  }

  @Override
  public UUID ownerId() {
    return null;
  }

  @Override
  public String label() {
    return name;
  }
}
