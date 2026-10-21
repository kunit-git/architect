package dev.architect.model;

import java.util.*;

public record UmlParameter(
    UUID id,
    UUID ownerId,
    OrderKey order,
    String name,
    ParameterDirection direction,
    UUID typeId,
    Multiplicity multiplicity,
    String documentation,
    Extensions extensions)
    implements Element, Element.Ordered {
  public UmlParameter {
    Element.requireValues(id, ownerId, order, name, direction, multiplicity, documentation);
    Objects.requireNonNull(extensions);
  }

  @Override
  public ElementKind kind() {
    return ElementKind.PARAMETER;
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
