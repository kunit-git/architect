package dev.architect.profile.uml;

import static dev.architect.profile.uml.Uml.*;

import dev.architect.model.generic.Item;
import java.util.*;

/**
 * The queries of UML state machines (clause 14) on generic items. A transition is owned by its
 * source vertex (UB-R6), so a vertex's outgoing transitions are its transition children and a
 * region's transitions, a transition's container and a vertex's incoming transitions are derived.
 * Connection points are pseudostates owned by a state machine or a state; a final state is a state.
 */
public final class UmlStateMachines {
  private final Uml uml;

  private UmlStateMachines(Uml uml) {
    this.uml = uml;
  }

  public static UmlStateMachines of(Uml uml) {
    return new UmlStateMachines(uml);
  }

  /** True for the regions, vertices and transitions of state machines. */
  public boolean isPart(Item element) {
    return uml.is(element, "Region") || uml.is(element, "Vertex") || uml.is(element, "Transition");
  }

  /** {@code containingStateMachine()} of a region, vertex or transition; null outside one. */
  public Item containingStateMachine(Item element) {
    return element == null ? null : uml.machineOf(element.id()).flatMap(uml::item).orElse(null);
  }

  /** {@code Region::belongsToPSM()}: the containing state machine is a protocol state machine. */
  public boolean belongsToPSM(Item region) {
    return uml.is(containingStateMachine(region), "ProtocolStateMachine");
  }

  /** {@code Vertex::container}: the region owning the vertex; null for a connection point. */
  public Item container(Item vertex) {
    var owner = uml.owner(vertex);
    return uml.is(owner, "Region") ? owner : null;
  }

  /**
   * {@code Transition::container}: the innermost region enclosing source and target (UML owns the
   * transition there), else the source's region.
   */
  public Item transitionContainer(Item transition) {
    var source = uml.owner(transition);
    var target = ref(transition, "target");
    if (source == null || target == null) return null;
    var owner = uml.transitionOwner(source.id(), target).flatMap(uml::item).orElse(null);
    if (uml.is(owner, "Region")) return owner;
    return container(source);
  }

  /** {@code Region::transition}: the transitions whose container is the region, in ID order. */
  public List<UUID> transitions(Item region) {
    var out = new ArrayList<UUID>();
    collectTransitions(region, region, out, new HashSet<>());
    out.sort(null);
    return out;
  }

  private void collectTransitions(Item region, Item from, List<UUID> out, Set<UUID> seen) {
    for (var child : uml.model.children(from.id())) {
      if (!seen.add(child.id())) continue;
      if (uml.is(child, "Transition")) {
        var container = transitionContainer(child);
        if (container != null && container.id().equals(region.id())) out.add(child.id());
      } else if (uml.is(child, "Vertex") || uml.is(child, "Region"))
        collectTransitions(region, child, out, seen);
    }
  }

  /** {@code Vertex::outgoing}: the transitions leaving the vertex, in ID order. */
  public List<Item> outgoing(Item vertex) {
    return uml.children(vertex.id(), "Transition");
  }

  /** {@code Vertex::incoming}: the transitions entering the vertex, in ID order. */
  public List<Item> incoming(Item vertex) {
    return uml.referrers(vertex.id(), "target").stream()
        .filter(t -> uml.is(t, "Transition"))
        .sorted(Comparator.comparing(Item::id))
        .toList();
  }

  // ---------------------------------------------------------------- states

  public boolean isComposite(Item state) {
    return !uml.parts(state, "regions").isEmpty();
  }

  public boolean isOrthogonal(Item state) {
    return uml.parts(state, "regions").size() > 1;
  }

  public boolean isSubmachineState(Item state) {
    return ref(state, "submachine") != null;
  }

  public boolean isSimple(Item state) {
    return !isComposite(state) && !isSubmachineState(state);
  }

  /** {@code StateMachine::submachineState}: the states whose submachine is the machine. */
  public List<UUID> submachineStates(UUID machine) {
    return uml.referrers(machine, "submachine").stream()
        .filter(s -> uml.is(s, "State"))
        .map(Item::id)
        .sorted()
        .toList();
  }

  /** {@code Vertex::isContainedInState(s)}: the vertex is nested, at any depth, in state s. */
  public boolean isContainedInState(Item vertex, Item state) {
    if (!isComposite(state)) return false;
    var seen = new HashSet<UUID>();
    for (var region = container(vertex);
        region != null && seen.add(region.id());
        region = container(uml.owner(region))) {
      var owner = uml.owner(region);
      if (!uml.is(owner, "State")) return false;
      if (owner.id().equals(state.id())) return true;
    }
    return false;
  }

  /** {@code Vertex::isContainedInRegion(r)}: the vertex is nested, at any depth, in region r. */
  public boolean isContainedInRegion(Item vertex, Item region) {
    var seen = new HashSet<UUID>();
    for (var r = container(vertex); r != null && seen.add(r.id()); ) {
      if (r.id().equals(region.id())) return true;
      var owner = uml.owner(r);
      if (!uml.is(owner, "State")) return false;
      r = container(owner);
    }
    return false;
  }

  /** {@code StateMachine::ancestor(s1, s2)}: s2 is s1 or a state enclosing it. */
  public boolean ancestor(Item s1, Item s2) {
    if (s1.id().equals(s2.id())) return true;
    return uml.is(s2, "State") && isContainedInState(s1, s2);
  }

  /** {@code StateMachine::LCA(s1, s2)}: the innermost region enclosing both vertices, or null. */
  public Item lca(Item s1, Item s2) {
    var regions = regions(s1);
    for (var r : regions(s2)) if (regions.contains(r)) return uml.item(r).orElse(null);
    return null;
  }

  /**
   * {@code StateMachine::LCAState(v1, v2)}: the one vertex when it is a state enclosing the other,
   * else the state owning their least common region; null when that region is a machine's.
   */
  public Item lcaState(Item v1, Item v2) {
    if (uml.is(v2, "State") && ancestor(v1, v2)) return v2;
    if (uml.is(v1, "State") && ancestor(v2, v1)) return v1;
    var region = lca(v1, v2);
    var owner = region == null ? null : uml.owner(region);
    return uml.is(owner, "State") ? owner : null;
  }

  /** The regions enclosing a vertex, innermost first. */
  private List<UUID> regions(Item vertex) {
    var out = new ArrayList<UUID>();
    for (var r = container(vertex); r != null && !out.contains(r.id()); ) {
      out.add(r.id());
      var owner = uml.owner(r);
      if (!uml.is(owner, "State")) break;
      r = container(owner);
    }
    return out;
  }

  /** The states enclosing a vertex, innermost first. */
  private List<Item> enclosingStates(Item vertex) {
    var out = new ArrayList<Item>();
    for (var r : regions(vertex)) {
      var owner = uml.item(r).map(uml::owner).orElse(null);
      if (uml.is(owner, "State")) out.add(owner);
    }
    return out;
  }

  /**
   * The region of {@code state} that encloses {@code vertex}; null when the vertex is not nested in
   * the state.
   */
  private Item regionOf(Item state, Item vertex) {
    var seen = new HashSet<UUID>();
    for (var r = container(vertex); r != null && seen.add(r.id()); ) {
      var owner = uml.owner(r);
      if (!uml.is(owner, "State")) return null;
      if (owner.id().equals(state.id())) return r;
      r = container(owner);
    }
    return null;
  }

  /**
   * UML's {@code transitions_outgoing} and {@code transitions_incoming}: the vertices at the other
   * ends of a fork's or join's transitions lie in different regions of one orthogonal state.
   */
  public boolean inOrthogonalRegions(List<Item> vertices) {
    if (vertices.size() < 2) return true;
    Item state = null;
    for (var s : enclosingStates(vertices.getFirst()))
      if (vertices.stream().allMatch(v -> isContainedInState(v, s))) {
        state = s;
        break;
      }
    if (state == null || !isOrthogonal(state)) return false;
    var regions = new HashSet<UUID>();
    for (var v : vertices) {
      var region = regionOf(state, v);
      if (region == null || !regions.add(region.id())) return false;
    }
    return true;
  }

  // ---------------------------------------------------------------- redefinition and protocols

  /**
   * {@code redefinitionContext} of a region, vertex or transition: its state machine when that has
   * no context or has generals, else the machine's context.
   */
  public Item redefinitionContext(Item element) {
    var machine = containingStateMachine(element);
    if (machine == null) return null;
    var context = UmlBehaviors.of(uml).context(machine);
    if (context == null || !uml.children(machine.id(), "Generalization").isEmpty()) return machine;
    return context;
  }

  /** The state machines a machine extends, at any depth (its redefined behaviors and parents). */
  public Set<UUID> extendedMachines(Item machine) {
    var out = new LinkedHashSet<UUID>();
    var queue = new ArrayDeque<UUID>(List.of(machine.id()));
    var classification = UmlClassification.of(uml);
    while (!queue.isEmpty()) {
      var next = uml.item(queue.poll()).orElse(null);
      if (next == null) continue;
      var parents = new ArrayList<>(refs(next, "redefinedBehavior"));
      parents.addAll(classification.allParents(next.id()));
      for (var p : parents) if (out.add(p)) queue.add(p);
    }
    return out;
  }

  /** {@code ProtocolTransition::referred()}: the operations of its triggers' call events. */
  public List<UUID> referred(Item transition) {
    var out = new ArrayList<UUID>();
    for (var trigger : uml.parts(transition, "triggers")) {
      var event = uml.follow(trigger, "event");
      var operation = uml.is(event, "CallEvent") ? ref(event, "operation") : null;
      if (operation != null && !out.contains(operation)) out.add(operation);
    }
    return out;
  }

  /** The vertices of a state machine at any depth, connection points included, in ID order. */
  public List<Item> vertices(Item machine) {
    var out = new ArrayList<Item>();
    collectVertices(machine, out, new HashSet<>());
    out.sort(Comparator.comparing(Item::id));
    return out;
  }

  private void collectVertices(Item from, List<Item> out, Set<UUID> seen) {
    for (var child : uml.model.children(from.id())) {
      if (!seen.add(child.id())) continue;
      if (uml.is(child, "Vertex")) out.add(child);
      if (uml.is(child, "Vertex") || uml.is(child, "Region")) collectVertices(child, out, seen);
    }
  }
}
