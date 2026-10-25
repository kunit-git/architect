package dev.architect.model;

import java.util.*;

/**
 * A participant of an interaction, optionally typed by the classifier it is an instance of ({@code
 * typeId}, null when untyped) and optionally representing an object ({@code instanceId}, ADR 0008
 * §13), whose name and classifier it then shows unless it has its own. {@code name} is empty when
 * unnamed (an anonymous {@code :Type}).
 */
public record Lifeline(
    UUID id,
    UUID ownerId,
    String name,
    UUID typeId,
    UUID instanceId,
    String documentation,
    Extensions extensions)
    implements Element {
  public Lifeline {
    Element.requireValues(id, ownerId, name, documentation, extensions);
  }

  @Override
  public ElementKind kind() {
    return ElementKind.LIFELINE;
  }

  @Override
  public String label() {
    return name.isEmpty() ? "Lifeline" : name;
  }

  @Override
  public List<Reference> references() {
    var out = new ArrayList<Reference>();
    if (typeId != null) out.add(new Reference("typeId", typeId));
    if (instanceId != null) out.add(new Reference("instanceId", instanceId));
    return List.copyOf(out);
  }
}
