package dev.architect.model;

import java.util.*;

/** Derived activity information shared by validation, the desktop and agents (ADR 0008 §9). */
public final class Activities {
  private Activities() {}

  /**
   * The activity a partition belongs to: its owner, through enclosing partitions. Empty when the
   * chain does not end at an activity (a missing owner, a wrong kind or a cycle).
   */
  public static Optional<UUID> activityOf(ComponentRules.Lookup model, UUID partitionId) {
    var seen = new HashSet<UUID>();
    var current = model.element(partitionId).orElse(null);
    while (current instanceof ActivityPartition p && seen.add(p.id()))
      current = model.element(p.ownerId()).orElse(null);
    return current instanceof UmlActivity a ? Optional.of(a.id()) : Optional.empty();
  }

  /** The partition an activity node is drawn in, or null (also for other kinds). */
  public static UUID partition(Element node) {
    return switch (node) {
      case OpaqueAction a -> a.partitionId();
      case CallBehaviorAction a -> a.partitionId();
      case ControlNode c -> c.partitionId();
      case ObjectNode o -> o.partitionId();
      default -> null;
    };
  }
}
