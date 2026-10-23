package dev.architect.model;

import java.util.UUID;

/**
 * A state of a region; composite when it owns regions. {@code entry}, {@code doActivity} and {@code
 * exit} describe its behaviors as plain text, {@code ""} when it has none.
 */
public record UmlState(
    UUID id,
    UUID ownerId,
    String name,
    String entry,
    String doActivity,
    String exit,
    String documentation,
    Extensions extensions)
    implements Element {
  public UmlState {
    Element.requireValues(id, ownerId, name, entry, doActivity, exit, documentation, extensions);
  }

  @Override
  public ElementKind kind() {
    return ElementKind.STATE;
  }

  @Override
  public String label() {
    return name;
  }
}
