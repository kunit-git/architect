package dev.architect.model;

import java.util.UUID;

/** A computational resource artifacts may be deployed to; it may nest other nodes. */
public record UmlNode(
    UUID id,
    UUID ownerId,
    String name,
    Visibility visibility,
    boolean isAbstract,
    String documentation,
    Extensions extensions)
    implements Element {
  public UmlNode {
    Element.requireValues(id, ownerId, name, visibility, documentation, extensions);
  }

  @Override
  public ElementKind kind() {
    return ElementKind.NODE;
  }

  @Override
  public String label() {
    return name;
  }
}
