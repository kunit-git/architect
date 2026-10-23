package dev.architect.model;

import java.util.UUID;

/**
 * A swimlane of an activity: owned by the activity or by an enclosing partition (a subpartition).
 * Nodes name the partition they are in ({@code partitionId}); the partition does not own them.
 */
public record ActivityPartition(
    UUID id, UUID ownerId, String name, String documentation, Extensions extensions)
    implements Element {
  public ActivityPartition {
    Element.requireValues(id, ownerId, name, documentation, extensions);
  }

  @Override
  public ElementKind kind() {
    return ElementKind.ACTIVITY_PARTITION;
  }

  @Override
  public String label() {
    return name;
  }
}
