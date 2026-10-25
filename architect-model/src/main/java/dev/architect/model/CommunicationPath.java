package dev.architect.model;

import java.util.*;

/**
 * A communication path between two deployment targets (nodes, devices, execution environments)
 * through which they exchange signals and messages: the owning one (its source) and {@code
 * targetId}. It has no direction and no end properties; {@code name} is empty when unnamed.
 */
public record CommunicationPath(
    UUID id, UUID ownerId, String name, UUID targetId, String documentation, Extensions extensions)
    implements Element {
  public CommunicationPath {
    Element.requireValues(id, ownerId, name, targetId, documentation, extensions);
  }

  @Override
  public ElementKind kind() {
    return ElementKind.COMMUNICATION_PATH;
  }

  @Override
  public String label() {
    return name.isEmpty() ? "Communication path" : name;
  }

  @Override
  public List<Reference> references() {
    return List.of(new Reference("targetId", targetId));
  }
}
