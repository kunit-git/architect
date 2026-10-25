package dev.architect.model;

import java.util.*;

/**
 * A control flow or object flow ({@code kind} is {@link ElementKind#CONTROL_FLOW} or {@link
 * ElementKind#OBJECT_FLOW}) from the owning activity node or activity (its source) to {@code
 * targetId}, a node or activity of the same activity ({@link Activities#canConnect}). {@code name}
 * is empty when unnamed; {@code guard} is {@code ""} when the flow has none.
 */
public record ActivityEdge(
    UUID id,
    ElementKind kind,
    UUID ownerId,
    String name,
    UUID targetId,
    String guard,
    String documentation,
    Extensions extensions)
    implements Element {
  public ActivityEdge {
    Element.requireValues(id, kind, ownerId, name, targetId, guard, documentation, extensions);
    if (kind != ElementKind.CONTROL_FLOW && kind != ElementKind.OBJECT_FLOW)
      throw new IllegalArgumentException(kind.jsonName() + " is not an activity edge kind");
  }

  @Override
  public String label() {
    if (!name.isEmpty()) return name;
    return kind == ElementKind.CONTROL_FLOW ? "Control flow" : "Object flow";
  }

  @Override
  public List<Reference> references() {
    return List.of(new Reference("targetId", targetId));
  }
}
