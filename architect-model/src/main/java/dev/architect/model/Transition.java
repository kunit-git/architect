package dev.architect.model;

import java.util.*;

/**
 * A transition of a state machine from vertex {@code sourceId} to vertex {@code targetId}, owned by
 * a region of the same state machine. {@code trigger}, {@code guard} and {@code effect} are plain
 * text, {@code ""} when absent; {@code name} is empty when unnamed.
 */
public record Transition(
    UUID id,
    UUID ownerId,
    String name,
    UUID sourceId,
    UUID targetId,
    String trigger,
    String guard,
    String effect,
    String documentation,
    Extensions extensions)
    implements Element {
  public Transition {
    Element.requireValues(
        id, ownerId, name, sourceId, targetId, trigger, guard, effect, documentation, extensions);
  }

  @Override
  public ElementKind kind() {
    return ElementKind.TRANSITION;
  }

  @Override
  public String label() {
    return name.isEmpty() ? "Transition" : name;
  }

  @Override
  public List<Reference> references() {
    return List.of(new Reference("sourceId", sourceId), new Reference("targetId", targetId));
  }
}
