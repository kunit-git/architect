package dev.architect.model;

import java.util.*;

/**
 * A communication path between two deployment targets (nodes, devices, execution environments)
 * through which they exchange signals and messages. It has no direction and no end properties;
 * {@code name} is empty when unnamed. Owned by a package or the model, as associations are.
 */
public record CommunicationPath(
    UUID id,
    UUID ownerId,
    String name,
    UUID sourceId,
    UUID targetId,
    String documentation,
    Extensions extensions)
    implements Element {
  public CommunicationPath {
    Element.requireValues(id, ownerId, name, sourceId, targetId, documentation, extensions);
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
    return List.of(new Reference("sourceId", sourceId), new Reference("targetId", targetId));
  }
}
