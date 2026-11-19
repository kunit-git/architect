package dev.architect.commands.generic;

import dev.architect.model.Bounds;
import dev.architect.model.Point;
import dev.architect.model.generic.Item;
import dev.architect.model.generic.NodeView;
import dev.architect.profiles.*;
import java.math.BigDecimal;
import java.util.*;

/**
 * Shows an item on a diagram with what it owns and the relationships among what is then drawn
 * (docs/projects.md): the item as a node at {@code position}; each owned element the diagram type
 * may draw inside it (a non-boundary nesting rule), recursively, laid out in a grid inside its
 * parent, which grows to hold them; then every relationship, of this model or of the item's model,
 * whose ends all have views on the diagram and that the diagram can draw as a line, if not drawn
 * yet and touching something placed here. The item may belong to another model of the project: its
 * contents and relationships then come from that model, read-only, and are declared like any
 * foreign view. Nothing of the model's items changes; only views are added.
 */
public record ShowWithContents(UUID diagram, UUID item, Point position) implements Edit {
  static final int PAD = 20;
  static final int HEADER = 40;

  /** Room between shapes for the lines and their labels. */
  static final int COLUMN_GAP = 80;

  static final int ROW_GAP = 40;
  static final int MAX_DEPTH = 6;
  static final int MAX_SHAPES = 200;

  public ShowWithContents {
    Objects.requireNonNull(diagram);
    Objects.requireNonNull(item);
  }

  /** A shape to place: its presentation, size and the shapes inside it. */
  private record Box(
      Item item, Notation.Node notation, double width, double height, List<Box> kids) {}

  @Override
  public void execute(EditScope scope) {
    var d = scope.requireGraphical(diagram);
    var env = scope.env();
    var type = env.diagramType(d.type()).orElse(null);
    var top = scope.requireShown(item);
    if (env.isConnection(top.stereotype())) {
      try {
        new AddEdge(diagram, item).execute(scope);
        return;
      } catch (dev.architect.commands.CommandException e) {
        if (!scope.snapshot().isForeign(item)
            || !(Reject.NO_PRESENTATION.equals(e.code())
                || Reject.EDGE_ENDPOINT_MISSING.equals(e.code()))) throw e;
      }
    }
    var onDiagram = new HashSet<UUID>();
    for (var n : scope.snapshot().nodes().values())
      if (n.diagramId().equals(diagram)) onDiagram.add(n.itemId());
    if (onDiagram.contains(item))
      throw Reject.of(Reject.INVALID_PLACEMENT, "The diagram already shows this element", item);
    var budget = new int[] {MAX_SHAPES};
    var box = box(scope, env, type, top, onDiagram, 0, budget);
    if (box == null) {
      new AddNode(null, diagram, item, null, null, null, position).execute(scope);
      if (env.stereotype(top.stereotype()).isPresent()) connect(scope, env, Set.of(item));
      return;
    }
    var placed = new LinkedHashSet<UUID>();
    var at = position == null ? new Point(BigDecimal.ZERO, BigDecimal.ZERO) : position;
    place(scope, box, null, at.x().doubleValue(), at.y().doubleValue(), placed);
    connect(scope, env, placed);
  }

  private static Box box(
      EditScope scope,
      ProfileEnvironment env,
      DiagramType type,
      Item item,
      Set<UUID> onDiagram,
      int depth,
      int[] budget) {
    var notation = AddNode.defaultPresentation(env, type, item.stereotype()).orElse(null);
    if (notation == null || budget[0]-- <= 0) return null;
    var kids = new ArrayList<Box>();
    if (depth < MAX_DEPTH && type != null)
      for (var child : children(scope, item.id())) {
        if (env.isConnection(child.stereotype()) || onDiagram.contains(child.id())) continue;
        var rule = env.nesting(type, item.stereotype(), child.stereotype());
        if (rule.isEmpty() || rule.get().boundary()) continue;
        var k = box(scope, env, type, child, onDiagram, depth + 1, budget);
        if (k != null) kids.add(k);
      }
    var size = AddNode.size(notation);
    double w = size.width().doubleValue(), h = size.height().doubleValue();
    if (!kids.isEmpty()) {
      int cols = (int) Math.ceil(Math.sqrt(kids.size()));
      int rows = (kids.size() + cols - 1) / cols;
      double cellW = kids.stream().mapToDouble(Box::width).max().orElse(0);
      double cellH = kids.stream().mapToDouble(Box::height).max().orElse(0);
      w = Math.max(w, 2 * PAD + cols * cellW + (cols - 1) * COLUMN_GAP);
      h = Math.max(h, HEADER + rows * cellH + (rows - 1) * ROW_GAP + PAD);
    }
    return new Box(item, notation, w, h, kids);
  }

  /** The items {@code owner} owns: of this model, or of its own model for a foreign item. */
  private static List<Item> children(EditScope scope, UUID owner) {
    if (scope.item(owner).isPresent()) return scope.snapshot().children(owner);
    var out = new ArrayList<Item>();
    for (var f : scope.foreign().all()) if (owner.equals(f.item().ownerId())) out.add(f.item());
    return out;
  }

  private void place(EditScope scope, Box box, UUID parent, double x, double y, Set<UUID> placed) {
    scope.requireShown(box.item().id());
    var id = scope.newId();
    scope.put(
        new NodeView(
            id,
            diagram,
            box.item().id(),
            box.notation().id(),
            parent,
            Bounds.of(x, y, box.width(), box.height()),
            null,
            null));
    scope.created(id);
    placed.add(box.item().id());
    if (box.kids().isEmpty()) return;
    int cols = (int) Math.ceil(Math.sqrt(box.kids().size()));
    double cellW = box.kids().stream().mapToDouble(Box::width).max().orElse(0);
    double cellH = box.kids().stream().mapToDouble(Box::height).max().orElse(0);
    for (int i = 0; i < box.kids().size(); i++)
      place(
          scope,
          box.kids().get(i),
          id,
          PAD + (i % cols) * (cellW + COLUMN_GAP),
          HEADER + (i / cols) * (cellH + ROW_GAP),
          placed);
  }

  /** Lines for the relationships whose ends are now all drawn and that touch a placed item. */
  private void connect(EditScope scope, ProfileEnvironment env, Set<UUID> placed) {
    // Lines already joining the same two shapes, so another one is routed beside them.
    var pairs = new HashMap<Set<UUID>, Integer>();
    for (var e : scope.snapshot().edges().values())
      if (e.diagramId().equals(diagram) && e.hub() == null && e.ends().size() == 2)
        pairs.merge(pair(e), 1, Integer::sum);
    var candidates = new ArrayList<Item>();
    for (var i : scope.snapshot().items()) if (env.isConnection(i.stereotype())) candidates.add(i);
    for (var f : scope.foreign().all())
      if (env.isConnection(f.item().stereotype())) candidates.add(f.item());
    for (var c : candidates) {
      var drawn =
          scope.snapshot().edges().values().stream()
              .anyMatch(e -> e.diagramId().equals(diagram) && e.itemId().equals(c.id()));
      if (drawn) continue;
      var ends = Connections.ends(env, c);
      if (ends.isEmpty() || ends.stream().noneMatch(e -> placed.contains(e.target()))) continue;
      if (ends.stream()
          .anyMatch(e -> Support.viewOf(scope.snapshot(), diagram, e.target()).isEmpty())) continue;
      try {
        var edge = AddEdge.project(scope, diagram, c.id(), null, scope.newId());
        if (edge.hub() == null && edge.ends().size() == 2) {
          int before = pairs.getOrDefault(pair(edge), 0);
          pairs.merge(pair(edge), 1, Integer::sum);
          if (before > 0) edge = beside(scope, edge, before);
        }
        scope.put(edge);
        scope.created(edge.id());
      } catch (dev.architect.commands.CommandException e) {
        // Not drawable on this diagram (no line presentation): left out.
      }
    }
  }

  private static Set<UUID> pair(dev.architect.model.generic.EdgeView e) {
    return Set.copyOf(e.endViews());
  }

  /**
   * {@code edge} routed through a bend point {@code 35 * n} away from the straight line between its
   * two shapes, so the {@code n}-th further line between them and its label stay apart.
   */
  private static dev.architect.model.generic.EdgeView beside(
      EditScope scope, dev.architect.model.generic.EdgeView edge, int n) {
    var s = scope.snapshot();
    var a = centre(s, edge.ends().get(0).viewId());
    var b = centre(s, edge.ends().get(1).viewId());
    if (a == null || b == null) return edge;
    double mx = (a[0] + b[0]) / 2, my = (a[1] + b[1]) / 2, off = 35.0 * n;
    var bend =
        Math.abs(b[0] - a[0]) >= Math.abs(b[1] - a[1])
            ? Point.of(mx, my + off)
            : Point.of(mx + off, my);
    return new dev.architect.model.generic.EdgeView(
        edge.id(),
        edge.diagramId(),
        edge.itemId(),
        edge.presentation(),
        edge.ends(),
        List.of(bend),
        edge.hub(),
        edge.style(),
        edge.extensions(),
        edge.labels());
  }

  private static double[] centre(dev.architect.profiles.model.Snapshot s, UUID view) {
    var n = s.nodes().get(view);
    if (n == null) return null;
    var at = Support.absolute(s, view);
    return new double[] {
      at.x().doubleValue() + n.bounds().width().doubleValue() / 2,
      at.y().doubleValue() + n.bounds().height().doubleValue() / 2
    };
  }

  @Override
  public String label() {
    return "Show with contents";
  }
}
