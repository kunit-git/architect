package dev.architect.model;

import java.util.*;

/**
 * Binary association owned by the type of its end 0 (its source); its two ends are an ordered pair.
 */
public record Association(
    UUID id,
    UUID ownerId,
    String name,
    List<AssociationEnd> ends,
    String documentation,
    Extensions extensions)
    implements Element {
  public Association {
    Element.requireValues(id, ownerId, name, documentation, extensions);
    ends = List.copyOf(ends);
    if (ends.size() != 2) throw new IllegalArgumentException("An association has two ends");
  }

  @Override
  public ElementKind kind() {
    return ElementKind.ASSOCIATION;
  }

  @Override
  public String label() {
    return name.isEmpty() ? "Association" : name;
  }

  @Override
  public List<Reference> references() {
    return List.of(
        new Reference("ends[0].typeId", ends.get(0).typeId()),
        new Reference("ends[1].typeId", ends.get(1).typeId()));
  }
}
