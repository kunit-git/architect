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

  /**
   * The object, class, component or actor responsible for executing an activity node (the lane it
   * is drawn in), or null (also for other kinds).
   */
  public static UUID responsible(Element node) {
    return switch (node) {
      case OpaqueAction a -> a.responsibleId();
      case CallBehaviorAction a -> a.responsibleId();
      case CallOperationAction a -> a.responsibleId();
      case ControlNode c -> c.responsibleId();
      case ObjectNode o -> o.responsibleId();
      default -> null;
    };
  }

  /**
   * The classifiers whose functions an action in the lane of {@code responsibleId} may call: a
   * class or component, every classifier it specializes and every component it owns (its parts); an
   * object's classifier likewise. Empty for an actor, an unclassified object or a missing element.
   */
  public static Set<UUID> performers(ComponentRules.Lookup model, UUID responsibleId) {
    var start = model.element(responsibleId).orElse(null);
    if (start instanceof InstanceSpecification i)
      start = i.classifierId() == null ? null : model.element(i.classifierId()).orElse(null);
    var out = new LinkedHashSet<UUID>();
    if (!(start instanceof UmlClass || start instanceof UmlComponent)) return out;
    var queue = new ArrayDeque<UUID>(List.of(start.id()));
    while (!queue.isEmpty()) {
      var next = queue.poll();
      for (var id : ComponentRules.generalsAndSelf(model, next))
        if (out.add(id))
          for (var child : model.children(id))
            if (child instanceof UmlComponent) queue.add(child.id());
    }
    return out;
  }

  /**
   * True when an action calls a function of one of {@code performers}: a call operation action
   * calling an operation they own, inherit or provide through an interface, or a call behavior
   * action calling an activity owned by one of them, directly or through its use cases or
   * activities. Opaque actions call no function.
   */
  public static boolean callsFunctionOf(
      ComponentRules.Lookup model, Element action, Set<UUID> performers) {
    return switch (action) {
      case CallOperationAction a -> {
        var operation =
            a.operationId() == null ? null : model.element(a.operationId()).orElse(null);
        if (operation == null) yield false;
        var owner = operation.ownerId();
        if (performers.contains(owner)) yield true;
        for (var performer : performers)
          for (var provided : ComponentRules.interfaces(model, performer).provided())
            if (ComponentRules.generalsAndSelf(model, provided).contains(owner)) yield true;
        yield false;
      }
      case CallBehaviorAction a -> {
        var seen = new HashSet<UUID>();
        for (var id = a.behaviorId(); id != null && seen.add(id); ) {
          if (performers.contains(id)) yield true;
          id = model.element(id).map(Element::ownerId).orElse(null);
        }
        yield false;
      }
      default -> false;
    };
  }

  /**
   * The flows from the activity nodes and activities {@code ownerId} owns (an activity, or any
   * element that holds activity content outside an activity), each owned by its source (ADR 0009),
   * sorted by ID.
   */
  public static List<ActivityEdge> flows(ComponentRules.Lookup model, UUID ownerId) {
    var out = new ArrayList<ActivityEdge>();
    for (var node : model.children(ownerId))
      if (UmlRules.FLOW_ENDS.contains(node.kind()))
        for (var e : model.children(node.id())) if (e instanceof ActivityEdge f) out.add(f);
    out.sort(Comparator.comparing(Element::id));
    return List.copyOf(out);
  }

  /** The activity {@code owner} is, when an activity node is owned by one; else null. */
  public static UUID activityOfNode(Element owner) {
    return owner instanceof UmlActivity a ? a.id() : null;
  }

  /**
   * Whether a flow may join {@code source} and {@code target}, activity nodes or activities: both
   * are owned by one activity, or neither is owned by an activity (ADR 0008 §14, ADR 0010).
   */
  public static boolean canConnect(ComponentRules.Lookup model, Element source, Element target) {
    return Objects.equals(
        activityOfNode(model.element(source.ownerId()).orElse(null)),
        activityOfNode(model.element(target.ownerId()).orElse(null)));
  }

  /** The partition an activity node is drawn in, or null (also for other kinds). */
  public static UUID partition(Element node) {
    return switch (node) {
      case OpaqueAction a -> a.partitionId();
      case CallBehaviorAction a -> a.partitionId();
      case CallOperationAction a -> a.partitionId();
      case ControlNode c -> c.partitionId();
      case ObjectNode o -> o.partitionId();
      default -> null;
    };
  }
}
