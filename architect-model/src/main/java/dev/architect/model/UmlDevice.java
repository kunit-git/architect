package dev.architect.model;

import java.util.UUID;

/** «device»: a physical computational resource, a node with processing capability. */
public record UmlDevice(
    UUID id,
    UUID ownerId,
    String name,
    Visibility visibility,
    boolean isAbstract,
    String documentation,
    Extensions extensions)
    implements Element {
  public UmlDevice {
    Element.requireValues(id, ownerId, name, visibility, documentation, extensions);
  }

  @Override
  public ElementKind kind() {
    return ElementKind.DEVICE;
  }

  @Override
  public String label() {
    return name;
  }
}
