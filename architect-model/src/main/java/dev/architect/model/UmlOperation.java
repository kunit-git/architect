package dev.architect.model;

import java.util.*;

public record UmlOperation(
    UUID id,
    UUID ownerId,
    OrderKey order,
    String name,
    Visibility visibility,
    UUID returnTypeId,
    boolean isAbstract,
    boolean isStatic,
    String documentation,
    Extensions extensions)
    implements Element, Element.Ordered {
  public UmlOperation {
    Element.requireValues(id, ownerId, order, name, visibility, documentation, extensions);
  }

  @Override
  public ElementKind kind() {
    return ElementKind.OPERATION;
  }

  @Override
  public String label() {
    return name;
  }

  @Override
  public List<Reference> references() {
    return returnTypeId == null ? List.of() : List.of(new Reference("returnTypeId", returnTypeId));
  }
}
