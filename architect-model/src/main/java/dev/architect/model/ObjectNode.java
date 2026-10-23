package dev.architect.model;

import java.util.*;

/**
 * An object node of an activity, holding object tokens: a central buffer node or a data store node
 * ({@code kind} is one of {@link UmlRules#OBJECT_NODES}). {@code typeId} is the type of its
 * objects, or null; {@code partitionId} is the partition it is drawn in, or null.
 */
public record ObjectNode(
    UUID id,
    ElementKind kind,
    UUID ownerId,
    String name,
    UUID typeId,
    UUID partitionId,
    String documentation,
    Extensions extensions)
    implements Element {
  public ObjectNode {
    Element.requireValues(id, kind, ownerId, name, documentation, extensions);
    if (!UmlRules.OBJECT_NODES.contains(kind))
      throw new IllegalArgumentException(kind.jsonName() + " is not an object node kind");
  }

  @Override
  public String label() {
    return name;
  }

  @Override
  public List<Reference> references() {
    var out = new ArrayList<Reference>();
    if (typeId != null) out.add(new Reference("typeId", typeId));
    if (partitionId != null) out.add(new Reference("partitionId", partitionId));
    return List.copyOf(out);
  }
}
