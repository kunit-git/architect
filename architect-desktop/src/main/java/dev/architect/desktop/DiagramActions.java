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
    var owner = ownerFor(state, diagram, kind);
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
    var result =
        run(
            "Cannot create " + Labels.kind(kind).toLowerCase(Locale.ROOT),
            "Create " + Labels.kind(kind) + " '" + name + "'",
            List.of(
                new CreateElement(elementId, kind, owner, Map.of("name", name), null),
                AddNode.defaultSize(
                    nodeId,
                    diagramId,
                    elementId,
                    Point.of(Arrange.snap(at.x()), Arrange.snap(at.y())))));
    if (result.isEmpty()) return null;
    status.accept(
        "Created "
            + Labels.kind(kind).toLowerCase(Locale.ROOT)
            + " '"
            + name
            + "' in '"
            + Labels.ref(result.get().state(), owner)
            + "'");
    return nodeId;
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
   * generalizations, realizations and usages are owned by their source; connectors by the component
   * whose ports or parts they join; dependencies and associations by the nearest package containing
   * the source. Empty if no element may own it.
   */
  static Optional<UUID> relationshipOwner(
      ModelState state, ElementKind kind, UUID source, UUID target) {
    return switch (kind) {
      case GENERALIZATION, INTERFACE_REALIZATION, USAGE -> Optional.of(source);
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
    var state = workspace().state();
    if (state == null || !tool.createsEdge()) return null;
    var source = state.snapshot().nodes().get(sourceNode);
    var target = state.snapshot().nodes().get(targetNode);
    if (source == null || target == null) return null;
    var owner =
        relationshipOwner(state, tool.kind, source.elementId(), target.elementId()).orElse(null);
    if (owner == null) {
      actions
          .dialogs()
          .error(
              "Cannot create connector",
              connectorScopeMessage(state, source.elementId(), target.elementId()));
      return null;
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
                    null),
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
