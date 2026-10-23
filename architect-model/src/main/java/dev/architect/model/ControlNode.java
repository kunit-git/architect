package dev.architect.model;

import java.util.*;

/**
 * A control node of an activity: initial, activity final, flow final, decision, merge, fork or join
 * node. The seven kinds share one record because they have the same fields; {@code kind} is one of
 * {@link UmlRules#CONTROL_NODES}. {@code name} is empty when unnamed; {@code partitionId} is the
 * partition it is drawn in, or null.
 */
public record ControlNode(
    UUID id,
    ElementKind kind,
    UUID ownerId,
    String name,
    UUID partitionId,
    String documentation,
    Extensions extensions)
    implements Element {
  public ControlNode {
    Element.requireValues(id, kind, ownerId, name, documentation, extensions);
    if (!UmlRules.CONTROL_NODES.contains(kind))
      throw new IllegalArgumentException(kind.jsonName() + " is not a control node kind");
  }

  @Override
  public String label() {
    return name.isEmpty() ? defaultLabel(kind) : name;
  }

  /** "Initial node", "Decision node", …: the label of an unnamed control node. */
  public static String defaultLabel(ElementKind kind) {
    return switch (kind) {
      case INITIAL_NODE -> "Initial node";
      case ACTIVITY_FINAL_NODE -> "Activity final node";
      case FLOW_FINAL_NODE -> "Flow final node";
      case DECISION_NODE -> "Decision node";
      case MERGE_NODE -> "Merge node";
      case FORK_NODE -> "Fork node";
      case JOIN_NODE -> "Join node";
      default -> throw new IllegalArgumentException(kind.jsonName() + " is not a control node");
    };
  }

  @Override
  public List<Reference> references() {
    return partitionId == null ? List.of() : List.of(new Reference("partitionId", partitionId));
  }
}
