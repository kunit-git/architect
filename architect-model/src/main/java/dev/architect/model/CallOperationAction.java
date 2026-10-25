package dev.architect.model;

import java.util.*;

/**
 * An action that calls an operation of a class, interface or data type, {@code operationId} (null
 * until one is chosen, which is reported). {@code partitionId} is the (legacy) partition it is
 * drawn in, or null (ADR 0008 §12); {@code responsibleId} is the object, class, component or actor
 * that executes it (the lane it is drawn in on activity diagrams), or null.
 */
public record CallOperationAction(
    UUID id,
    UUID ownerId,
    String name,
    UUID operationId,
    UUID partitionId,
    UUID responsibleId,
    String documentation,
    Extensions extensions)
    implements Element {
  public CallOperationAction {
    Element.requireValues(id, ownerId, name, documentation, extensions);
  }

  @Override
  public ElementKind kind() {
    return ElementKind.CALL_OPERATION_ACTION;
  }

  @Override
  public String label() {
    return name;
  }

  @Override
  public List<Reference> references() {
    var out = new ArrayList<Reference>();
    if (operationId != null) out.add(new Reference("operationId", operationId));
    if (partitionId != null) out.add(new Reference("partitionId", partitionId));
    if (responsibleId != null) out.add(new Reference("responsibleId", responsibleId));
    return List.copyOf(out);
  }
}
