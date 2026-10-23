package dev.architect.desktop;

import dev.architect.commands.*;
import dev.architect.diagrams.*;
import dev.architect.model.*;
import java.awt.Font;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.function.Consumer;
import javax.imageio.ImageIO;

/**
 * Turns diagram gestures into commands. Each gesture is one transaction, so it is one undo step:
 * creating an element from the palette also adds its view; adding an existing element also draws
 * its relationships to elements already shown; a drag moves every selected shape at once. Removing
 * a view never deletes its element; deleting from the model previews and confirms the full impact
 * like the tree does. Rejections are explained in a dialog and change nothing.
 */
final class DiagramActions {
  private final ModelActions actions;
  private final Consumer<String> status;

  DiagramActions(ModelActions actions, Consumer<String> status) {
    this.actions = actions;
    this.status = status;
  }

  ModelActions actions() {
    return actions;
  }

  private Workspace workspace() {
    return actions.workspace();
  }

  /** Executes one transaction; explains a rejection and returns empty. */
  Optional<CommitResult> run(String title, String label, List<? extends Command> commands) {
    if (!workspace().isOpen()) return Optional.empty();
    try {
      return Optional.of(workspace().execute(label, commands));
    } catch (CommandException e) {
      actions.dialogs().error(title, ModelActions.explain(e));
    } catch (IllegalStateException | IllegalArgumentException e) {
      actions.dialogs().error(title, e.getMessage() == null ? e.toString() : e.getMessage());
    }
    return Optional.empty();
  }

  /**
   * Shows elements on a diagram near {@code at} (diagram coordinates), each at its default size,
   * and draws their relationships to elements already shown. Elements that cannot be shown as nodes
   * are skipped; elements already shown are not added again unless {@code another} is set.
   *
   * @return the views to select: new nodes and existing views of elements already shown
   */
  List<UUID> addElements(UUID diagramId, Collection<UUID> elementIds, Pt at, boolean another) {
    var state = workspace().state();
    if (state == null) return List.of();
    var snapshot = state.snapshot();
    var index = state.index();
    var scene = DiagramScene.of(snapshot, index, diagramId);
    var occupied = new ArrayList<Rect>();
    scene.nodes().forEach(n -> occupied.add(n.bounds()));
    var select = new ArrayList<UUID>();
    var commands = new ArrayList<Command>();
    var newNodes = new LinkedHashMap<UUID, DiagramNode>();
    int skipped = 0;
    var position = at;
    for (var id : new LinkedHashSet<>(elementIds)) {
      var element = snapshot.elements().get(id);
      if (element == null || !UmlRules.NODE_ELEMENTS.contains(element.kind())) {
        skipped++;
        continue;
      }
      var existing = scene.viewsOf(id).stream().filter(v -> scene.node(v).isPresent()).toList();
      if (!existing.isEmpty() && !another) {
        select.add(existing.getFirst());
        continue;
      }
      var size = Notation.defaultSize(Notation.node(snapshot, index, element));
      var free = Arrange.freePosition(position, size, occupied);
      var bounds = new Rect(free.x(), free.y(), size.width(), size.height());
      occupied.add(bounds);
      var nodeId = addNode(commands, newNodes, diagramId, id, bounds.toBounds());
      select.add(nodeId);
      position = new Pt(bounds.maxX() + Arrange.GAP, bounds.y());
      if (element instanceof UmlComponent) {
        int slot = 0;
        for (var child : state.children(id))
          if (child instanceof UmlPort port
              && scene.viewsOf(port.id()).stream().noneMatch(v -> scene.node(v).isPresent())
              && !elementIds.contains(port.id())) {
            var slotAt = Ports.slot(bounds, slot++);
            var portSize = Notation.defaultSize(Notation.node(snapshot, index, port));
            var portBounds =
                Ports.attach(bounds, new Rect(0, 0, portSize.width(), portSize.height()), slotAt);
            addNode(commands, newNodes, diagramId, port.id(), portBounds.toBounds());
          }
      }
    }
    if (skipped > 0)
      status.accept(
          skipped
              + " item(s) cannot be shown as diagram nodes (members and relationships are shown"
              + " inside or between shapes)");
    if (commands.isEmpty()) return select;
    var nodes = new HashMap<UUID, DiagramNode>();
    for (var viewId : index.diagramViews(diagramId))
      Optional.ofNullable(snapshot.nodes().get(viewId)).ifPresent(n -> nodes.put(n.id(), n));
    nodes.putAll(newNodes);
    var drawn = new HashSet<UUID>();
    for (var edge : scene.edges()) drawn.add(edge.elementId());
    for (var p : Connections.missingEdges(snapshot, index, nodes, newNodes.keySet(), drawn))
      commands.add(
          new AddEdge(
              null, diagramId, p.relationshipId(), p.sourceNodeId(), p.targetNodeId(), List.of()));
    var label =
        newNodes.size() == 1
            ? "Add '"
                + snapshot.elements().get(newNodes.values().iterator().next().elementId()).label()
                + "' to diagram"
            : "Add " + newNodes.size() + " elements to diagram";
    return run("Cannot add to diagram", label, commands).isPresent() ? select : List.of();
  }

  /** Adds a view to both the transaction and the nodes used to discover existing relationships. */
  private static UUID addNode(
      List<Command> commands,
      Map<UUID, DiagramNode> nodes,
      UUID diagramId,
      UUID elementId,
      Bounds bounds) {
    var id = UUID.randomUUID();
    commands.add(new AddNode(id, diagramId, elementId, bounds));
    nodes.put(
        id,
        new DiagramNode(
            id,
            diagramId,
            elementId,
            bounds.x(),
            bounds.y(),
            bounds.width(),
            bounds.height(),
            Style.DEFAULT,
            Extensions.NONE));
    return id;
  }

  /** The owner of an element created on a diagram: the diagram's owner, or its nearest package. */
  static UUID ownerFor(ModelState state, Diagram diagram, ElementKind kind) {
    var owner = state.snapshot().elements().get(diagram.ownerId());
    if (owner != null && UmlRules.canOwn(owner.kind(), kind)) return owner.id();
    return ModelActions.enclosingContainer(state, diagram.ownerId());
  }

  /**
   * Asks for a name and creates an element of {@code kind} with a node view at {@code at}, owned by
   * the diagram's owner or its nearest package; one undo step. A port is created on the component
   * shape at {@code at}, owned by that component and attached to its boundary.
   *
   * @return the new node's ID, or null if cancelled or rejected
   */
  UUID createElement(UUID diagramId, ElementKind kind, Pt at) {
    return createElement(diagramId, kind, Map.of(), at);
  }

  /**
   * As {@link #createElement(UUID, ElementKind, Pt)}, with properties the palette tool presets (a
   * pseudostate's kind).
   */
  UUID createElement(UUID diagramId, ElementKind kind, Map<String, Object> preset, Pt at) {
    var state = workspace().state();
    var diagram = state == null ? null : state.snapshot().diagrams().get(diagramId);
    if (diagram == null) return null;
    if (kind == ElementKind.PORT) {
      var scene = DiagramScene.of(state.snapshot(), state.index(), diagramId);
      var host =
          scene.nodes().reversed().stream()
              .filter(n -> n.kind() == ElementKind.COMPONENT && n.bounds().grow(4).contains(at))
              .findFirst();
      if (host.isEmpty()) {
        actions
            .dialogs()
            .error(
                "Cannot create port",
                "A port belongs to a component: click on a component shape to add a port to it.");
        return null;
      }
      return createPort(diagramId, host.get().id(), at);
    }
    if (diagram.kind() == DiagramKind.ACTIVITY_DIAGRAM
        && (UmlRules.ACTIVITY_NODES.contains(kind) || kind == ElementKind.ACTIVITY_PARTITION))
      return createActivityContent(diagram, kind, at);
    if (diagram.kind() == DiagramKind.STATE_MACHINE_DIAGRAM
        && (UmlRules.VERTICES.contains(kind) || kind == ElementKind.REGION))
      return createStateMachineContent(diagram, kind, preset, at);
    if (kind == ElementKind.LIFELINE || kind == ElementKind.COMBINED_FRAGMENT)
      return createInteractionContent(diagram, kind, preset, at);
    var owner = ownerFor(state, diagram, kind);
    if (kind == ElementKind.USE_CASE) owner = subjectAt(state, diagramId, at).orElse(owner);
    if (diagram.kind() == DiagramKind.PACKAGE_DIAGRAM)
      owner = packageAt(state, diagramId, at, kind).orElse(owner);
    // On a deployment diagram a node drawn inside a node is nested in it, an artifact deployed to
    // it.
    var target =
        diagram.kind() == DiagramKind.DEPLOYMENT_DIAGRAM
            ? deploymentTargetAt(state, diagramId, at)
            : Optional.<UUID>empty();
    UUID deployTo = null;
    if (target.isPresent() && UmlRules.DEPLOYMENT_TARGETS.contains(kind)) owner = target.get();
    else if (target.isPresent() && kind == ElementKind.ARTIFACT) deployTo = target.get();
    var name =
        actions
            .dialogs()
            .askText(
                "New " + Labels.kind(kind).toLowerCase(Locale.ROOT),
                Labels.kind(kind) + " name (in '" + Labels.ref(state, owner) + "'):",
                actions.defaultName(owner, kind));
    if (name == null) return null;
    var elementId = UUID.randomUUID();
    var nodeId = UUID.randomUUID();
    var commands = new ArrayList<Command>();
    commands.add(new CreateElement(elementId, kind, owner, Map.of("name", name), null));
    if (deployTo != null)
      commands.add(
          new CreateElement(
              null,
              ElementKind.DEPLOYMENT,
              deployTo,
              Map.of("deployedArtifactId", elementId),
              null));
    commands.add(
        AddNode.defaultSize(
            nodeId, diagramId, elementId, Point.of(Arrange.snap(at.x()), Arrange.snap(at.y()))));
    var result =
        run(
            "Cannot create " + Labels.kind(kind).toLowerCase(Locale.ROOT),
            "Create " + Labels.kind(kind) + " '" + name + "'",
            commands);
    if (result.isEmpty()) return null;
    status.accept(
        "Created "
            + Labels.kind(kind).toLowerCase(Locale.ROOT)
            + " '"
            + name
            + "' in '"
            + Labels.ref(result.get().state(), owner)
            + "'"
            + (deployTo == null
                ? ""
                : ", deployed to '" + Labels.ref(result.get().state(), deployTo) + "'"));
    return nodeId;
  }

  /**
   * Creates an activity node or partition on an activity diagram with a node view at {@code at};
   * one undo step. It belongs to the activity whose shape contains that point, or to the diagram's
   * activity; a node drawn inside a partition's shape is in that partition, a partition drawn there
   * is its subpartition (ADR 0008 §9). Control nodes are created unnamed, without asking.
   *
   * @return the new node's ID, or null if cancelled or rejected
   */
  private UUID createActivityContent(Diagram diagram, ElementKind kind, Pt at) {
    var state = workspace().state();
    var placement = activityPlacement(state, diagram, at);
    var what = Labels.kind(kind).toLowerCase(Locale.ROOT);
    if (placement.isEmpty()) {
      actions
          .dialogs()
          .error(
              "Cannot create " + what,
              "A "
                  + what
                  + " belongs to an activity: draw it inside an activity's shape, or on a diagram"
                  + " owned by an activity.");
      return null;
    }
    var activity = placement.get().activity();
    var partition = placement.get().partition();
    var owner = kind == ElementKind.ACTIVITY_PARTITION && partition != null ? partition : activity;
    var properties = new LinkedHashMap<String, Object>();
    String name = null;
    if (!UmlRules.CONTROL_NODES.contains(kind)) {
      name =
          actions
              .dialogs()
              .askText(
                  "New " + what,
                  Labels.kind(kind) + " name (in '" + Labels.ref(state, owner) + "'):",
                  actions.defaultName(owner, kind));
      if (name == null) return null;
      properties.put("name", name);
    }
    if (kind != ElementKind.ACTIVITY_PARTITION && partition != null)
      properties.put("partitionId", partition);
    var elementId = UUID.randomUUID();
    var nodeId = UUID.randomUUID();
    var label = "Create " + Labels.kind(kind) + (name == null ? "" : " '" + name + "'");
    var result =
        run(
            "Cannot create " + what,
            label,
            List.of(
                new CreateElement(elementId, kind, owner, properties, null),
                AddNode.defaultSize(
                    nodeId,
                    diagram.id(),
                    elementId,
                    Point.of(Arrange.snap(at.x()), Arrange.snap(at.y())))));
    if (result.isEmpty()) return null;
    status.accept(
        "Created "
            + what
            + (name == null ? "" : " '" + name + "'")
            + " in '"
            + Labels.ref(result.get().state(), owner)
            + "'"
            + (kind == ElementKind.ACTIVITY_PARTITION || partition == null
                ? ""
                : ", partition '" + Labels.ref(result.get().state(), partition) + "'"));
    return nodeId;
  }

  /**
   * Creates a region or vertex on a state machine diagram with a node view at {@code at}; one undo
   * step. {@code preset} holds properties the tool sets (a pseudostate's kind). A region belongs to
   * the state or state machine whose shape contains that point, or to the diagram's state machine;
   * a vertex belongs to the region whose shape contains the point, else to the first region of the
   * state or state machine there (or of the diagram's state machine), which is created, without a
   * view, when there is none yet (ADR 0008 §10). Regions, final states and pseudostates are created
   * unnamed, without asking.
   *
   * @return the new node's ID, or null if cancelled or rejected
   */
  UUID createStateMachineContent(
      Diagram diagram, ElementKind kind, Map<String, Object> preset, Pt at) {
    var state = workspace().state();
    var what = Labels.kind(kind).toLowerCase(Locale.ROOT);
    var placement = stateMachinePlacement(state, diagram, kind, at);
    if (placement.isEmpty()) {
      actions
          .dialogs()
          .error(
              "Cannot create " + what,
              "A "
                  + what
                  + " belongs to a state machine: draw it inside a state machine's, state's or"
                  + " region's shape, or on a diagram owned by a state machine.");
      return null;
    }
    var commands = new ArrayList<Command>();
    var owner = placement.get().region();
    if (kind == ElementKind.REGION) owner = placement.get().container();
    else if (owner == null) {
      // The vertex's state or state machine has no region yet: create its first one.
      owner = UUID.randomUUID();
      commands.add(
          new CreateElement(
              owner, ElementKind.REGION, placement.get().container(), Map.of(), null));
    }
    var properties = new LinkedHashMap<String, Object>(preset);
    String name = null;
    if (UmlRules.requiresName(kind)) {
      name =
          actions
              .dialogs()
              .askText(
                  "New " + what,
                  Labels.kind(kind)
                      + " name (in '"
                      + Labels.ref(state, placement.get().container())
                      + "'):",
                  actions.defaultName(owner, kind));
      if (name == null) return null;
      properties.put("name", name);
    }
    var elementId = UUID.randomUUID();
    var nodeId = UUID.randomUUID();
    commands.add(new CreateElement(elementId, kind, owner, properties, null));
    commands.add(
        AddNode.defaultSize(
            nodeId, diagram.id(), elementId, Point.of(Arrange.snap(at.x()), Arrange.snap(at.y()))));
    var label = "Create " + Labels.kind(kind) + (name == null ? "" : " '" + name + "'");
    var result = run("Cannot create " + what, label, commands);
    if (result.isEmpty()) return null;
    status.accept(
        "Created "
            + what
            + (name == null ? "" : " '" + name + "'")
            + " in '"
            + Labels.ref(result.get().state(), placement.get().container())
            + "'");
    return nodeId;
  }

  /**
   * Where state machine content created at a point goes: the state machine or state that contains
   * it, and the region of that container a vertex is created in (null when a first region must be
   * created; ignored for regions).
   */
  record StateMachinePlacement(UUID container, UUID region) {}

  /**
   * The placement of a region or vertex created at {@code at} on a state machine diagram: for a
   * vertex the topmost region shape containing the point, else the topmost state or state machine
   * shape and its first region; for a region the topmost state or state machine shape; else the
   * diagram's owner when it is a state machine. Empty if there is no state machine.
   */
  static Optional<StateMachinePlacement> stateMachinePlacement(
      ModelState state, Diagram diagram, ElementKind kind, Pt at) {
    var scene = DiagramScene.of(state.snapshot(), state.index(), diagram.id());
    var lookup = ComponentRules.lookup(state.snapshot(), state.index());
    for (var n : scene.nodes().reversed()) {
      if (!n.bounds().contains(at)) continue;
      if (n.kind() == ElementKind.REGION && kind != ElementKind.REGION) {
        var region = state.snapshot().elements().get(n.elementId());
        if (StateMachines.machineOf(lookup, region.id()).isPresent())
          return Optional.of(new StateMachinePlacement(region.ownerId(), region.id()));
      }
      if (n.kind() == ElementKind.STATE || n.kind() == ElementKind.STATE_MACHINE) {
        if (StateMachines.machineOf(lookup, n.elementId()).isEmpty()) continue;
        return Optional.of(placementIn(lookup, n.elementId()));
      }
    }
    return state.snapshot().elements().get(diagram.ownerId()) instanceof UmlStateMachine m
        ? Optional.of(placementIn(lookup, m.id()))
        : Optional.empty();
  }

  private static StateMachinePlacement placementIn(ComponentRules.Lookup lookup, UUID container) {
    var regions = StateMachines.regions(lookup, container);
    return new StateMachinePlacement(container, regions.isEmpty() ? null : regions.getFirst().id());
  }

  /**
   * Creates a lifeline or combined fragment with a node view at {@code at}; one undo step (ADR 0008
   * §11). Both belong to the interaction whose frame contains the point, else to the diagram's
   * interaction, else to the only interaction shown. A lifeline asks for its name (empty for an
   * anonymous one) and is placed with its head level with the other lifelines' heads; a combined
   * fragment ({@code preset} holds its operator) is created with its first operand, among the
   * fragments of the innermost operand at that height, after the ones above it.
   *
   * @return the new node's ID, or null if cancelled or rejected
   */
  UUID createInteractionContent(
      Diagram diagram, ElementKind kind, Map<String, Object> preset, Pt at) {
    var state = workspace().state();
    var what = Labels.kind(kind).toLowerCase(Locale.ROOT);
    var scene = DiagramScene.of(state.snapshot(), state.index(), diagram.id());
    var interaction = interactionAt(state, scene, at);
    if (interaction.isEmpty()) {
      actions
          .dialogs()
          .error(
              "Cannot create " + what,
              "A "
                  + what
                  + " belongs to an interaction: draw it inside an interaction's frame, or on a"
                  + " diagram owned by an interaction.");
      return null;
    }
    var commands = new ArrayList<Command>();
    var elementId = UUID.randomUUID();
    var nodeId = UUID.randomUUID();
    var properties = new LinkedHashMap<String, Object>(preset);
    var position = Point.of(Arrange.snap(at.x()), Arrange.snap(at.y()));
    UUID container = interaction.get();
    String name = null;
    if (kind == ElementKind.LIFELINE) {
      name =
          actions
              .dialogs()
              .askText(
                  "New lifeline",
                  "Lifeline name (in '"
                      + Labels.ref(state, container)
                      + "'; leave empty for an anonymous one):",
                  "");
      if (name == null) return null;
      name = name.strip();
      properties.put("name", name);
      commands.add(new CreateElement(elementId, kind, container, properties, null));
      // Heads line up with the interaction's other lifelines.
      double top = Double.POSITIVE_INFINITY;
      for (var n : scene.nodes())
        if (n.kind() == ElementKind.LIFELINE
            && state.snapshot().elements().get(n.elementId()) instanceof Lifeline l
            && l.ownerId().equals(container))
          top = Math.min(top, state.snapshot().nodes().get(n.id()).bounds().y().doubleValue());
      if (top != Double.POSITIVE_INFINITY) position = Point.of(Arrange.snap(at.x()), top);
    } else {
      var insertion = scene.sequence().orElseThrow().insertionAt(container, at.y());
      container = insertion.ownerId();
      commands.add(new CreateElement(elementId, kind, container, properties, placement(insertion)));
      commands.add(
          new CreateElement(null, ElementKind.INTERACTION_OPERAND, elementId, Map.of(), null));
    }
    commands.add(AddNode.defaultSize(nodeId, diagram.id(), elementId, position));
    var label =
        "Create "
            + (kind == ElementKind.LIFELINE
                ? "Lifeline" + (name.isEmpty() ? "" : " '" + name + "'")
                : ((InteractionOperator)
                            properties.getOrDefault("interactionOperator", InteractionOperator.ALT))
                        .label()
                    + " fragment");
    var result = run("Cannot create " + what, label, commands);
    if (result.isEmpty()) return null;
    status.accept(
        "Created "
            + (kind == ElementKind.LIFELINE
                ? "lifeline" + (name.isEmpty() ? "" : " '" + name + "'")
                : Labels.summary(
                    result.get().state(),
                    result.get().state().snapshot().elements().get(elementId)))
            + " in '"
            + Labels.ref(result.get().state(), container)
            + "'");
    return nodeId;
  }

  /**
   * The interaction content drawn at {@code at} belongs to: the topmost interaction frame
   * containing the point, else the diagram's owner when it is an interaction, else the only
   * interaction whose lifelines the diagram shows.
   */
  static Optional<UUID> interactionAt(ModelState state, DiagramScene scene, Pt at) {
    for (var n : scene.nodes().reversed())
      if (n.kind() == ElementKind.INTERACTION && n.bounds().contains(at))
        return Optional.of(n.elementId());
    if (scene.diagram() != null
        && state.snapshot().elements().get(scene.diagram().ownerId()) instanceof UmlInteraction i)
      return Optional.of(i.id());
    var shown = new TreeSet<UUID>();
    for (var n : scene.nodes())
      if (state.snapshot().elements().get(n.elementId()) instanceof Lifeline l)
        shown.add(l.ownerId());
    return shown.size() == 1 ? Optional.of(shown.first()) : Optional.empty();
  }

  /** A command placement for a sequence diagram insertion point. */
  static Placement placement(SequenceLayout.Insertion insertion) {
    if (insertion.afterId() != null) return Placement.after(insertion.afterId());
    if (insertion.beforeId() != null) return Placement.before(insertion.beforeId());
    return Placement.END;
  }

  /** Where activity content created at a point goes: an activity and, optionally, a partition. */
  record ActivityPlacement(UUID activity, UUID partition) {}

  /**
   * The activity and partition of content created at {@code at} on an activity diagram: the topmost
   * partition shape containing the point (and its activity), else the topmost activity shape, else
   * the diagram's owner when it is an activity. Empty if there is no activity.
   */
  static Optional<ActivityPlacement> activityPlacement(ModelState state, Diagram diagram, Pt at) {
    var scene = DiagramScene.of(state.snapshot(), state.index(), diagram.id());
    var lookup = ComponentRules.lookup(state.snapshot(), state.index());
    for (var n : scene.nodes().reversed()) {
      if (!n.bounds().contains(at)) continue;
      if (n.kind() == ElementKind.ACTIVITY_PARTITION) {
        var activity = Activities.activityOf(lookup, n.elementId());
        if (activity.isPresent())
          return Optional.of(new ActivityPlacement(activity.get(), n.elementId()));
      }
      if (n.kind() == ElementKind.ACTIVITY)
        return Optional.of(new ActivityPlacement(n.elementId(), null));
    }
    return state.snapshot().elements().get(diagram.ownerId()) instanceof UmlActivity a
        ? Optional.of(new ActivityPlacement(a.id(), null))
        : Optional.empty();
  }

  /**
   * The subject a use case created at {@code at} belongs to: the topmost class or component shape
   * containing that point (ADR 0008).
   */
  static Optional<UUID> subjectAt(ModelState state, UUID diagramId, Pt at) {
    var scene = DiagramScene.of(state.snapshot(), state.index(), diagramId);
    return scene.nodes().reversed().stream()
        .filter(n -> n.kind() != null && UmlRules.SUBJECTS.contains(n.kind()))
        .filter(n -> n.bounds().contains(at))
        .map(DiagramScene.NodeShape::elementId)
        .findFirst();
  }

  /**
   * The package an element of {@code kind} created at {@code at} on a package diagram belongs to:
   * the topmost package shape containing that point (ADR 0008 §7).
   */
  static Optional<UUID> packageAt(ModelState state, UUID diagramId, Pt at, ElementKind kind) {
    var scene = DiagramScene.of(state.snapshot(), state.index(), diagramId);
    return scene.nodes().reversed().stream()
        .filter(n -> n.kind() == ElementKind.PACKAGE && UmlRules.canOwn(n.kind(), kind))
        .filter(n -> n.bounds().contains(at))
        .map(DiagramScene.NodeShape::elementId)
        .findFirst();
  }

  /**
   * The node, device or execution environment an element created at {@code at} on a deployment
   * diagram is placed in: the topmost such shape containing that point (ADR 0008 §8).
   */
  static Optional<UUID> deploymentTargetAt(ModelState state, UUID diagramId, Pt at) {
    var scene = DiagramScene.of(state.snapshot(), state.index(), diagramId);
    return scene.nodes().reversed().stream()
        .filter(n -> n.kind() != null && UmlRules.DEPLOYMENT_TARGETS.contains(n.kind()))
        .filter(n -> n.bounds().contains(at))
        .map(DiagramScene.NodeShape::elementId)
        .findFirst();
  }

  /**
   * Asks for a name and creates a port of the component shown by {@code componentNode}, with a view
   * on that shape's boundary nearest to {@code at} (null: the next free slot on its left side); one
   * undo step.
   *
   * @return the new port view's ID, or null if cancelled or rejected
   */
  UUID createPort(UUID diagramId, UUID componentNode, Pt at) {
    var state = workspace().state();
    var host = state == null ? null : state.snapshot().nodes().get(componentNode);
    if (host == null) return null;
    var component = host.elementId();
    if (at == null) {
      var scene = DiagramScene.of(state.snapshot(), state.index(), diagramId);
      at = Ports.slot(Rect.of(host.bounds()), scene.attachedPorts(componentNode).size());
    }
    var name =
        actions
            .dialogs()
            .askText(
                "New port",
                "Port name (on '" + Labels.ref(state, component) + "'):",
                actions.defaultName(component, ElementKind.PORT));
    if (name == null) return null;
    var portId = UUID.randomUUID();
    var nodeId = UUID.randomUUID();
    var result =
        run(
            "Cannot create port",
            "Create Port '" + name + "'",
            List.of(
                new CreateElement(portId, ElementKind.PORT, component, Map.of("name", name), null),
                AddNode.defaultSize(nodeId, diagramId, portId, at.toPoint())));
    if (result.isEmpty()) return null;
    status.accept("Created port '" + name + "' on '" + Labels.ref(state, component) + "'");
    return nodeId;
  }

  /**
   * The owner of a relationship of {@code kind} from {@code source} to {@code target}:
   * generalizations, realizations, usages, includes, extends, package imports, package merges and
   * manifestations are owned by their source; deployments by their target (the node the artifact is
   * deployed to); control and object flows by the activity of their source node; transitions by the
   * innermost region containing both vertices ({@link StateMachines#transitionOwner}); messages by
   * the interaction of their lifelines (placed in an operand by {@link #connect}); connectors by
   * the component whose ports or parts they join; dependencies, associations and communication
   * paths by the nearest package containing the source. Empty if no element may own it.
   */
  static Optional<UUID> relationshipOwner(
      ModelState state, ElementKind kind, UUID source, UUID target) {
    return switch (kind) {
      case GENERALIZATION,
          INTERFACE_REALIZATION,
          USAGE,
          INCLUDE,
          EXTEND,
          PACKAGE_IMPORT,
          PACKAGE_MERGE,
          MANIFESTATION ->
          Optional.of(source);
      case DEPLOYMENT -> Optional.of(target);
      case CONTROL_FLOW, OBJECT_FLOW ->
          Optional.ofNullable(state.snapshot().elements().get(source))
              .filter(e -> UmlRules.ACTIVITY_NODES.contains(e.kind()))
              .map(Element::ownerId);
      case TRANSITION ->
          StateMachines.transitionOwner(
              ComponentRules.lookup(state.snapshot(), state.index()), source, target);
      case MESSAGE ->
          state.snapshot().elements().get(source) instanceof Lifeline s
                  && state.snapshot().elements().get(target) instanceof Lifeline t
                  && s.ownerId().equals(t.ownerId())
              ? Optional.of(s.ownerId())
              : Optional.empty();
      case CONNECTOR ->
          ComponentRules.connectorOwner(
              ComponentRules.lookup(state.snapshot(), state.index()), source, target);
      default -> Optional.of(ModelActions.enclosingContainer(state, source));
    };
  }

  /** Why no component can own a connector between two elements. */
  static String connectorScopeMessage(ModelState state, UUID source, UUID target) {
    return "A connector joins ports and parts inside one component: the ports of a component, the"
        + " components it owns (its parts) and their ports. '"
        + Labels.ref(state, source)
        + "' and '"
        + Labels.ref(state, target)
        + "' are not both inside one component (two ports of the same component cannot be"
        + " connected either).";
  }

  /**
   * Creates a relationship between the elements of two node views and its edge; one undo step. The
   * owner follows {@link #relationshipOwner}.
   *
   * @return the new edge's ID, or null if rejected
   */
  UUID connect(UUID diagramId, DiagramTool tool, UUID sourceNode, UUID targetNode) {
    return connect(diagramId, tool, sourceNode, targetNode, null);
  }

  /**
   * As {@link #connect(UUID, DiagramTool, UUID, UUID)}; a message goes where it is drawn ({@code
   * at}, the press point): among the fragments of the innermost operand band at that height, after
   * the ones above it (at the end of its interaction when {@code at} is null).
   */
  UUID connect(UUID diagramId, DiagramTool tool, UUID sourceNode, UUID targetNode, Pt at) {
    var state = workspace().state();
    if (state == null || !tool.createsEdge()) return null;
    var source = state.snapshot().nodes().get(sourceNode);
    var target = state.snapshot().nodes().get(targetNode);
    if (source == null || target == null) return null;
    var owner =
        relationshipOwner(state, tool.kind, source.elementId(), target.elementId()).orElse(null);
    if (owner == null) {
      if (tool.kind == ElementKind.CONNECTOR)
        actions
            .dialogs()
            .error(
                "Cannot create connector",
                connectorScopeMessage(state, source.elementId(), target.elementId()));
      else
        actions
            .dialogs()
            .error(
                "Cannot create " + tool.label.toLowerCase(Locale.ROOT),
                switch (tool.kind) {
                  case TRANSITION ->
                      "A transition joins two vertices of one state machine: states, final states"
                          + " and pseudostates.";
                  case MESSAGE -> "A message joins two lifelines of one interaction.";
                  default ->
                      "A flow joins two nodes of one activity: actions, control nodes and object"
                          + " nodes.";
                });
      return null;
    }
    Placement placement = null;
    if (tool.kind == ElementKind.MESSAGE && at != null) {
      var sequence =
          DiagramScene.of(state.snapshot(), state.index(), diagramId).sequence().orElse(null);
      if (sequence != null) {
        var insertion = sequence.insertionAt(owner, at.y());
        owner = insertion.ownerId();
        placement = placement(insertion);
      }
    }
    var relationshipId = UUID.randomUUID();
    var edgeId = UUID.randomUUID();
    var result =
        run(
            "Cannot create " + tool.label.toLowerCase(Locale.ROOT),
            "Create " + tool.label,
            List.of(
                new CreateElement(
                    relationshipId,
                    tool.kind,
                    owner,
                    tool.relationshipProperties(source.elementId(), target.elementId()),
                    placement),
                new AddEdge(edgeId, diagramId, relationshipId, sourceNode, targetNode, List.of())));
    if (result.isEmpty()) return null;
    status.accept(
        "Created "
            + tool.label.toLowerCase(Locale.ROOT)
            + " from '"
            + Labels.ref(state, source.elementId())
            + "' to '"
            + Labels.ref(state, target.elementId())
            + "'");
    return edgeId;
  }

  boolean move(Collection<UUID> views, double dx, double dy) {
    if (views.isEmpty()) return false;
    var command = MoveViews.of(views, dx, dy);
    return run("Cannot move", command.label(), List.of(command)).isPresent();
  }

  boolean resize(UUID nodeId, Rect bounds) {
    return run("Cannot resize", "Resize shape", List.of(new SetBounds(nodeId, bounds.toBounds())))
        .isPresent();
  }

  boolean route(UUID edgeId, List<Pt> bends) {
    var command = new SetRoute(edgeId, bends.stream().map(Pt::toPoint).toList());
    return run("Cannot change the route", command.label(), List.of(command)).isPresent();
  }

  boolean style(Collection<UUID> views, Style style) {
    if (views.isEmpty()) return false;
    return run(
            "Cannot set style",
            style.equals(Style.DEFAULT) ? "Reset style" : "Set style",
            views.stream().map(v -> new SetStyle(v, style)).toList())
        .isPresent();
  }

  boolean align(DiagramScene scene, Collection<UUID> views, Arrange.Alignment alignment) {
    var nodes = new HashMap<UUID, Rect>();
    for (var id : views) scene.node(id).ifPresent(n -> nodes.put(n.id(), n.bounds()));
    var aligned = Arrange.align(nodes, alignment);
    if (aligned.isEmpty()) return false;
    return run(
            "Cannot align",
            "Align " + alignment.name().toLowerCase(Locale.ROOT),
            aligned.entrySet().stream()
                .map(e -> new SetBounds(e.getKey(), e.getValue().toBounds()))
                .toList())
        .isPresent();
  }

  /** Removes views (and edges attached to removed nodes); the elements stay in the model. */
  boolean removeFromDiagram(Collection<UUID> views) {
    if (views.isEmpty()) return false;
    var ok =
        run(
                "Cannot remove from diagram",
                views.size() == 1 ? "Remove from diagram" : "Remove " + views.size() + " views",
                List.of(new Delete(new HashSet<>(views))))
            .isPresent();
    if (ok) status.accept("Removed from the diagram; the elements remain in the model");
    return ok;
  }

  /** Deletes the elements shown by {@code views} from the model, after previewing the impact. */
  boolean deleteFromModel(DiagramScene scene, Collection<UUID> views) {
    var elements = new LinkedHashSet<UUID>();
    for (var id : views) {
      scene.node(id).ifPresent(n -> elements.add(n.elementId()));
      scene.edge(id).ifPresent(e -> elements.add(e.elementId()));
    }
    var state = workspace().state();
    if (state == null) return false;
    elements.removeIf(id -> !state.snapshot().elements().containsKey(id));
    if (elements.isEmpty()) return false;
    return actions.delete(elements.stream().map(TreeRef::element).toList());
  }

  boolean exportSvg(DiagramScene scene) {
    var file = chooseExport(scene, ".svg");
    if (file == null) return false;
    try {
      Files.writeString(file, SvgExport.write(scene), StandardCharsets.UTF_8);
    } catch (IOException e) {
      actions.dialogs().error("Export failed", e.getMessage());
      return false;
    }
    status.accept("Exported " + file);
    return true;
  }

  boolean exportPng(DiagramScene scene, Font font) {
    var file = chooseExport(scene, ".png");
    if (file == null) return false;
    try {
      if (!ImageIO.write(DiagramPainter.image(scene, 2, font), "png", file.toFile()))
        throw new IOException("No PNG writer is available");
    } catch (IOException e) {
      actions.dialogs().error("Export failed", e.getMessage());
      return false;
    }
    status.accept("Exported " + file);
    return true;
  }

  private Path chooseExport(DiagramScene scene, String extension) {
    var name = scene.diagram() == null ? "diagram" : scene.diagram().name();
    return actions
        .dialogs()
        .chooseSaveFile(
            "Export diagram as " + extension.substring(1).toUpperCase(Locale.ROOT),
            name.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_"),
            extension);
  }
}
