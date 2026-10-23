package dev.architect.model;

import java.util.UUID;

/**
 * A transient vertex of a region: initial, history, join, fork, junction, choice or terminate
 * pseudostate ({@code pseudostateKind}). {@code name} is empty when unnamed.
 */
public record Pseudostate(
    UUID id,
    UUID ownerId,
    String name,
    PseudostateKind pseudostateKind,
    String documentation,
    Extensions extensions)
    implements Element {
  public Pseudostate {
    Element.requireValues(id, ownerId, name, pseudostateKind, documentation, extensions);
  }

  @Override
  public ElementKind kind() {
    return ElementKind.PSEUDOSTATE;
  }

  @Override
  public String label() {
    return name.isEmpty() ? pseudostateKind.label() : name;
  }
}
