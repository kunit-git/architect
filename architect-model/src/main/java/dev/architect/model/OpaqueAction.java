package dev.architect.model;

import java.util.*;

/**
 * An action whose behavior is given by its name and documentation. {@code partitionId} is the
 * (legacy) partition it is drawn in, or null; {@code responsibleId} is the object, class, component
 * or actor that executes it (the lane it is drawn in on activity diagrams), or null.
 */
public record OpaqueAction(
    UUID id,
    UUID ownerId,
    String name,
    UUID partitionId,
    UUID responsibleId,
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
    var out = new ArrayList<Reference>();
    if (partitionId != null) out.add(new Reference("partitionId", partitionId));
    if (responsibleId != null) out.add(new Reference("responsibleId", responsibleId));
    return List.copyOf(out);
  }
}
