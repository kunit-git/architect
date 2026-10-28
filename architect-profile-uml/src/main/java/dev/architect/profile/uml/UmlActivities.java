package dev.architect.profile.uml;

import static dev.architect.profile.uml.Uml.*;

import dev.architect.model.generic.Item;
import java.util.*;

/**
 * The queries of UML activities and actions (clauses 15–16) on generic items. A flow is owned by
 * its source node (UB-R6), so a node's outgoing flows are its flow children and an activity's
 * flows, a flow's activity and a node's incoming flows are derived. A pin is owned by its action in
 * the action's pin role; a node in a structured activity node is owned by it. A node or flow names
 * its partitions and interruptible regions, whose contents are derived.
 */
public final class UmlActivities {
  private final Uml uml;

  private UmlActivities(Uml uml) {
    this.uml = uml;
  }

  public static UmlActivities of(Uml uml) {
    return new UmlActivities(uml);
  }

  // ---------------------------------------------------------------- nodes and flows

  /** {@code ActivityNode::outgoing}: the flows leaving the node, in order. */
  public List<Item> outgoing(Item node) {
    return node == null ? List.of() : uml.children(node.id(), "ActivityEdge");
  }

  /** {@code ActivityNode::incoming}: the flows entering the node, in ID order. */
  public List<Item> incoming(Item node) {
    if (node == null) return List.of();
    return uml.referrers(node.id(), "target").stream()
        .filter(e -> uml.is(e, "ActivityEdge"))
        .sorted(Comparator.comparing(Item::id))
        .toList();
  }

  /** A flow's source: its owner. */
  public Item source(Item edge) {
    return uml.owner(edge);
  }

  /**
   * {@code containingActivity()} of a node, flow or group: the activity it is in, through the
   * action owning a pin, enclosing structured activity nodes and enclosing partitions; a flow is in
   * its source's activity. Null outside activities.
   */
  public Item containingActivity(Item element) {
    if (element == null) return null;
    if (uml.is(element, "ActivityEdge")) element = source(element);
    var seen = new HashSet<UUID>();
    var owner = uml.owner(element);
    while ((uml.is(owner, "Action") || uml.is(owner, "ActivityPartition")) && seen.add(owner.id()))
      owner = uml.owner(owner);
    return uml.is(owner, "Activity") ? owner : null;
  }

  /** {@code ActivityNode::inStructuredNode}: the structured activity node owning it, or null. */
  public Item inStructuredNode(Item element) {
    var owner = uml.owner(element);
    return uml.is(owner, "StructuredActivityNode")
            && "nodes".equals(uml.env.ownerRole(owner, element))
        ? owner
        : null;
  }

  /** {@code Activity::edge}: the flows leaving the activity's nodes, at any depth, in ID order. */
  public List<UUID> edges(Item activity) {
    var out = new ArrayList<UUID>();
    for (var node : allNodes(activity)) for (var e : outgoing(node)) out.add(e.id());
    for (var e : outgoing(activity)) out.add(e.id());
    out.sort(null);
    return out;
  }

  /** The nodes of an activity or structured activity node at any depth, pins included. */
  public List<Item> allNodes(Item owner) {
    var out = new ArrayList<Item>();
    collect(owner, out, new HashSet<>());
    return out;
  }

  private void collect(Item from, List<Item> out, Set<UUID> seen) {
    for (var child : uml.model.children(from.id())) {
      if (!uml.is(child, "ActivityNode") || !seen.add(child.id())) continue;
      out.add(child);
      if (uml.is(child, "Action")) collect(child, out, seen);
    }
  }

  // ---------------------------------------------------------------- groups

  /** {@code ActivityNode::inPartition} or {@code ActivityEdge::inPartition}. */
  public List<UUID> partitions(Item element) {
    return refs(element, "partition");
  }

  /**
   * {@code ActivityNode::inGroup} or {@code ActivityEdge::inGroup}: its partitions, interruptible
   * regions and the structured activity node owning it.
   */
  public List<UUID> groups(Item element) {
    var out = new ArrayList<>(partitions(element));
    out.addAll(refs(element, "inInterruptibleRegion"));
    var structured = inStructuredNode(uml.is(element, "ActivityEdge") ? source(element) : element);
    if (structured != null && uml.is(element, "ActivityNode")) out.add(structured.id());
    return out;
  }

  /**
   * {@code ActivityGroup::containedNode}: the nodes naming a partition or interruptible region, or
   * the nodes of a structured activity node, in ID order.
   */
  public List<Item> containedNodes(Item group) {
    if (uml.is(group, "StructuredActivityNode")) return uml.parts(group, "nodes");
    var key = uml.is(group, "ActivityPartition") ? "partition" : "inInterruptibleRegion";
    return naming(group, key, "ActivityNode");
  }

  /**
   * {@code ActivityGroup::containedEdge}: the flows naming a partition, or the flows inside a
   * structured activity node, in ID order.
   */
  public List<Item> containedEdges(Item group) {
    if (uml.is(group, "StructuredActivityNode")) {
      var nodes = new HashSet<UUID>();
      for (var n : allOwnedNodes(group)) nodes.add(n.id());
      var out = new ArrayList<Item>();
      for (var n : allOwnedNodes(group))
        for (var e : outgoing(n)) if (nodes.contains(ref(e, "target"))) out.add(e);
      out.sort(Comparator.comparing(Item::id));
      return out;
    }
    return uml.is(group, "ActivityPartition")
        ? naming(group, "partition", "ActivityEdge")
        : List.of();
  }

  private List<Item> naming(Item group, String key, String kind) {
    var out = new ArrayList<Item>();
    for (var i : uml.model.items())
      if (uml.is(i, kind) && refs(i, key).contains(group.id())) out.add(i);
    out.sort(Comparator.comparing(Item::id));
    return out;
  }

  /** {@code ActivityGroup::superGroup}: the enclosing partition, or null. */
  public Item superGroup(Item group) {
    var owner = uml.owner(group);
    return uml.is(group, "ActivityPartition") && uml.is(owner, "ActivityPartition") ? owner : null;
  }

  /** The partitions enclosing a partition, nearest first. */
  public List<Item> superPartitions(Item partition) {
    var out = new ArrayList<Item>();
    var seen = new HashSet<UUID>();
    for (var p = superGroup(partition); p != null && seen.add(p.id()); p = superGroup(p))
      out.add(p);
    return out;
  }

  /** {@code ActivityGroup::containingActivity()}: through enclosing partitions. */
  public Item groupActivity(Item group) {
    var seen = new HashSet<UUID>();
    var owner = uml.owner(group);
    while (uml.is(owner, "ActivityPartition") && seen.add(owner.id())) owner = uml.owner(owner);
    return uml.is(owner, "Activity") ? owner : null;
  }

  // ---------------------------------------------------------------- actions and pins

  /** {@code Action::input}: the input pins of an action, in order. */
  public List<Item> input(Item action) {
    return pins(action, "InputPin");
  }

  /** {@code Action::output}: the output pins of an action, in order. */
  public List<Item> output(Item action) {
    return pins(action, "OutputPin");
  }

  /** Roles holding pins that are not an action's inputs or outputs: nodes and loop variables. */
  private static final Set<String> NOT_PINS = Set.of("nodes", "loopVariable");

  private List<Item> pins(Item action, String kind) {
    if (!uml.is(action, "Action")) return List.of();
    return uml.children(action.id(), kind).stream()
        .filter(p -> !NOT_PINS.contains(uml.env.ownerRole(action, p)))
        .toList();
  }

  /**
   * {@code Action::allOwnedNodes()}: an action's pins and, for a structured activity node, its
   * nodes and their owned nodes.
   */
  public List<Item> allOwnedNodes(Item action) {
    var out = new ArrayList<Item>();
    var seen = new HashSet<UUID>();
    var queue = new ArrayDeque<Item>(List.of(action));
    while (!queue.isEmpty()) {
      var next = queue.poll();
      if (!seen.add(next.id())) continue;
      if (!next.id().equals(action.id())) out.add(next);
      if (uml.is(next, "Action")) {
        queue.addAll(input(next));
        queue.addAll(output(next));
        if (uml.is(next, "StructuredActivityNode")) queue.addAll(uml.parts(next, "nodes"));
      }
    }
    return out;
  }

  /**
   * {@code Action::allActions()}: the action and, for a structured node other than a conditional or
   * loop node, its actions.
   */
  public List<Item> allActions(Item action) {
    var out = new ArrayList<Item>(List.of(action));
    if (uml.is(action, "ConditionalNode") || uml.is(action, "LoopNode")) return out;
    for (var n : allOwnedNodes(action)) if (uml.is(n, "Action")) out.add(n);
    return out;
  }

  /**
   * {@code Action::containingBehavior()}: the activity the action is in, else the interaction
   * owning it.
   */
  public Item containingBehavior(Item action) {
    var activity = containingActivity(action);
    if (activity != null) return activity;
    var owner = uml.owner(action);
    return uml.is(owner, "Interaction") ? owner : null;
  }

  /**
   * {@code Action::context}: the context classifier of its behavior, or the behavior itself when it
   * has none.
   */
  public Item context(Item action) {
    var behavior = containingBehavior(action);
    if (behavior == null) return null;
    var context = UmlBehaviors.of(uml).context(behavior);
    return context == null ? behavior : context;
  }

  /**
   * The behavior or operation a call action calls, or null; a start object behavior action calls
   * {@code behavior()}: its object pin's type if a behavior, else that type's classifier behavior.
   */
  public Item called(Item action) {
    if (uml.is(action, "CallBehaviorAction")) return uml.follow(action, "behavior");
    if (uml.is(action, "CallOperationAction")) return uml.follow(action, "operation");
    if (uml.is(action, "StartObjectBehaviorAction")) {
      var object = uml.part(action, "object");
      var type = object == null ? null : uml.follow(object, "type");
      if (uml.is(type, "Behavior")) return type;
      return uml.is(type, "BehavioredClassifier") ? uml.follow(type, "classifierBehavior") : null;
    }
    return null;
  }

  /** {@code Clause::successorClause}: the clauses naming it as a predecessor, by ID. */
  public List<Item> successorClauses(Item clause) {
    var out = new ArrayList<Item>();
    for (var i : uml.model.items())
      if (uml.is(i, "Clause") && refs(i, "predecessorClause").contains(clause.id())) out.add(i);
    out.sort(Comparator.comparing(Item::id));
    return out;
  }

  /** {@code ExpansionRegion::inputElement} or {@code outputElement}, by ID. */
  public List<Item> expansionNodes(Item region, boolean input) {
    return uml.referrers(region.id(), input ? "regionAsInput" : "regionAsOutput").stream()
        .filter(n -> uml.is(n, "ExpansionNode"))
        .toList();
  }

  /** {@code CallAction::inputParameters()}: the called behavior's or operation's. */
  public List<Item> inputParameters(Item action) {
    var called = called(action);
    return called == null ? List.of() : UmlClassification.of(uml).inputParameters(called);
  }

  /** {@code CallAction::outputParameters()}: the called behavior's or operation's. */
  public List<Item> outputParameters(Item action) {
    var called = called(action);
    return called == null ? List.of() : UmlClassification.of(uml).outputParameters(called);
  }

  /**
   * {@code StructuredActivityNode::sourceNodes()}: its nodes, inputs and its actions' outputs; a
   * loop node's loop variables too.
   */
  public Set<UUID> sourceNodes(Item node) {
    var out = new LinkedHashSet<UUID>();
    for (var n : uml.parts(node, "nodes")) {
      out.add(n.id());
      for (var p : output(n)) out.add(p.id());
    }
    for (var p : input(node)) out.add(p.id());
    for (var p : uml.parts(node, "loopVariable")) out.add(p.id());
    return out;
  }

  /** {@code StructuredActivityNode::targetNodes()}: its nodes, outputs and its actions' inputs. */
  public Set<UUID> targetNodes(Item node) {
    var out = new LinkedHashSet<UUID>();
    for (var n : uml.parts(node, "nodes")) {
      out.add(n.id());
      for (var p : input(n)) out.add(p.id());
    }
    for (var p : output(node)) out.add(p.id());
    return out;
  }

  // ---------------------------------------------------------------- variables and object flows

  /** {@code Variable::scope}: the structured activity node owning the variable, or null. */
  public Item scope(Item variable) {
    var owner = uml.owner(variable);
    return uml.is(owner, "StructuredActivityNode") ? owner : null;
  }

  /** {@code Variable::activityScope}: the activity owning the variable, or null. */
  public Item activityScope(Item variable) {
    var owner = uml.owner(variable);
    return uml.is(owner, "Activity") ? owner : null;
  }

  /** {@code Variable::isAccessibleBy(a)}: the action is in the variable's scope. */
  public boolean isAccessibleBy(Item variable, Item action) {
    var scope = scope(variable);
    if (scope != null)
      return allOwnedNodes(scope).stream().anyMatch(n -> n.id().equals(action.id()));
    var activity = activityScope(variable);
    var containing = containingActivity(action);
    return activity != null && containing != null && activity.id().equals(containing.id());
  }

  /**
   * The object nodes at the far end of an object flow, through intervening control nodes: the
   * source side when {@code upstream}, else the target side.
   */
  public List<Item> objectEnds(Item flow, boolean upstream) {
    var out = new ArrayList<Item>();
    var seen = new HashSet<UUID>();
    var queue = new ArrayDeque<Item>();
    var first = upstream ? source(flow) : uml.follow(flow, "target");
    if (first != null) queue.add(first);
    while (!queue.isEmpty()) {
      var n = queue.poll();
      if (!seen.add(n.id())) continue;
      if (uml.is(n, "ObjectNode")) out.add(n);
      else if (uml.is(n, "ControlNode"))
        for (var e : upstream ? incoming(n) : outgoing(n)) {
          if (!uml.is(e, "ObjectFlow")) continue;
          var next = upstream ? source(e) : uml.follow(e, "target");
          if (next != null) queue.add(next);
        }
    }
    out.sort(Comparator.comparing(Item::id));
    return out;
  }
}
