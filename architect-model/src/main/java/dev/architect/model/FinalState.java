package dev.architect.model;

import java.util.UUID;

/** The final state of a region; its enclosing region is completed. {@code name} may be empty. */
public record FinalState(
    UUID id, UUID ownerId, String name, String documentation, Extensions extensions)
    implements Element {
  public FinalState {
    Element.requireValues(id, ownerId, name, documentation, extensions);
  }

  @Override
  public ElementKind kind() {
    return ElementKind.FINAL_STATE;
  }

  @Override
  public String label() {
    return name.isEmpty() ? "Final state" : name;
  }
}
