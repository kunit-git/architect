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
   * are skipped; elements already shown are not added again unless {@code another} is set. On an
   * activity diagram an operation is not shown itself: each adds a new call operation action that
   * calls it, named after it, where {@link #activityPlacement} puts content (ADR 0008 §12). On a
   * sequence diagram an object is not shown itself either: each adds a new lifeline of the
   * diagram's interaction that represents it, with its head level with the others (§13). On an
   * activity diagram an object, class, component or actor is shown as a swimlane, and only flows
   * are drawn between shapes (§14). An element dropped on a shape of an element that contains it is
   * drawn inside that shape, which grows to hold it; its contents are not added with it.
   *
   * @return the views to select: new nodes and existing views of elements already shown
   */
  List<UUID> addElements(UUID diagramId, Collection<UUID> elementIds, Pt at, boolean another) {
    return addElements(diagramId, elementIds, at, another, null);
  }

  /**
   * As {@link #addElements(UUID, Collection, Pt, boolean)}; with {@code into} set, the elements
   * that node view may hold are drawn inside it, wherever {@code at} is.
   */
  private List<UUID> addElements(
      UUID diagramId, Collection<UUID> elementIds, Pt at, boolean another, UUID into) {
    var state = workspace().state();
    if (state == null) return List.of();
    var snapshot = state.snapshot();
    var index = state.index();
    var scene = DiagramScene.of(snapshot, index, diagramId);
    var lookup = ComponentRules.lookup(snapshot, index);
    var occupied = new ArrayList<Rect>();
    scene.nodes().forEach(n -> occupied.add(n.bounds()));
    // Shapes receiving nested views: what is already inside each, and what is added.
    var inside = new LinkedHashMap<UUID, List<Rect>>();
    var added = new LinkedHashMap<UUID, List<Rect>>();
    var select = new ArrayList<UUID>();
    var commands = new ArrayList<Command>();
    var newNodes = new LinkedHashMap<UUID, DiagramNode>();
    int skipped = 0;
    var position = at;
    var diagram = scene.diagram();
    int calls = 0;
    int lifelines = 0;
    for (var id : new LinkedHashSet<>(elementIds)) {
      var element = snapshot.elements().get(id);
      if (element instanceof InstanceSpecification instance
          && diagram.kind() == DiagramKind.SEQUENCE_DIAGRAM) {
        var interaction = interactionAt(state, scene, position).orElse(null);
        if (interaction == null) {
          skipped++;
          continue;
        }
        var lifelineId = UUID.randomUUID();
        commands.add(
            new CreateElement(
                lifelineId,
                ElementKind.LIFELINE,
                interaction,
                Map.of("instanceId", instance.id()),
                null));
        var lifeline =
            new Lifeline(lifelineId, interaction, "", null, instance.id(), "", Extensions.NONE);
        var size = Notation.defaultSize(Notation.node(snapshot, index, lifeline));
        // Heads line up with the interaction's other lifelines, in a free column.
        double top = Double.POSITIVE_INFINITY;
        for (var n : scene.nodes())
          if (n.kind() == ElementKind.LIFELINE
              && snapshot.elements().get(n.elementId()) instanceof Lifeline l
              && l.ownerId().equals(interaction))
            top = Math.min(top, snapshot.nodes().get(n.id()).bounds().y().doubleValue());
        double y = top == Double.POSITIVE_INFINITY ? Arrange.snap(position.y()) : top;
        var bounds = new Rect(Arrange.snap(position.x()), y, size.width(), size.height());
        for (boolean moved = true; moved; ) {
          moved = false;
          for (var other : occupied)
            if (other.intersects(new Rect(bounds.x(), other.y(), bounds.width(), other.height()))) {
              bounds =
                  new Rect(
                      Arrange.snap(other.maxX() + Arrange.GAP), y, bounds.width(), bounds.height());
              moved = true;
            }
        }
        occupied.add(bounds);
        select.add(addNode(commands, newNodes, diagramId, lifelineId, null, bounds.toBounds()));
        position = new Pt(bounds.maxX() + Arrange.GAP, bounds.y());
        lifelines++;
        continue;
      }
      if (element instanceof UmlOperation operation
          && diagram.kind() == DiagramKind.ACTIVITY_DIAGRAM) {
        var placement =
            activityPlacement(state, diagram, ElementKind.CALL_OPERATION_ACTION, position);
        var actionId = UUID.randomUUID();
        var properties = new LinkedHashMap<String, Object>();
        properties.put("name", operation.name());
        properties.put("operationId", operation.id());
        if (placement.partition() != null) properties.put("partitionId", placement.partition());
        if (placement.responsible() != null)
          properties.put("responsibleId", placement.responsible());
        commands.add(
            new CreateElement(
                actionId, ElementKind.CALL_OPERATION_ACTION, placement.owner(), properties, null));
        var action =
            new CallOperationAction(
                actionId,
                placement.owner(),
                operation.name(),
                operation.id(),
                placement.partition(),
                placement.responsible(),
                "",
                Extensions.NONE);
        var size = Notation.defaultSize(Notation.node(snapshot, index, action, diagram.kind()));
        var containers =
            ViewNesting.containers(
                lookup, placement.owner(), placement.partition(), placement.responsible());
        var parent = parentFor(scene, containers, at, into);
        var bounds = place(scene, parent, position, size, occupied, inside, added);
        select.add(
            addNode(
                commands,
                newNodes,
                diagramId,
                actionId,
                parent,
                scene.stored(parent, bounds).toBounds()));
        if (parent == null) position = new Pt(bounds.maxX() + Arrange.GAP, bounds.y());
        calls++;
        continue;
      }
      if (element == null || !UmlRules.NODE_ELEMENTS.contains(element.kind())) {
        skipped++;
        continue;
      }
      var existing = scene.viewsOf(id).stream().filter(v -> scene.node(v).isPresent()).toList();
      if (!existing.isEmpty() && !another) {
        select.add(existing.getFirst());
        continue;
      }
      var size = Notation.defaultSize(Notation.node(snapshot, index, element, diagram.kind()));
      var parent = parentFor(scene, ViewNesting.containers(lookup, element), at, into);
      var bounds = place(scene, parent, position, size, occupied, inside, added);
      var nodeId =
          addNode(
              commands, newNodes, diagramId, id, parent, scene.stored(parent, bounds).toBounds());
      select.add(nodeId);
      if (parent == null) position = new Pt(bounds.maxX() + Arrange.GAP, bounds.y());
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
            // A port shares its component view's frame.
            addNode(
                commands,
                newNodes,
                diagramId,
                port.id(),
                parent,
                scene.stored(parent, portBounds).toBounds());
          }
      }
    }
    if (skipped > 0)
      status.accept(
          skipped
              + " item(s) cannot be shown as diagram nodes (members and relationships are shown"
              + " inside or between shapes)");
    if (commands.isEmpty()) return select;
    // Shapes grow to hold what was put inside them, and the shapes they are in grow to hold them.
    var grown = new LinkedHashMap<UUID, Rect>();
    for (var entry : added.entrySet()) {
      var holder = entry.getKey();
      Collection<Rect> inner = entry.getValue();
      while (holder != null) {
        var current = grown.getOrDefault(holder, scene.node(holder).orElseThrow().bounds());
        var enlarged = Arrange.enclosing(current, inner);
        if (enlarged.equals(current)) break;
        grown.put(holder, enlarged);
        inner = List.of(enlarged);
        holder = scene.parent(holder).orElse(null);
      }
    }
    for (var entry : grown.entrySet()) {
      var before = scene.node(entry.getKey()).orElseThrow().bounds();
      if (!entry.getValue().toBounds().equals(before.toBounds()))
        commands.add(
            new SetBounds(
                entry.getKey(),
                scene
                    .stored(scene.parent(entry.getKey()).orElse(null), entry.getValue())
                    .toBounds()));
    }
    var nodes = new HashMap<UUID, DiagramNode>();
    for (var viewId : index.diagramViews(diagramId))
      Optional.ofNullable(snapshot.nodes().get(viewId)).ifPresent(n -> nodes.put(n.id(), n));
    nodes.putAll(newNodes);
    var drawn = new HashSet<UUID>();
    for (var edge : scene.edges()) drawn.add(edge.elementId());
    for (var p : Connections.missingEdges(snapshot, index, nodes, newNodes.keySet(), drawn))
      // Lanes are not joined by their classifiers' relationships: only flows are drawn there.
      if (diagram.kind() != DiagramKind.ACTIVITY_DIAGRAM
          || snapshot.elements().get(p.relationshipId()) instanceof ActivityEdge)
        commands.add(
            new AddEdge(
                null,
                diagramId,
                p.relationshipId(),
                p.sourceNodeId(),
                p.targetNodeId(),
                List.of()));
    var label =
        calls == newNodes.size()
            ? calls == 1 ? "Create call operation action" : "Create " + calls + " call actions"
            : lifelines == newNodes.size()
                ? lifelines == 1 ? "Create lifeline" : "Create " + lifelines + " lifelines"
                : newNodes.size() == 1
                    ? "Add '"
                        + snapshot
                            .elements()
                            .get(newNodes.values().iterator().next().elementId())
                            .label()
                        + "' to diagram"
                    : "Add " + newNodes.size() + " elements to diagram";
    return run("Cannot add to diagram", label, commands).isPresent() ? select : List.of();
  }

  /**
   * The shape a view added at {@code at} is drawn inside: {@code into} when it may hold the
   * element, else (without {@code into}) the innermost shape at {@code at} that may; null for none.
   */
  private static UUID parentFor(DiagramScene scene, Set<UUID> containers, Pt at, UUID into) {
    if (into == null) return containerViewAt(scene, containers, at, Set.of());
    return scene.node(into).filter(n -> containers.contains(n.elementId())).isPresent()
        ? into
        : null;
  }

  /**
   * Diagram bounds for a new view of {@code size}: free space near {@code position} on the diagram,
   * or inside shape {@code parent} next to what is already inside it. Records the bounds in {@code
   * occupied}, and for a parent in {@code inside} and {@code added}.
   */
  private static Rect place(
      DiagramScene scene,
      UUID parent,
      Pt position,
      Rect size,
      List<Rect> occupied,
      Map<UUID, List<Rect>> inside,
      Map<UUID, List<Rect>> added) {
    Rect bounds;
    if (parent == null) {
      var free = Arrange.freePosition(position, size, occupied);
      bounds = new Rect(free.x(), free.y(), size.width(), size.height());
    } else {
      var frame = scene.node(parent).orElseThrow().bounds();
      var taken =
          inside.computeIfAbsent(
              parent,
              p ->
                  new ArrayList<>(
                      scene.nested(p).stream()
                          .map(id -> scene.node(id).orElseThrow().bounds())
                          .toList()));
      var free = Arrange.freePositionInside(frame, position, size, taken);
      bounds = new Rect(free.x(), free.y(), size.width(), size.height());
      taken.add(bounds);
      added.computeIfAbsent(parent, p -> new ArrayList<>()).add(bounds);
    }
    occupied.add(bounds);
    return bounds;
  }

  /**
   * The innermost node view at {@code at} that may hold a view of an element with {@code
   * containers} ({@link ViewNesting#containers}), skipping {@code excluded}; null for none, and on
   * a sequence diagram.
   */
  static UUID containerViewAt(DiagramScene scene, Set<UUID> containers, Pt at, Set<UUID> excluded) {
    if (scene.diagram() == null || !ViewNesting.allowed(scene.diagram().kind())) return null;
    for (var n : scene.nodes().reversed())
      if (!excluded.contains(n.id())
          && n.bounds().contains(at)
          && containers.contains(n.elementId())) return n.id();
    return null;
  }

  /**
   * A default-sized view of a new element at {@code at} (snapped to the grid), drawn inside the
   * innermost shape there that may hold an element with {@code containers}.
   */
  private static AddNode nodeAt(
      DiagramScene scene, UUID nodeId, UUID elementId, Set<UUID> containers, Pt at) {
    var parent = containerViewAt(scene, containers, at, Set.of());
    var p = scene.stored(parent, new Rect(Arrange.snap(at.x()), Arrange.snap(at.y()), 1, 1));
    return AddNode.defaultSize(
        nodeId, scene.diagram().id(), elementId, parent, Point.of(p.x(), p.y()));
  }

  /**
   * The contents of the element node view {@code nodeId} shows ({@link ViewNesting#contents}) that
   * the diagram does not show yet, in tree order; empty on a sequence diagram.
   */
  List<Element> hiddenContents(DiagramScene scene, UUID nodeId) {
    var state = workspace().state();
    var node = scene.node(nodeId).orElse(null);
    if (state == null
        || node == null
        || scene.diagram() == null
        || !ViewNesting.allowed(scene.diagram().kind())) return List.of();
    var element = state.snapshot().elements().get(node.elementId());
    if (element == null) return List.of();
    var lookup = ComponentRules.lookup(state.snapshot(), state.index());
    return ViewNesting.contents(lookup, element).stream()
        .filter(e -> scene.viewsOf(e.id()).stream().noneMatch(v -> scene.node(v).isPresent()))
        .toList();
  }

  /**
   * Draws elements inside node view {@code nodeId}, which grows to hold them; one undo step. Only
   * elements its element contains are added ({@link ViewNesting}).
   *
   * @return the new views
   */
  List<UUID> showContents(UUID diagramId, UUID nodeId, Collection<UUID> elementIds) {
    var state = workspace().state();
    if (state == null) return List.of();
    var scene = DiagramScene.of(state.snapshot(), state.index(), diagramId);
    var node = scene.node(nodeId).orElse(null);
    if (node == null) return List.of();
    var lookup = ComponentRules.lookup(state.snapshot(), state.index());
    var nested =
        elementIds.stream()
            .map(state.snapshot().elements()::get)
            .filter(Objects::nonNull)
            .filter(e -> ViewNesting.containers(lookup, e).contains(node.elementId()))
            .map(Element::id)
            .toList();
    if (nested.isEmpty()) return List.of();
    var at = new Pt(node.bounds().x(), node.bounds().y());
    return addElements(diagramId, nested, at, false, nodeId);
  }

  /** Adds a view to both the transaction and the nodes used to discover existing relationships. */
  private static UUID addNode(
      List<Command> commands,
      Map<UUID, DiagramNode> nodes,
      UUID diagramId,
      UUID elementId,
      UUID parentId,
      Bounds bounds) {
    var id = UUID.randomUUID();
    commands.add(new AddNode(id, diagramId, elementId, parentId, bounds));
    nodes.put(
        id,
        new DiagramNode(
            id,
            diagramId,
            elementId,
            parentId,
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
    if (diagram.kind() == DiagramKind.SEQUENCE_DIAGRAM && kind == ElementKind.INTERACTION) {
      actions
          .dialogs()
          .error("Cannot add interaction", "The diagram itself is the interaction frame.");
      return null;
    }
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
    if (diagram.kind() == DiagramKind.ACTIVITY_DIAGRAM && UmlRules.ACTIVITY_NODES.contains(kind))
      return createActivityContent(diagram, kind, at);
    if (diagram.kind() == DiagramKind.STATE_MACHINE_DIAGRAM
        && (UmlRules.VERTICES.contains(kind) || kind == ElementKind.REGION))
      return createStateMachineContent(diagram, kind, preset, at);
    if (kind == ElementKind.LIFELINE || kind == ElementKind.COMBINED_FRAGMENT)
      return createInteractionContent(diagram, kind, preset, at);
    // Drawn inside a shape whose element can own it (a package, component, class, node…), it
    // belongs to that element; else to the diagram's owner or its nearest package.
    var owner =
        ownerAt(state, diagramId, kind, at)
            .orElseGet(
                () ->
                    kind == ElementKind.ACTIVITY
                        ? activityOwnerAt(state, diagram, at)
                        : ownerFor(state, diagram, kind));
    // On a deployment diagram a node drawn inside a node is nested in it, an artifact deployed to
    // it.
    var target =
        diagram.kind() == DiagramKind.DEPLOYMENT_DIAGRAM
            ? deploymentTargetAt(state, diagramId, at)
            : Optional.<UUID>empty();
    UUID deployTo = null;
    if (target.isPresent() && UmlRules.DEPLOYMENT_TARGETS.contains(kind)) owner = target.get();
    else if (target.isPresent() && kind == ElementKind.ARTIFACT) deployTo = target.get();
    // Objects may be anonymous (":Order"), so their name may be left empty.
    boolean anonymous = !UmlRules.requiresName(kind);
    var name =
        actions
            .dialogs()
            .askText(
                "New " + Labels.kind(kind).toLowerCase(Locale.ROOT),
                Labels.kind(kind)
                    + " name (in '"
                    + Labels.ref(state, owner)
                    + (anonymous ? "'; leave empty for an anonymous one):" : "'):"),
                anonymous ? "" : actions.defaultName(owner, kind));
    if (name == null) return null;
    if (anonymous) name = name.strip();
    var named = name.isEmpty() ? "" : " '" + name + "'";
    var elementId = UUID.randomUUID();
    var nodeId = UUID.randomUUID();
    var commands = new ArrayList<Command>();
    commands.add(new CreateElement(elementId, kind, owner, Map.of("name", name), null));
    if (deployTo != null)
      commands.add(
          new CreateElement(
              null, ElementKind.DEPLOYMENT, elementId, Map.of("locationId", deployTo), null));
    var scene = DiagramScene.of(state.snapshot(), state.index(), diagramId);
    var lookup = ComponentRules.lookup(state.snapshot(), state.index());
    commands.add(nodeAt(scene, nodeId, elementId, ViewNesting.containers(lookup, owner, null), at));
    var result =
        run(
            "Cannot create " + Labels.kind(kind).toLowerCase(Locale.ROOT),
            "Create " + Labels.kind(kind) + named,
            commands);
    if (result.isEmpty()) return null;
    status.accept(
        "Created "
            + Labels.kind(kind).toLowerCase(Locale.ROOT)
            + named
            + " in '"
            + Labels.ref(result.get().state(), owner)
            + "'"
            + (deployTo == null
                ? ""
                : ", deployed to '" + Labels.ref(result.get().state(), deployTo) + "'"));
    return nodeId;
  }

  /**
   * Creates an activity node on an activity diagram with a node view at {@code at}; one undo step.
   * {@link #activityPlacement} decides its owner and, from the lane it is drawn in, the element
   * responsible for it (ADR 0008 §14). Control nodes are created unnamed, without asking.
   *
   * @return the new node's ID, or null if cancelled or rejected
   */
  private UUID createActivityContent(Diagram diagram, ElementKind kind, Pt at) {
    var state = workspace().state();
    var placement = activityPlacement(state, diagram, kind, at);
    var what = Labels.kind(kind).toLowerCase(Locale.ROOT);
    var owner = placement.owner();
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
    if (placement.partition() != null) properties.put("partitionId", placement.partition());
    if (placement.responsible() != null) properties.put("responsibleId", placement.responsible());
    var elementId = UUID.randomUUID();
    var nodeId = UUID.randomUUID();
    var label = "Create " + Labels.kind(kind) + (name == null ? "" : " '" + name + "'");
    var scene = DiagramScene.of(state.snapshot(), state.index(), diagram.id());
    var containers =
        ViewNesting.containers(
            ComponentRules.lookup(state.snapshot(), state.index()),
            owner,
            placement.partition(),
            placement.responsible());
    var result =
        run(
            "Cannot create " + what,
            label,
            List.of(
                new CreateElement(elementId, kind, owner, properties, null),
                nodeAt(scene, nodeId, elementId, containers, at)));
    if (result.isEmpty()) return null;
    status.accept(
        "Created "
            + what
            + (name == null ? "" : " '" + name + "'")
            + " in '"
            + Labels.ref(result.get().state(), owner)
            + "'"
            + (placement.responsible() == null
                ? ""
                : ", executed by '"
                    + Labels.ref(result.get().state(), placement.responsible())
                    + "'"));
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
    // A first region created in this step has no view: the vertex is drawn in its container.
    var nestedIn =
        kind != ElementKind.REGION && placement.get().region() != null
            ? placement.get().region()
            : placement.get().container();
    var scene = DiagramScene.of(state.snapshot(), state.index(), diagram.id());
    var containers =
        ViewNesting.containers(
            ComponentRules.lookup(state.snapshot(), state.index()), nestedIn, null);
    commands.add(nodeAt(scene, nodeId, elementId, containers, at));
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
   * §11). Both belong to the diagram's interaction (or the only interaction on a legacy diagram). A
   * lifeline asks for its name (empty for an anonymous one) and is placed with its head level with
   * the other lifelines' heads; a combined fragment ({@code preset} holds its operator) is created
   * with its first operand, among the fragments of the innermost operand at that height, after the
   * ones above it.
   *
   * @return the new node's ID, or null if cancelled or rejected
   */
  UUID createInteractionContent(
      Diagram diagram, ElementKind kind, Map<String, Object> preset, Pt at) {
    var state = workspace().state();
    var what = Labels.kind(kind).toLowerCase(Locale.ROOT);
    var scene = DiagramScene.of(state.snapshot(), state.index(), diagram.id());
    var interaction = interactionAt(state, scene, at);
    var commands = new ArrayList<Command>();
    if (interaction.isEmpty()) {
      // Older empty diagrams acquire their interaction with the first content edit.
      var owner = state.snapshot().elements().get(diagram.ownerId());
      while (!UmlRules.allowedOwners(ElementKind.INTERACTION).contains(owner.kind()))
        owner = state.snapshot().elements().get(owner.ownerId());
      var id = UUID.randomUUID();
      commands.add(
          new CreateElement(
              id, ElementKind.INTERACTION, owner.id(), Map.of("name", diagram.name()), null));
      commands.add(Move.to(diagram.id(), id));
      interaction = Optional.of(id);
    }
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
                      + (state.snapshot().elements().containsKey(container)
                          ? Labels.ref(state, container)
                          : diagram.name())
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
   * The diagram's interaction, falling back to the single interaction shown on a legacy diagram.
   */
  static Optional<UUID> interactionAt(ModelState state, DiagramScene scene, Pt at) {
    if (scene.diagram() == null) return Optional.empty();
    if (state.snapshot().elements().get(scene.diagram().ownerId()) instanceof UmlInteraction i)
      return Optional.of(i.id());
    var shown = new TreeSet<UUID>();
    var lookup = ComponentRules.lookup(state.snapshot(), state.index());
    for (var id : state.index().diagramViews(scene.diagram().id())) {
      var node = state.snapshot().nodes().get(id);
      if (node != null) Interactions.interactionOf(lookup, node.elementId()).ifPresent(shown::add);
    }
    return shown.size() == 1 ? Optional.of(shown.first()) : Optional.empty();
  }

  /** A command placement for a sequence diagram insertion point. */
  static Placement placement(SequenceLayout.Insertion insertion) {
    if (insertion.afterId() != null) return Placement.after(insertion.afterId());
    if (insertion.beforeId() != null) return Placement.before(insertion.beforeId());
    return Placement.END;
  }

  /**
   * Where activity content created at a point goes: its owner, the (legacy) partition it is in or
   * null, and the object, class, component or actor responsible for it (the lane it is drawn in) or
   * null.
   */
  record ActivityPlacement(UUID owner, UUID partition, UUID responsible) {}

  /**
   * The placement of activity content of {@code kind} created at {@code at} on an activity diagram
   * (ADR 0008 §14): the topmost lane containing the point names the element responsible for it; it
   * is owned by the topmost activity (or legacy partition's activity) shape there, else by the
   * diagram's owner or its nearest package. The lane never decides the owner.
   */
  static ActivityPlacement activityPlacement(
      ModelState state, Diagram diagram, ElementKind kind, Pt at) {
    var scene = DiagramScene.of(state.snapshot(), state.index(), diagram.id());
    var lookup = ComponentRules.lookup(state.snapshot(), state.index());
    UUID responsible = null;
    for (var n : scene.nodes().reversed()) {
      if (!n.bounds().contains(at) || n.kind() == null) continue;
      if (responsible == null && UmlRules.LANE_KINDS.contains(n.kind()))
        responsible = n.elementId();
      if (n.kind() == ElementKind.ACTIVITY_PARTITION) {
        var activity = Activities.activityOf(lookup, n.elementId());
        if (activity.isPresent())
          return new ActivityPlacement(activity.get(), n.elementId(), responsible);
      }
      if (n.kind() == ElementKind.ACTIVITY)
        return new ActivityPlacement(n.elementId(), null, responsible);
    }
    return new ActivityPlacement(ownerFor(state, diagram, kind), null, responsible);
  }

  /**
   * The owner of an activity created at {@code at}: the topmost activity shape containing that
   * point, whose nested activity it is; else the diagram's owner or its nearest package, though not
   * the diagram's activity itself.
   */
  static UUID activityOwnerAt(ModelState state, Diagram diagram, Pt at) {
    var scene = DiagramScene.of(state.snapshot(), state.index(), diagram.id());
    for (var n : scene.nodes().reversed())
      if (n.kind() == ElementKind.ACTIVITY && n.bounds().contains(at)) return n.elementId();
    return state.snapshot().elements().get(diagram.ownerId()) instanceof UmlActivity
        ? ModelActions.enclosingContainer(state, diagram.ownerId())
        : ownerFor(state, diagram, ElementKind.ACTIVITY);
  }

  /**
   * The owner of an element of {@code kind} created at {@code at}: the element of the topmost shape
   * containing that point that may own it (a package, component, class or node, the subject of a
   * use case); empty when there is none.
   */
  static Optional<UUID> ownerAt(ModelState state, UUID diagramId, ElementKind kind, Pt at) {
    var scene = DiagramScene.of(state.snapshot(), state.index(), diagramId);
    return scene.nodes().reversed().stream()
        .filter(n -> n.kind() != null && UmlRules.canOwn(n.kind(), kind))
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
      at =
          Ports.slot(
              scene.node(componentNode).orElseThrow().bounds(),
              scene.attachedPorts(componentNode).size());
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
   * The owner of a relationship of {@code kind} from {@code source} to {@code target}: its source
   * (ADR 0009), when the two may be joined: flows join nodes of one activity ({@link
   * Activities#canConnect}), transitions vertices of one state machine ({@link
   * StateMachines#transitionOwner}), messages lifelines of one interaction, and connectors ports or
   * parts inside one component ({@link ComponentRules#connectorOwner}). Empty if they may not.
   */
  static Optional<UUID> relationshipOwner(
      ModelState state, ElementKind kind, UUID source, UUID target) {
    var lookup = ComponentRules.lookup(state.snapshot(), state.index());
    boolean joinable =
        switch (kind) {
          case CONTROL_FLOW, OBJECT_FLOW -> canFlow(state, source, target);
          case TRANSITION -> StateMachines.transitionOwner(lookup, source, target).isPresent();
          case MESSAGE -> messageInteraction(state, source, target).isPresent();
          case CONNECTOR -> ComponentRules.connectorOwner(lookup, source, target).isPresent();
          default -> true;
        };
    return joinable ? Optional.of(source) : Optional.empty();
  }

  /** Whether a flow may join two activity nodes: both in one activity, or both outside one. */
  static boolean canFlow(ModelState state, UUID source, UUID target) {
    var s = state.snapshot().elements().get(source);
    var t = state.snapshot().elements().get(target);
    return s != null
        && t != null
        && UmlRules.FLOW_ENDS.contains(s.kind())
        && UmlRules.FLOW_ENDS.contains(t.kind())
        && Activities.canConnect(ComponentRules.lookup(state.snapshot(), state.index()), s, t);
  }

  /** The interaction whose lifelines a message from {@code source} to {@code target} joins. */
  static Optional<UUID> messageInteraction(ModelState state, UUID source, UUID target) {
    return state.snapshot().elements().get(source) instanceof Lifeline s
            && state.snapshot().elements().get(target) instanceof Lifeline t
            && s.ownerId().equals(t.ownerId())
        ? Optional.of(s.ownerId())
        : Optional.empty();
  }

  /**
   * The association a new link between two objects is an instance of: the only association whose
   * ends their classifiers may play (ADR 0008 §13); empty when there is none or more than one.
   */
  static Optional<UUID> linkAssociation(ModelState state, UUID source, UUID target) {
    var candidates =
        Instances.associations(
            ComponentRules.lookup(state.snapshot(), state.index()),
            state.snapshot().elements().values(),
            source,
            target);
    return candidates.size() == 1 ? Optional.of(candidates.getFirst().id()) : Optional.empty();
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
                      "A flow joins two actions, activities, control nodes or object nodes of one"
                          + " activity, or two that are both outside activities.";
                });
      return null;
    }
    Placement placement = null;
    UUID enclosing = null;
    if (tool.kind == ElementKind.MESSAGE) {
      enclosing = messageInteraction(state, source.elementId(), target.elementId()).orElseThrow();
      var sequence =
          at == null
              ? null
              : DiagramScene.of(state.snapshot(), state.index(), diagramId).sequence().orElse(null);
      if (sequence != null) {
        var insertion = sequence.insertionAt(enclosing, at.y());
        enclosing = insertion.ownerId();
        placement = placement(insertion);
      }
    }
    var properties = tool.relationshipProperties(source.elementId(), target.elementId());
    if (enclosing != null) properties.put("enclosingId", enclosing);
    if (tool.kind == ElementKind.LINK)
      linkAssociation(state, source.elementId(), target.elementId())
          .ifPresent(a -> properties.put("associationId", a));
    var relationshipId = UUID.randomUUID();
    var edgeId = UUID.randomUUID();
    var result =
        run(
            "Cannot create " + tool.label.toLowerCase(Locale.ROOT),
            "Create " + tool.label,
            List.of(
                new CreateElement(relationshipId, tool.kind, owner, properties, placement),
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

  /**
   * Moves views by an offset; one undo step. A moved shape whose center ends up inside a shape of
   * an element that contains it is drawn inside that shape from then on (the innermost such shape),
   * and one moved out of every such shape becomes top-level; what is nested in a moved shape moves
   * with it. An activity node moved into another lane is executed by that lane's element from then
   * on, and one moved out of its lane by nothing. A package, classifier, node or behavior dropped
   * inside the shape of another element that may own it (a package, component, class or node) is
   * moved there in the model too ({@link #movesOwner}).
   */
  boolean move(Collection<UUID> views, double dx, double dy) {
    if (views.isEmpty()) return false;
    var owned = new ArrayList<String>();
    var commands = moveCommands(views, dx, dy, true, owned);
    if (!owned.isEmpty() && workspace().isOpen()) {
      // The engine may refuse the new owner (a connector to the part, a flow, a name rule…): then
      // the shape still moves, its element stays where it is, and the status bar says why.
      try {
        workspace().execute("Move into shape", commands);
        status.accept("Moved " + String.join(", ", owned) + " in the model");
        return true;
      } catch (CommandException e) {
        var kept = moveCommands(views, dx, dy, false, new ArrayList<>());
        var ok = run("Cannot move", kept.getFirst().label(), kept).isPresent();
        if (ok) status.accept("Not moved in the model: " + ModelActions.explain(e));
        return ok;
      }
    }
    var label = commands.size() == 1 ? commands.getFirst().label() : commands.getLast().label();
    return run("Cannot move", label, commands).isPresent();
  }

  /**
   * The commands of {@link #move}: the move, then for each moved shape the shape it is now drawn
   * inside and, with {@code changeOwners}, the owner its element moves to (described in {@code
   * owned}).
   */
  private List<Command> moveCommands(
      Collection<UUID> views, double dx, double dy, boolean changeOwners, List<String> owned) {
    var command = MoveViews.of(views, dx, dy);
    var commands = new ArrayList<Command>();
    commands.add(command);
    var state = workspace().state();
    var diagramId = state == null ? null : diagramOf(state, views);
    if (diagramId == null) return commands;
    var scene = DiagramScene.of(state.snapshot(), state.index(), diagramId);
    var moved = scene.translated(views, dx, dy);
    if (moved.diagram() == null) return commands;
    var carried = moved.withAttachedPorts(views);
    var lookup = ComponentRules.lookup(state.snapshot(), state.index());
    for (var id : new TreeSet<>(views)) {
      var node = moved.node(id).orElse(null);
      if (node == null || moved.host(id).isPresent()) continue;
      // Views nested in another moved view keep their parent.
      if (node.parentId() != null && carried.contains(node.parentId())) continue;
      var element = state.snapshot().elements().get(node.elementId());
      if (element == null) continue;
      var containers = ViewNesting.containers(lookup, element);
      var lane = laneChange(moved, state, element, node, carried);
      if (lane != null) {
        var responsible = lane.orElse(null);
        commands.add(new SetProperty(element.id(), "responsibleId", responsible));
        containers =
            ViewNesting.containers(
                lookup, element.ownerId(), Activities.partition(element), responsible);
        owned.add(
            "'"
                + element.label()
                + (responsible == null
                    ? "' out of its lane"
                    : "' to the lane of '" + Labels.ref(state, responsible) + "'"));
      }
      var target =
          dropTarget(
              moved, lookup, element, containers, node.bounds().center(), carried, changeOwners);
      if (target != null && !containers.contains(moved.node(target).orElseThrow().elementId())) {
        var owner = moved.node(target).orElseThrow().elementId();
        commands.add(new Move(element.id(), owner, null));
        owned.add("'" + element.label() + "' to '" + Labels.ref(state, owner) + "'");
      }
      if (!Objects.equals(target, node.parentId())) commands.add(new SetParent(id, target));
    }
    return commands;
  }

  /**
   * The responsibility an activity node gets when its shape is moved on an activity diagram (ADR
   * 0008 §14): the element of the innermost other lane its center ends up in, or none when it
   * leaves the lane of its responsible element for no lane at all; null for no change (and off
   * activity diagrams, for other elements, and while its responsible element's lane is not shown).
   */
  private static Optional<UUID> laneChange(
      DiagramScene moved,
      ModelState state,
      Element element,
      DiagramScene.NodeShape node,
      Set<UUID> carried) {
    if (moved.diagram().kind() != DiagramKind.ACTIVITY_DIAGRAM
        || !UmlRules.ACTIVITY_NODES.contains(element.kind())) return null;
    var current = Activities.responsible(element);
    UUID lane = null;
    for (var n : moved.nodes().reversed())
      if (!carried.contains(n.id())
          && n.kind() != null
          && UmlRules.LANE_KINDS.contains(n.kind())
          && n.bounds().contains(node.bounds().center())) {
        lane = n.elementId();
        break;
      }
    if (lane != null) return lane.equals(current) ? null : Optional.of(lane);
    var parent = node.parentId() == null ? null : state.snapshot().nodes().get(node.parentId());
    return current != null && parent != null && current.equals(parent.elementId())
        ? Optional.empty()
        : null;
  }

  /**
   * Whether dropping a shape of {@code element} inside a shape of another element that may own it
   * moves it there in the model: for packages, classifiers, nodes, artifacts and behaviors, not for
   * the content of activities, state machines and interactions, whose owner follows from where it
   * is drawn in other ways (partitions, regions, operands), nor for ports.
   */
  static boolean movesOwner(Element element) {
    var kind = element.kind();
    return !(UmlRules.ACTIVITY_NODES.contains(kind)
        || UmlRules.VERTICES.contains(kind)
        || UmlRules.FRAGMENTS.contains(kind)
        || kind == ElementKind.ACTIVITY_PARTITION
        || kind == ElementKind.REGION
        || kind == ElementKind.LIFELINE
        || kind == ElementKind.PORT);
  }

  /**
   * The shape a shape of {@code element} moved to {@code center} is drawn inside: the innermost
   * shape there, other than {@code excluded}, of an element that contains it or, with {@code
   * changeOwners} and when {@link #movesOwner}, that may own it without a cycle; null for none and
   * on sequence diagrams.
   */
  private static UUID dropTarget(
      DiagramScene scene,
      ComponentRules.Lookup lookup,
      Element element,
      Set<UUID> containers,
      Pt center,
      Set<UUID> excluded,
      boolean changeOwners) {
    if (!ViewNesting.allowed(scene.diagram().kind())) return null;
    for (var n : scene.nodes().reversed()) {
      if (excluded.contains(n.id()) || !n.bounds().contains(center) || n.kind() == null) continue;
      if (containers.contains(n.elementId())) return n.id();
      if (changeOwners
          && movesOwner(element)
          && UmlRules.canOwn(n.kind(), element.kind())
          && !n.elementId().equals(element.id())
          && lookup
              .element(n.elementId())
              .map(owner -> !ViewNesting.containers(lookup, owner).contains(element.id()))
              .orElse(false)) return n.id();
    }
    return null;
  }

  /** The diagram the views are on; null when none of them exists. */
  private static UUID diagramOf(ModelState state, Collection<UUID> views) {
    for (var id : views) {
      var node = state.snapshot().nodes().get(id);
      if (node != null) return node.diagramId();
      var edge = state.snapshot().edges().get(id);
      if (edge != null) return edge.diagramId();
    }
    return null;
  }

  /** Sets a node's diagram bounds; a nested node's are stored relative to its parent. */
  boolean resize(UUID nodeId, Rect bounds) {
    var state = workspace().state();
    var node = state == null ? null : state.snapshot().nodes().get(nodeId);
    var stored = bounds;
    if (node != null)
      stored =
          DiagramScene.of(state.snapshot(), state.index(), node.diagramId())
              .stored(node.parentId(), bounds);
    return run("Cannot resize", "Resize shape", List.of(new SetBounds(nodeId, stored.toBounds())))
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
    // Nested shapes first: a parent's new bounds then keep them where they were aligned.
    var order = new HashMap<UUID, Integer>();
    for (var n : scene.nodes()) order.put(n.id(), -order.size());
    return run(
            "Cannot align",
            "Align " + alignment.name().toLowerCase(Locale.ROOT),
            aligned.entrySet().stream()
                .sorted(Comparator.comparing(e -> order.getOrDefault(e.getKey(), 0)))
                .map(
                    e ->
                        new SetBounds(
                            e.getKey(),
                            scene
                                .stored(scene.parent(e.getKey()).orElse(null), e.getValue())
                                .toBounds()))
                .toList())
        .isPresent();
  }

  /** Removes views (and edges attached to removed nodes); the elements stay in the model. */
  boolean removeFromDiagram(Collection<UUID> views) {
    var state = workspace().state();
    if (state == null) return false;
    views = views.stream().filter(id -> !state.snapshot().diagrams().containsKey(id)).toList();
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
      if (scene.isFrame(id)) continue;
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
      if (!ImageIO.write(DiagramPainter.image(scene, 1, font), "png", file.toFile()))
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
