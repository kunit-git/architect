package dev.architect.model;

import java.util.*;

public record UmlAttribute(
    UUID id,
    UUID ownerId,
    OrderKey order,
    String name,
    Visibility visibility,
    UUID typeId,
    Multiplicity multiplicity,
    boolean isStatic,
    String defaultValue,
    String documentation,
    Extensions extensions)
    implements Element, Element.Ordered {
  public UmlAttribute {
    Element.requireValues(id, ownerId, order, name, visibility, multiplicity, documentation);
    Objects.requireNonNull(extensions);
  }

  @Override
  public ElementKind kind() {
    return ElementKind.ATTRIBUTE;
  }

  @Override
  public String label() {
    return name;
  }

  @Override
  public List<Reference> references() {
    return typeId == null ? List.of() : List.of(new Reference("typeId", typeId));
  }
}
