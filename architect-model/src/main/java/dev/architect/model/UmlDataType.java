package dev.architect.model;

import java.util.UUID;

/**
 * A type whose instances are identified only by their value, such as Money or Address. It may own
 * attributes and operations and type attributes, operation results and parameters (ADR 0008 §12).
 */
public record UmlDataType(
    UUID id,
    UUID ownerId,
    String name,
    Visibility visibility,
    String documentation,
    Extensions extensions)
    implements Element {
  public UmlDataType {
    Element.requireValues(id, ownerId, name, visibility, documentation, extensions);
  }

  @Override
  public ElementKind kind() {
    return ElementKind.DATA_TYPE;
  }

  @Override
  public String label() {
    return name;
  }
}
