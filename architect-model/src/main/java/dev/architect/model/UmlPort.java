package dev.architect.model;

import java.util.*;

public record UmlPort(
    UUID id,
    UUID ownerId,
    String name,
    Visibility visibility,
    UUID typeId,
    Multiplicity multiplicity,
    String documentation,
    Extensions extensions)
    implements Element {
  public UmlPort {
    Element.requireValues(id, ownerId, name, visibility, multiplicity, documentation, extensions);
  }

  @Override
  public ElementKind kind() {
    return ElementKind.PORT;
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
