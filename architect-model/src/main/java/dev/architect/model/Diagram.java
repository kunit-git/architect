package dev.architect.model;

import java.util.UUID;

/** Diagram metadata. Views are separate records so moving one shape rewrites one file. */
public record Diagram(
    UUID id,
    UUID ownerId,
    DiagramKind kind,
    String name,
    String documentation,
    Extensions extensions) {
  public Diagram {
    Element.requireValues(id, ownerId, kind, name, documentation, extensions);
  }
}
