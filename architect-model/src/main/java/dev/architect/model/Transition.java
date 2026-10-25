package dev.architect.model;

import java.util.*;

/**
 * A transition of a state machine from the owning vertex (its source) to vertex {@code targetId} of
 * the same state machine; its region is derived ({@link StateMachines#transitionOwner}). {@code
 * trigger}, {@code guard} and {@code effect} are plain text, {@code ""} when absent; {@code name}
 * is empty when unnamed.
 */
public record Transition(
    UUID id,
    UUID ownerId,
    String name,
    UUID targetId,
    String trigger,
    String guard,
    String effect,
    String documentation,
    Extensions extensions)
    implements Element {
  public Transition {
    Element.requireValues(
        id, ownerId, name, targetId, trigger, guard, effect, documentation, extensions);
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
    return List.of(new Reference("targetId", targetId));
  }
}
