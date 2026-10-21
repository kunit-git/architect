package dev.architect.model;

import java.util.Objects;
import java.util.UUID;

/** Phase 0 fixture record, not the version 1 UML metamodel. */
public record SampleElement(UUID id, UUID ownerId, Kind kind, String name) {
  public enum Kind {
    PACKAGE,
    CLASS,
    INTERFACE,
    COMPONENT,
    PORT
  }

  public SampleElement {
    Objects.requireNonNull(id);
    Objects.requireNonNull(kind);
    Objects.requireNonNull(name);
    if (name.isBlank()) throw new IllegalArgumentException("Name must not be blank");
  }

  public SampleElement renamed(String value) {
    return new SampleElement(id, ownerId, kind, value);
  }

  @Override
  public String toString() {
    return name;
  }
}
