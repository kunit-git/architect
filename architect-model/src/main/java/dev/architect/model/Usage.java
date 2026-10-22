package dev.architect.model;

import java.util.*;

/**
 * A «use» dependency on an interface: the owning class or component requires {@code supplierId}.
 * Owned by its client, as an {@link InterfaceRealization} is owned by the implementer.
 */
public record Usage(
    UUID id, UUID ownerId, UUID supplierId, String documentation, Extensions extensions)
    implements Element {
  public Usage {
    Element.requireValues(id, ownerId, supplierId, documentation, extensions);
  }

  @Override
  public ElementKind kind() {
    return ElementKind.USAGE;
  }

  @Override
  public String label() {
    return "Usage";
  }

  @Override
  public List<Reference> references() {
    return List.of(new Reference("supplierId", supplierId));
  }
}
