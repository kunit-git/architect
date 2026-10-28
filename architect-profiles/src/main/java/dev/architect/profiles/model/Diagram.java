package dev.architect.profiles.model;

import dev.architect.model.Extensions;
import dev.architect.profiles.DiagramTypeId;
import java.util.Objects;
import java.util.UUID;

/** Diagram metadata typed by a qualified diagram type (ADR 0011 §8). Views are separate records. */
public record Diagram(
    UUID id, UUID ownerId, DiagramTypeId type, String name, Extensions extensions) {
  public Diagram {
    Objects.requireNonNull(id);
    Objects.requireNonNull(ownerId);
    Objects.requireNonNull(type);
    Objects.requireNonNull(name);
    extensions = extensions == null ? Extensions.NONE : extensions;
  }

  public Diagram withName(String newName) {
    return new Diagram(id, ownerId, type, newName, extensions);
  }

  public Diagram withOwner(UUID newOwner) {
    return new Diagram(id, newOwner, type, name, extensions);
  }
}
