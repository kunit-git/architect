package dev.architect.model;

import java.util.*;

/**
 * Derived state machine information shared by validation, the desktop and agents (ADR 0008 §10).
 */
public final class StateMachines {
  private StateMachines() {}

  /**
   * The state machine a region, vertex or transition belongs to: its owner chain through regions
   * and composite states. Empty when the chain does not end at a state machine (a missing owner, a
   * wrong kind or a cycle).
   */
  public static Optional<UUID> machineOf(ComponentRules.Lookup model, UUID elementId) {
    var seen = new HashSet<UUID>();
    var current = model.element(elementId).orElse(null);
    while (current != null
        && !(current instanceof UmlStateMachine)
        && isMachineContent(current.kind())
        && seen.add(current.id())) current = model.element(current.ownerId()).orElse(null);
    return current instanceof UmlStateMachine m ? Optional.of(m.id()) : Optional.empty();
  }

  /** Regions, states, final states, pseudostates and transitions: content of a state machine. */
  public static boolean isMachineContent(ElementKind kind) {
    return kind == ElementKind.REGION
        || kind == ElementKind.TRANSITION
        || UmlRules.VERTICES.contains(kind);
  }

  /** The regions owned by a state machine or state, in tree order; empty for a simple state. */
  public static List<Region> regions(ComponentRules.Lookup model, UUID ownerId) {
    return model.children(ownerId).stream()
        .filter(Region.class::isInstance)
        .map(Region.class::cast)
        .sorted(ModelSnapshot.TREE_ORDER)
        .toList();
  }

  /**
   * The region a transition from {@code source} to {@code target} belongs to (where UML owns it;
   * the native format owns it by its source, ADR 0009): the innermost region that contains both
   * vertices (directly or through composite states), else the source's region when both are in the
   * same state machine (orthogonal regions). Empty if either is not a vertex or they are in
   * different state machines.
   */
  public static Optional<UUID> transitionOwner(
      ComponentRules.Lookup model, UUID source, UUID target) {
    var s = model.element(source).orElse(null);
    var t = model.element(target).orElse(null);
    if (s == null || t == null) return Optional.empty();
    if (!UmlRules.VERTICES.contains(s.kind()) || !UmlRules.VERTICES.contains(t.kind()))
      return Optional.empty();
    var machine = machineOf(model, source);
    if (machine.isEmpty() || !machine.equals(machineOf(model, target))) return Optional.empty();
    var sourceRegions = enclosingRegions(model, s);
    for (var region : enclosingRegions(model, t))
      if (sourceRegions.contains(region)) return Optional.of(region);
    return Optional.of(s.ownerId());
  }

  /**
   * The transitions that belong to {@code regionId} ({@link #transitionOwner}): each is owned by
   * its source vertex (ADR 0009), which is in this region or nested in it. Sorted by ID.
   */
  public static List<Transition> transitions(ComponentRules.Lookup model, UUID regionId) {
    var out = new ArrayList<Transition>();
    var pending = new ArrayDeque<UUID>(List.of(regionId));
    var seen = new HashSet<UUID>();
    while (!pending.isEmpty()) {
      var id = pending.pop();
      if (!seen.add(id)) continue;
      for (var child : model.children(id)) {
        if (child instanceof Transition t
            && transitionOwner(model, t.ownerId(), t.targetId())
                .map(regionId::equals)
                .orElse(false)) out.add(t);
        else if (child instanceof Region || UmlRules.VERTICES.contains(child.kind()))
          pending.push(child.id());
      }
    }
    out.sort(Comparator.comparing(Element::id));
    return List.copyOf(out);
  }

  /** The regions enclosing a vertex, innermost first. */
  private static List<UUID> enclosingRegions(ComponentRules.Lookup model, Element vertex) {
    var out = new ArrayList<UUID>();
    var current = model.element(vertex.ownerId()).orElse(null);
    while (current != null && !out.contains(current.id())) {
      if (current instanceof Region r) out.add(r.id());
      else if (!(current instanceof UmlState)) break;
      current = model.element(current.ownerId()).orElse(null);
    }
    return out;
  }
}
