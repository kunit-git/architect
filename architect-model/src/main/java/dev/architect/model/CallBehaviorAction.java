package dev.architect.model;

import java.util.*;

/**
 * An action that invokes another activity, {@code behaviorId} (null until one is chosen, which is
 * reported). {@code partitionId} is the (legacy) partition it is drawn in, or null; {@code
 * responsibleId} is the object, class, component or actor that executes it (the lane it is drawn in
 * on activity diagrams), or null.
 */
public record CallBehaviorAction(
    UUID id,
    UUID ownerId,
    String name,
    UUID behaviorId,
    UUID partitionId,
    UUID responsibleId,
    String documentation,
    Extensions extensions)
    implements Element {
  public CallBehaviorAction {
    Element.requireValues(id, ownerId, name, documentation, extensions);
  }

  @Override
  public ElementKind kind() {
    return ElementKind.CALL_BEHAVIOR_ACTION;
  }

  @Override
  public String label() {
    return name;
  }

  @Override
  public List<Reference> references() {
    var out = new ArrayList<Reference>();
    if (behaviorId != null) out.add(new Reference("behaviorId", behaviorId));
    if (partitionId != null) out.add(new Reference("partitionId", partitionId));
    if (responsibleId != null) out.add(new Reference("responsibleId", responsibleId));
    return List.copyOf(out);
  }
}
