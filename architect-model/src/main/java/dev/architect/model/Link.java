package dev.architect.model;

import java.util.*;

/**
 * A link from the owning object (its source) to object {@code targetId}: an instance of association
 * {@code associationId} (null when unspecified), whose end 0 the source and end 1 the target play.
 * {@code name} is empty when unnamed (ADR 0008 §13).
 */
public record Link(
    UUID id,
    UUID ownerId,
    String name,
    UUID associationId,
    UUID targetId,
    String documentation,
    Extensions extensions)
    implements Element {
  public Link {
    Element.requireValues(id, ownerId, name, targetId, documentation, extensions);
  }

  @Override
  public ElementKind kind() {
    return ElementKind.LINK;
  }

  @Override
  public String label() {
    return name.isEmpty() ? "Link" : name;
  }

  @Override
  public List<Reference> references() {
    var out = new ArrayList<Reference>();
    if (associationId != null) out.add(new Reference("associationId", associationId));
    out.add(new Reference("targetId", targetId));
    return List.copyOf(out);
  }
}
