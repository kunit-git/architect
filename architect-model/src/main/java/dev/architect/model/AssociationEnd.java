package dev.architect.model;

import java.util.UUID;

public record AssociationEnd(
    UUID id,
    UUID typeId,
    String name,
    Multiplicity multiplicity,
    Aggregation aggregation,
    boolean navigable) {
  public AssociationEnd {
    Element.requireValues(id, typeId, name, multiplicity, aggregation);
  }
}
