package dev.architect.model;

import java.util.*;

/** Owned by the implementing classifier; {@code contractId} is the realized interface. */
public record InterfaceRealization(
    UUID id, UUID ownerId, UUID contractId, String documentation, Extensions extensions)
    implements Element {
  public InterfaceRealization {
    Element.requireValues(id, ownerId, contractId, documentation, extensions);
  }

  @Override
  public ElementKind kind() {
    return ElementKind.INTERFACE_REALIZATION;
  }

  @Override
  public String label() {
    return "InterfaceRealization";
  }

  @Override
  public List<Reference> references() {
    return List.of(new Reference("contractId", contractId));
  }
}
