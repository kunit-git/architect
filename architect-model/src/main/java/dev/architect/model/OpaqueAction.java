package dev.architect.model;

import java.util.*;

/**
 * An action of an activity whose behavior is given by its name and documentation. {@code
 * partitionId} is the partition it is drawn in, or null.
 */
public record OpaqueAction(
    UUID id,
    UUID ownerId,
    String name,
    UUID partitionId,
    String documentation,
    Extensions extensions)
    implements Element {
  public OpaqueAction {
    Element.requireValues(id, ownerId, name, documentation, extensions);
  }

  @Override
  public ElementKind kind() {
    return ElementKind.OPAQUE_ACTION;
  }

  @Override
  public String label() {
    return name;
  }

  @Override
  public List<Reference> references() {
    return partitionId == null ? List.of() : List.of(new Reference("partitionId", partitionId));
  }
}
