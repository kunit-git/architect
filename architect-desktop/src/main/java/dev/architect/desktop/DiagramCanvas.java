package dev.architect.desktop;

import dev.architect.commands.ModelState;
import dev.architect.diagrams.*;
import dev.architect.model.ElementKind;
import java.awt.*;
import java.awt.datatransfer.UnsupportedFlavorException;
import java.awt.event.*;
import java.awt.geom.*;
import java.io.IOException;
import java.util.*;
import java.util.List;
import javax.accessibility.*;
import javax.swing.*;

/**
 * The interactive drawing surface of one diagram. It renders the scene derived from the current
 * model state and turns pointer and keyboard gestures into one command each through {@link
 * DiagramActions}: while a shape is dragged, resized or rerouted only a preview scene is painted
 * (Swing coalesces the repaints); the model changes once, when the gesture ends, so one gesture is
 * one undo step and the final position is never lost.
 *
 * <p>Mouse: click selects (Shift or Ctrl toggles), dragging empty space selects by marquee,
 * dragging a selection moves it (snapped to the grid unless Alt is held), corner handles resize a
 * selected shape, bend handles of a selected connector move bend points; double-click a connector
 * to add a bend point, a bend point to remove it, a shape to show its properties. The wheel and
 * scroll bars pan, as does dragging with the middle button; Ctrl+wheel zooms.
 *
 * <p>Keyboard: Tab and Shift+Tab select the next or previous view (Ctrl+Tab leaves the diagram),
 * arrows move the selection by one unit (Shift: one grid step), Delete removes views from the
 * diagram, Shift+Delete deletes their elements from the model, Ctrl+A selects all, Escape cancels
 * the gesture or tool or clears the selection, Enter shows the selection's properties, F2 renames,
 * Shift+F10 opens the context menu.
 */
public final class DiagramCanvas extends JComponent implements Scrollable {
  /** Receives canvas events on the event dispatch thread. */
  public interface Listener {
    default void selectionChanged(DiagramCanvas canvas) {}

    /** Enter or a double-click on a shape: show the element's properties. */
    default void activated(DiagramCanvas canvas, UUID elementId) {}

    default void rename(DiagramCanvas canvas, UUID elementId) {}

    default void contextMenu(DiagramCanvas canvas, int x, int y) {}

    default void toolChanged(DiagramCanvas canvas) {}
  }

  static final double MARGIN = 40;
  static final double MIN_SIZE = 20;
  static final double MIN_ZOOM = 0.25;
  static final double MAX_ZOOM = 4;

  private final UUID diagramId;
  private final DiagramActions actions;
  private final List<Listener> listeners = new ArrayList<>();
  private DiagramScene scene;
  private DiagramScene preview;
  private final LinkedHashSet<UUID> selection = new LinkedHashSet<>();
  private double zoom = 1;
  private double originX, originY;
  private DiagramTool tool = DiagramTool.SELECT;
  private boolean snap = true;
  private Gesture gesture;
  private boolean freeDrag;

  private sealed interface Gesture {}

  private record Move(Pt start, List<UUID> views, Rect lead, Pt offset) implements Gesture {}

  private record Resize(UUID node, int corner, Rect start, Rect current) implements Gesture {}

  private record Bend(UUID edge, int index, List<Pt> bends) implements Gesture {}

  private record Marquee(Pt start, Pt current, Set<UUID> base) implements Gesture {}

  /** Drawing a relationship; {@code start} places a message among the others (ADR 0008 §11). */
  private record Connect(UUID source, Pt start, Pt current) implements Gesture {}

  private record Place(Pt at) implements Gesture {}

  DiagramCanvas(UUID diagramId, DiagramActions actions) {
    this.diagramId = Objects.requireNonNull(diagramId);
    this.actions = Objects.requireNonNull(actions);
    setFocusable(true);
    setOpaque(true);
    setBackground(DiagramPainter.color(Colors.CANVAS));
    setToolTipText("");
    // Tab cycles through views; Ctrl+Tab and Ctrl+Shift+Tab leave the diagram.
    setFocusTraversalKeys(
        KeyboardFocusManager.FORWARD_TRAVERSAL_KEYS,
        Set.of(KeyStroke.getKeyStroke(KeyEvent.VK_TAB, InputEvent.CTRL_DOWN_MASK)));
    setFocusTraversalKeys(
        KeyboardFocusManager.BACKWARD_TRAVERSAL_KEYS,
        Set.of(
            KeyStroke.getKeyStroke(
                KeyEvent.VK_TAB, InputEvent.CTRL_DOWN_MASK | InputEvent.SHIFT_DOWN_MASK)));
    var mouse = new Mouse();
    addMouseListener(mouse);
    addMouseMotionListener(mouse);
    addMouseWheelListener(mouse);
    addFocusListener(
        new FocusAdapter() {
          @Override
          public void focusGained(FocusEvent e) {
            repaint();
          }

          @Override
          public void focusLost(FocusEvent e) {
            repaint();
          }
        });
    bindKeys();
    setTransferHandler(new DropHandler());
    getAccessibleContext().setAccessibleName("Diagram");
  }

  @Override
  public AccessibleContext getAccessibleContext() {
    if (accessibleContext == null)
      accessibleContext =
          new AccessibleJComponent() {
            @Override
            public AccessibleRole getAccessibleRole() {
              return AccessibleRole.CANVAS;
            }
          };
    return accessibleContext;
  }

  public void addListener(Listener listener) {
    listeners.add(Objects.requireNonNull(listener));
  }

  public UUID diagramId() {
    return diagramId;
  }

  /** The scene of the current model state (without gesture previews). */
  public DiagramScene scene() {
    return scene;
  }

  /** What is painted: the gesture preview, if any, else the scene. */
  public DiagramScene shownScene() {
    return preview != null ? preview : scene;
  }

  /** Selected view IDs in selection order. */
  public List<UUID> selection() {
    return List.copyOf(selection);
  }

  /** Element IDs of the selected views, in selection order, without duplicates. */
  public List<UUID> selectedElements() {
    var out = new LinkedHashSet<UUID>();
    for (var id : selection) {
      if (scene.isFrame(id)) continue;
      scene.node(id).ifPresent(n -> out.add(n.elementId()));
      scene.edge(id).ifPresent(e -> out.add(e.elementId()));
    }
    return List.copyOf(out);
  }

  public double zoom() {
    return zoom;
  }

  public DiagramTool tool() {
    return tool;
  }

  public boolean snapToGrid() {
    return snap;
  }

  public void setSnapToGrid(boolean snap) {
    this.snap = snap;
  }

  /** Re-derives the scene from a new model state, keeping the surviving selection. */
  public void update(ModelState state) {
    scene = DiagramScene.of(state.snapshot(), state.index(), diagramId);
    preview = null;
    gesture = null;
    boolean changed = selection.removeIf(id -> !scene.contains(id));
    var name = scene.diagram() == null ? "" : scene.diagram().name();
    getAccessibleContext().setAccessibleName("Diagram " + name);
    if (gesture == null) recomputeOrigin();
    revalidate();
    repaint();
    if (changed) fireSelection();
  }

  private void recomputeOrigin() {
    var extent = scene.extent();
    originX = extent == null ? 0 : Math.min(0, Math.floor((extent.x() - MARGIN) / 100) * 100);
    originY = extent == null ? 0 : Math.min(0, Math.floor((extent.y() - MARGIN) / 100) * 100);
  }

  public void setTool(DiagramTool tool) {
    this.tool = Objects.requireNonNull(tool);
    gesture = null;
    preview = null;
    setCursor(
        Cursor.getPredefinedCursor(
            tool == DiagramTool.SELECT ? Cursor.DEFAULT_CURSOR : Cursor.CROSSHAIR_CURSOR));
    for (var l : listeners) l.toolChanged(this);
    repaint();
  }

  public void setZoom(double value) {
    double clamped = Math.max(MIN_ZOOM, Math.min(MAX_ZOOM, value));
    if (clamped == zoom) return;
    zoom = clamped;
    revalidate();
    repaint();
  }

  /** Selects views (unknown IDs are ignored) and scrolls the first into view. */
  public void select(Collection<UUID> views) {
    var next = new LinkedHashSet<UUID>();
    for (var id : views) if (scene.contains(id)) next.add(id);
    if (next.equals(selection)) return;
    selection.clear();
    selection.addAll(next);
    if (!selection.isEmpty()) scrollToView(selection.iterator().next());
    repaint();
    fireSelection();
  }

  /** Selects every view of the given elements on this diagram, without notifying listeners. */
  void showElements(Collection<UUID> elementIds) {
    var next = new LinkedHashSet<UUID>();
    for (var id : elementIds) next.addAll(scene.viewsOf(id));
    if (next.equals(selection)) return;
    selection.clear();
    selection.addAll(next);
    if (!selection.isEmpty()) scrollToView(selection.iterator().next());
    repaint();
  }

  public void selectAll() {
    var all = new ArrayList<UUID>();
    scene.nodes().forEach(n -> all.add(n.id()));
    scene.edges().forEach(e -> all.add(e.id()));
    select(all);
  }

  private void fireSelection() {
    updateAccessibleDescription();
    for (var l : listeners) l.selectionChanged(this);
  }

  private void updateAccessibleDescription() {
    var description = new StringBuilder();
    description.append(scene.nodes().size()).append(" shapes, ");
    description.append(scene.edges().size()).append(" connectors. ");
    if (selection.isEmpty()) description.append("Nothing selected.");
    else description.append("Selected: ").append(describe(selection.iterator().next()));
    if (selection.size() > 1)
      description.append(" and ").append(selection.size() - 1).append(" more");
    getAccessibleContext().setAccessibleDescription(description.toString());
  }

  /** A short spoken/tooltip description of a view: its element's label and kind. */
  String describe(UUID viewId) {
    var node = scene.node(viewId);
    if (node.isPresent())
      return node.get().content().name()
          + (node.get().kind() == null ? "" : " (" + Labels.kind(node.get().kind()) + ")");
    var edge = scene.edge(viewId);
    if (edge.isEmpty()) return viewId.toString();
    var e = edge.get();
    var source = scene.node(e.sourceId()).map(n -> n.content().name()).orElse("?");
    var target = scene.node(e.targetId()).map(n -> n.content().name()).orElse("?");
    return (e.kind() == null ? "Connector" : Labels.kind(e.kind()))
        + " from "
        + source
        + " to "
        + target;
  }

  // Coordinates.

  /** Diagram coordinates of a component-relative pixel position. */
  public Pt toModel(double x, double y) {
    return new Pt(x / zoom + originX, y / zoom + originY);
  }

  /** Component-relative pixel position of a diagram point. */
  public java.awt.Point toView(Pt p) {
    return new java.awt.Point(
        (int) Math.round((p.x() - originX) * zoom), (int) Math.round((p.y() - originY) * zoom));
  }

  private Rectangle toView(Rect r) {
    var p = toView(new Pt(r.x(), r.y()));
    return new Rectangle(
        p.x, p.y, (int) Math.ceil(r.width() * zoom) + 1, (int) Math.ceil(r.height() * zoom) + 1);
  }

  private void scrollToView(UUID id) {
    Rect r = scene.node(id).map(DiagramScene.NodeShape::bounds).orElse(null);
    if (r == null) {
      var edge = scene.edge(id).orElse(null);
      if (edge == null) return;
      var mid = Routing.midpoint(edge.path());
      r = new Rect(mid.x(), mid.y(), 0, 0);
    }
    scrollRectToVisible(toView(r.grow(MARGIN)));
  }

  /** The visible area's top-left corner in diagram coordinates. */
  public Pt visibleOrigin() {
    var visible = getVisibleRect();
    return toModel(visible.x + MARGIN * zoom, visible.y + MARGIN * zoom);
  }

  @Override
  public Dimension getPreferredSize() {
    var extent = scene == null ? null : scene.extent();
    double maxX = extent == null ? 0 : Math.max(0, extent.maxX());
    double maxY = extent == null ? 0 : Math.max(0, extent.maxY());
    return new Dimension(
        (int) Math.ceil((maxX - originX + 600) * zoom),
        (int) Math.ceil((maxY - originY + 400) * zoom));
  }

  // Painting.

  @Override
  protected void paintComponent(Graphics graphics) {
    var g = (Graphics2D) graphics.create();
    try {
      g.setColor(getBackground());
      g.fillRect(0, 0, getWidth(), getHeight());
      g.scale(zoom, zoom);
      g.translate(-originX, -originY);
      if (shownScene() != null) DiagramPainter.paint(g, shownScene(), selection, getFont());
      if (shownScene() != null && shownScene().nodes().isEmpty()) emptyHint(graphics);
      g.setStroke(new BasicStroke((float) (1 / zoom)));
      if (gesture instanceof Marquee m) {
        var r = Rect.spanning(m.start(), m.current());
        g.setColor(new Color(37, 99, 235, 40));
        g.fill(new Rectangle2D.Double(r.x(), r.y(), r.width(), r.height()));
        g.setColor(DiagramPainter.SELECTION);
        g.draw(new Rectangle2D.Double(r.x(), r.y(), r.width(), r.height()));
      }
      if (gesture instanceof Connect c) {
        var source = scene.node(c.source());
        if (source.isPresent()) {
          // A message is drawn at the height where it starts.
          var from =
              scene.sequence().isPresent()
                  ? new Pt(source.get().bounds().center().x(), c.start().y())
                  : source.get().bounds().center();
          g.setColor(DiagramPainter.SELECTION);
          g.draw(new Line2D.Double(from.x(), from.y(), c.current().x(), c.current().y()));
        }
      }
    } finally {
      g.dispose();
    }
    if (isFocusOwner()) {
      var visible = getVisibleRect();
      graphics.setColor(DiagramPainter.SELECTION);
      graphics.drawRect(visible.x, visible.y, visible.width - 1, visible.height - 1);
    }
  }

  /** Guidance on an empty diagram, in screen coordinates at the top of the visible area. */
  private void emptyHint(Graphics graphics) {
    var g = (Graphics2D) graphics.create();
    try {
      var visible = getVisibleRect();
      g.setColor(Color.GRAY);
      g.setFont(getFont());
      var metrics = g.getFontMetrics();
      int y = visible.y + 40;
      for (var line :
          List.of(
              "This diagram is empty.",
              "Drag elements here from the tree or press Ctrl+Shift+A to add the tree selection;",
              "pick a palette tool and click to create an element, or press Shift+F10 for the"
                  + " context menu.")) {
        g.drawString(line, visible.x + (visible.width - metrics.stringWidth(line)) / 2, y);
        y += metrics.getHeight();
      }
    } finally {
      g.dispose();
    }
  }

  @Override
  public String getToolTipText(MouseEvent event) {
    if (scene == null) return null;
    var hit = scene.hit(toModel(event.getX(), event.getY()), tolerance());
    return hit.map(id -> describe(id) + documentationLine(id)).orElse(null);
  }

  /** " — first line of the documentation" of a view's element, or empty. */
  private String documentationLine(UUID viewId) {
    var state = actions.actions().workspace().state();
    if (state == null) return "";
    var elementId =
        scene
            .node(viewId)
            .map(DiagramScene.NodeShape::elementId)
            .or(() -> scene.edge(viewId).map(DiagramScene.EdgeShape::elementId))
            .orElse(null);
    var element = elementId == null ? null : state.snapshot().elements().get(elementId);
    if (element == null || element.documentation().isBlank()) return "";
    var line = element.documentation().strip().lines().findFirst().orElse("");
    return " — " + (line.length() > 120 ? line.substring(0, 120) + "…" : line);
  }

  private double tolerance() {
    return 4 / zoom;
  }

  // Gestures, in diagram coordinates. The mouse handler and tests call these.

  /** A button press at {@code p}; {@code extend} (Shift or Ctrl) toggles selection. */
  public void press(Pt p, boolean extend) {
    freeDrag = false;
    requestFocusInWindow();
    if (scene == null) return;
    if (tool.createsNode()) {
      gesture = new Place(p);
      return;
    }
    if (tool.createsEdge()) {
      gesture = connectionEnd(p).<Gesture>map(id -> new Connect(id, p, p)).orElse(null);
      return;
    }
    var handle = handleAt(p);
    if (handle != null) {
      gesture = handle;
      return;
    }
    var hit = scene.hit(p, tolerance());
    if (hit.isEmpty()) {
      var base = extend ? Set.copyOf(selection) : Set.<UUID>of();
      if (!extend && !selection.isEmpty()) {
        selection.clear();
        fireSelection();
      }
      gesture = new Marquee(p, p, base);
      repaint();
      return;
    }
    var id = hit.get();
    if (extend) {
      if (!selection.remove(id)) selection.add(id);
      fireSelection();
      repaint();
      gesture = null;
      return;
    }
    if (!selection.contains(id)) {
      selection.clear();
      selection.add(id);
      fireSelection();
      repaint();
    }
    // Derived shapes (sequence diagram fragments and frames) stay where the layout puts them.
    var views = selection.stream().filter(scene::movable).toList();
    // The shape under the pointer snaps to the grid; the others keep their relative positions.
    var lead =
        scene
            .node(id)
            .or(() -> views.stream().map(scene::node).flatMap(Optional::stream).findFirst())
            .map(DiagramScene.NodeShape::bounds)
            .orElse(null);
    gesture = new Move(p, views, lead, new Pt(0, 0));
  }

  /** A drag to {@code p}; {@code free} (Alt) disables grid snapping. */
  public void drag(Pt p, boolean free) {
    freeDrag = free;
    switch (gesture) {
      case Move m -> {
        double dx = p.x() - m.start().x(), dy = p.y() - m.start().y();
        if (snap && !free && m.lead() != null) {
          var snapped = Arrange.snapOffset(m.lead(), dx, dy);
          dx = snapped.x();
          dy = snapped.y();
        }
        var slid = slide(m.views(), dx, dy);
        gesture = new Move(m.start(), m.views(), m.lead(), slid);
        preview = scene.translated(m.views(), slid.x(), slid.y());
      }
      case Resize r -> {
        var current = resized(r.start(), r.corner(), p, snap && !free);
        gesture = new Resize(r.node(), r.corner(), r.start(), current);
        preview = scene.withNodeBounds(r.node(), current);
      }
      case Bend b -> {
        var bends = new ArrayList<>(b.bends());
        bends.set(b.index(), snap && !free ? new Pt(Arrange.snap(p.x()), Arrange.snap(p.y())) : p);
        gesture = new Bend(b.edge(), b.index(), bends);
        preview = scene.withBends(b.edge(), bends);
      }
      case Marquee m -> gesture = new Marquee(m.start(), p, m.base());
      case Connect c -> gesture = new Connect(c.source(), c.start(), p);
      case Place place -> {}
      case null -> {}
    }
    repaint();
  }

  /** The button release at {@code p} ends the gesture with one command. */
  public void release(Pt p) {
    release(p, freeDrag);
  }

  /** Ends the gesture using the release position and current Alt state. */
  public void release(Pt p, boolean free) {
    // Only an actual drag has a preview: clicking an off-grid handle must not snap it.
    if (preview != null) drag(p, free);
    var ended = gesture;
    gesture = null;
    preview = null;
    switch (ended) {
      case Move m -> {
        if (m.offset().x() != 0 || m.offset().y() != 0)
          actions.move(m.views(), m.offset().x(), m.offset().y());
      }
      case Resize r -> {
        if (r.current() != null && !r.current().toBounds().equals(r.start().toBounds()))
          actions.resize(r.node(), r.current());
      }
      case Bend b -> actions.route(b.edge(), b.bends());
      case Marquee m -> {
        var area = Rect.spanning(m.start(), p);
        var next = new LinkedHashSet<>(m.base());
        if (area.width() > 0 || area.height() > 0) next.addAll(scene.within(area));
        if (!next.equals(selection)) {
          selection.clear();
          selection.addAll(next);
          fireSelection();
        }
      }
      case Connect c -> {
        var target = connectionEnd(p);
        var created =
            target
                .map(t -> actions.connect(diagramId, tool, c.source(), t, c.start()))
                .orElse(null);
        finishCreation(created);
      }
      case Place place ->
          finishCreation(
              actions.createElement(diagramId, tool.kind, tool.nodeProperties(), place.at()));
      case null -> {}
    }
    repaint();
  }

  /**
   * The node view a relationship being drawn starts or ends at: the topmost node at {@code p}; for
   * a message, the topmost lifeline there, even under a combined fragment's frame.
   */
  private Optional<UUID> connectionEnd(Pt p) {
    if (tool.kind == ElementKind.MESSAGE)
      return scene.nodes().reversed().stream()
          .filter(n -> n.kind() == ElementKind.LIFELINE && n.bounds().contains(p))
          .map(DiagramScene.NodeShape::id)
          .findFirst();
    return scene.hit(p, tolerance()).filter(id -> scene.node(id).isPresent());
  }

  private void finishCreation(UUID created) {
    setTool(DiagramTool.SELECT);
    if (created != null && scene.contains(created)) select(List.of(created));
  }

  /** A double-click: adds or removes a bend point, or activates a shape. */
  public void doubleClick(Pt p) {
    if (scene == null || tool != DiagramTool.SELECT) return;
    gesture = null;
    preview = null;
    for (var id : selection) {
      var edge = scene.edge(id);
      if (edge.isEmpty()) continue;
      var bends = edge.get().bends();
      for (int i = 0; i < bends.size(); i++)
        if (bends.get(i).distance(p) <= DiagramPainter.HANDLE / zoom) {
          var fewer = new ArrayList<>(bends);
          fewer.remove(i);
          actions.route(id, fewer);
          return;
        }
    }
    var hit = scene.hit(p, tolerance());
    if (hit.isEmpty()) return;
    var edge = scene.edge(hit.get());
    if (edge.isPresent() && !scene.reshapable(edge.get().id())) {
      // A message's route follows its row: show its properties instead.
      var elementId = edge.get().elementId();
      listeners.forEach(l -> l.activated(this, elementId));
      return;
    }
    if (edge.isPresent()) {
      var bends = new ArrayList<>(edge.get().bends());
      // Generated loops have route corners but no stored bends. Keep those corners when
      // converting the route to a manually edited one.
      if (bends.isEmpty()) {
        var path = edge.get().path();
        bends.addAll(path.subList(1, path.size() - 1));
      }
      int segment = Routing.nearestSegment(edge.get().path(), p);
      bends.add(Math.min(segment, bends.size()), p);
      if (actions.route(edge.get().id(), bends)) select(List.of(edge.get().id()));
      return;
    }
    scene.node(hit.get()).ifPresent(n -> listeners.forEach(l -> l.activated(this, n.elementId())));
  }

  private Gesture handleAt(Pt p) {
    if (selection.size() != 1) return null;
    var id = selection.iterator().next();
    if (!scene.reshapable(id)) return null;
    double reach = DiagramPainter.HANDLE / zoom;
    var node = scene.node(id);
    if (node.isPresent()) {
      var handles = DiagramPainter.handles(node.get().bounds());
      for (int i = 0; i < handles.size(); i++)
        if (handles.get(i).grow(reach / 2).contains(p))
          return new Resize(id, i, node.get().bounds(), node.get().bounds());
      return null;
    }
    var edge = scene.edge(id);
    if (edge.isPresent()) {
      var bends = edge.get().bends();
      for (int i = 0; i < bends.size(); i++)
        if (bends.get(i).distance(p) <= reach) return new Bend(id, i, bends);
    }
    return null;
  }

  /** Bounds after dragging corner {@code corner} (0 top-left, 1 top-right, 2 bottom-left, 3). */
  static Rect resized(Rect r, int corner, Pt p, boolean snap) {
    double x = snap ? Arrange.snap(p.x()) : p.x();
    double y = snap ? Arrange.snap(p.y()) : p.y();
    double left = r.x(), top = r.y(), right = r.maxX(), bottom = r.maxY();
    if (corner == 0 || corner == 2) left = Math.min(x, right - MIN_SIZE);
    else right = Math.max(x, left + MIN_SIZE);
    if (corner == 0 || corner == 1) top = Math.min(y, bottom - MIN_SIZE);
    else bottom = Math.max(y, top + MIN_SIZE);
    return new Rect(left, top, right - left, bottom - top);
  }

  // Keyboard.

  private void bindKeys() {
    bind(KeyEvent.VK_LEFT, 0, "move-left", () -> nudge(-1, 0, false));
    bind(KeyEvent.VK_RIGHT, 0, "move-right", () -> nudge(1, 0, false));
    bind(KeyEvent.VK_UP, 0, "move-up", () -> nudge(0, -1, false));
    bind(KeyEvent.VK_DOWN, 0, "move-down", () -> nudge(0, 1, false));
    int shift = InputEvent.SHIFT_DOWN_MASK;
    bind(KeyEvent.VK_LEFT, shift, "move-left-grid", () -> nudge(-1, 0, true));
    bind(KeyEvent.VK_RIGHT, shift, "move-right-grid", () -> nudge(1, 0, true));
    bind(KeyEvent.VK_UP, shift, "move-up-grid", () -> nudge(0, -1, true));
    bind(KeyEvent.VK_DOWN, shift, "move-down-grid", () -> nudge(0, 1, true));
    bind(KeyEvent.VK_TAB, 0, "next-view", () -> cycle(1));
    bind(KeyEvent.VK_TAB, shift, "previous-view", () -> cycle(-1));
    bind(KeyEvent.VK_DELETE, 0, "remove-view", this::removeSelection);
    bind(KeyEvent.VK_BACK_SPACE, 0, "remove-view", this::removeSelection);
    bind(KeyEvent.VK_DELETE, shift, "delete-element", this::deleteSelection);
    bind(KeyEvent.VK_A, InputEvent.CTRL_DOWN_MASK, "select-all", this::selectAll);
    bind(KeyEvent.VK_ESCAPE, 0, "escape", this::escape);
    bind(KeyEvent.VK_ENTER, 0, "activate", this::activateSelection);
    bind(KeyEvent.VK_F2, 0, "rename", this::renameSelection);
    bind(KeyEvent.VK_F10, shift, "popup", this::keyboardPopup);
    bind(KeyEvent.VK_CONTEXT_MENU, 0, "popup", this::keyboardPopup);
  }

  private void bind(int key, int modifiers, String name, Runnable action) {
    getInputMap(WHEN_FOCUSED).put(KeyStroke.getKeyStroke(key, modifiers), "architect-" + name);
    getActionMap()
        .put(
            "architect-" + name,
            new AbstractAction() {
              @Override
              public void actionPerformed(ActionEvent e) {
                action.run();
              }
            });
  }

  /** Moves the selection by one unit or one grid step (one undo step per key press). */
  public void nudge(int dx, int dy, boolean grid) {
    if (selection.isEmpty()) return;
    double step = grid ? Arrange.GRID : 1;
    var views = selection.stream().filter(scene::movable).toList();
    if (views.isEmpty()) return;
    var offset = slide(views, dx * step, dy * step);
    if (offset.x() != 0 || offset.y() != 0) actions.move(views, offset.x(), offset.y());
  }

  /**
   * The offset to apply when moving {@code views} by {@code dx, dy}: unchanged, except that a port
   * moved on its own slides along the boundary of the component shape it is attached to.
   */
  private Pt slide(Collection<UUID> views, double dx, double dy) {
    if (views.size() != 1) return new Pt(dx, dy);
    var id = views.iterator().next();
    var port = scene.node(id).orElse(null);
    var host = scene.host(id).flatMap(scene::node).orElse(null);
    if (port == null || host == null) return new Pt(dx, dy);
    var center = port.bounds().center();
    var target = Ports.nearest(host.bounds(), center.plus(dx, dy));
    return new Pt(target.x() - center.x(), target.y() - center.y());
  }

  /** Selects the next (+1) or previous (−1) view in reading order: shapes, then connectors. */
  public void cycle(int direction) {
    var order = new ArrayList<UUID>();
    scene.nodes().stream()
        .sorted(
            Comparator.comparingDouble((DiagramScene.NodeShape n) -> n.bounds().y())
                .thenComparingDouble(n -> n.bounds().x())
                .thenComparing(DiagramScene.NodeShape::id))
        .forEach(n -> order.add(n.id()));
    scene.edges().forEach(e -> order.add(e.id()));
    if (order.isEmpty()) return;
    int current = selection.isEmpty() ? -1 : order.indexOf(selection.iterator().next());
    int next =
        current < 0
            ? (direction > 0 ? 0 : order.size() - 1)
            : Math.floorMod(current + direction, order.size());
    select(List.of(order.get(next)));
  }

  public void removeSelection() {
    if (!selection.isEmpty()) actions.removeFromDiagram(List.copyOf(selection));
  }

  public void deleteSelection() {
    if (!selection.isEmpty()) actions.deleteFromModel(scene, List.copyOf(selection));
  }

  private void escape() {
    if (gesture != null) {
      gesture = null;
      preview = null;
      repaint();
    } else if (tool != DiagramTool.SELECT) setTool(DiagramTool.SELECT);
    else select(List.of());
  }

  private void activateSelection() {
    var elements = selectedElements();
    if (!elements.isEmpty()) listeners.forEach(l -> l.activated(this, elements.getFirst()));
  }

  private void renameSelection() {
    var elements = selectedElements();
    if (elements.size() == 1) listeners.forEach(l -> l.rename(this, elements.getFirst()));
  }

  private void keyboardPopup() {
    var at = new java.awt.Point(20, 20);
    if (!selection.isEmpty()) {
      var id = selection.iterator().next();
      var node = scene.node(id);
      var edge = scene.edge(id);
      if (node.isPresent())
        at = toView(new Pt(node.get().bounds().x() + 8, node.get().bounds().maxY()));
      else if (edge.isPresent()) at = toView(Routing.midpoint(edge.get().path()));
    }
    for (var l : listeners) l.contextMenu(this, at.x, at.y);
  }

  // Mouse.

  private final class Mouse extends MouseAdapter {
    private boolean dragged;
    private java.awt.Point panFrom;

    @Override
    public void mousePressed(MouseEvent e) {
      if (e.isPopupTrigger()) {
        popup(e);
        return;
      }
      if (SwingUtilities.isMiddleMouseButton(e)) {
        panFrom = e.getLocationOnScreen();
        setCursor(Cursor.getPredefinedCursor(Cursor.MOVE_CURSOR));
        return;
      }
      if (!SwingUtilities.isLeftMouseButton(e)) return;
      dragged = false;
      if (e.getClickCount() == 2) {
        doubleClick(toModel(e.getX(), e.getY()));
        return;
      }
      press(toModel(e.getX(), e.getY()), e.isShiftDown() || e.isControlDown() || e.isMetaDown());
    }

    @Override
    public void mouseDragged(MouseEvent e) {
      if (panFrom != null) {
        var now = e.getLocationOnScreen();
        var visible = getVisibleRect();
        visible.translate(panFrom.x - now.x, panFrom.y - now.y);
        scrollRectToVisible(visible);
        panFrom = now;
        return;
      }
      if (!SwingUtilities.isLeftMouseButton(e)) return;
      dragged = true;
      drag(toModel(e.getX(), e.getY()), e.isAltDown());
      scrollRectToVisible(new Rectangle(e.getX(), e.getY(), 1, 1));
    }

    @Override
    public void mouseReleased(MouseEvent e) {
      if (panFrom != null && SwingUtilities.isMiddleMouseButton(e)) {
        panFrom = null;
        setTool(tool);
        return;
      }
      if (e.isPopupTrigger()) {
        popup(e);
        return;
      }
      if (!SwingUtilities.isLeftMouseButton(e)) return;
      if (gesture instanceof Move && !dragged) {
        gesture = null;
        return;
      }
      release(toModel(e.getX(), e.getY()), e.isAltDown());
    }

    private void popup(MouseEvent e) {
      gesture = null;
      preview = null;
      var hit =
          scene == null
              ? Optional.<UUID>empty()
              : scene.hit(toModel(e.getX(), e.getY()), tolerance());
      if (hit.isPresent() && !selection.contains(hit.get())) select(List.of(hit.get()));
      requestFocusInWindow();
      for (var l : listeners) l.contextMenu(DiagramCanvas.this, e.getX(), e.getY());
    }

    @Override
    public void mouseWheelMoved(MouseWheelEvent e) {
      if (e.isControlDown() || e.isMetaDown()) {
        setZoom(zoom * (e.getWheelRotation() < 0 ? 1.1 : 1 / 1.1));
        return;
      }
      var scroll = SwingUtilities.getAncestorOfClass(JScrollPane.class, DiagramCanvas.this);
      if (scroll != null)
        scroll.dispatchEvent(SwingUtilities.convertMouseEvent(DiagramCanvas.this, e, scroll));
    }
  }

  // Dropping tree elements onto the diagram.

  private final class DropHandler extends TransferHandler {
    @Override
    public boolean canImport(TransferSupport support) {
      return support.isDrop() && support.isDataFlavorSupported(ModelTreePanel.REFS);
    }

    @Override
    public boolean importData(TransferSupport support) {
      if (!canImport(support)) return false;
      List<TreeRef> refs;
      try {
        refs =
            ((ModelTreePanel.TreeRefs)
                    support.getTransferable().getTransferData(ModelTreePanel.REFS))
                .refs();
      } catch (UnsupportedFlavorException | IOException e) {
        return false;
      }
      var at = support.getDropLocation().getDropPoint();
      dropElements(
          refs.stream().filter(r -> !r.diagram()).map(TreeRef::id).toList(), toModel(at.x, at.y));
      return true;
    }
  }

  /** Adds dropped elements at {@code at} and selects their views. */
  public void dropElements(List<UUID> elementIds, Pt at) {
    var views = actions.addElements(diagramId, elementIds, at, false);
    if (!views.isEmpty()) {
      requestFocusInWindow();
      select(views);
    }
  }

  // Scrollable.

  @Override
  public Dimension getPreferredScrollableViewportSize() {
    return new Dimension(640, 480);
  }

  @Override
  public int getScrollableUnitIncrement(Rectangle visible, int orientation, int direction) {
    return 16;
  }

  @Override
  public int getScrollableBlockIncrement(Rectangle visible, int orientation, int direction) {
    return orientation == SwingConstants.VERTICAL ? visible.height - 32 : visible.width - 32;
  }

  @Override
  public boolean getScrollableTracksViewportWidth() {
    return getParent() instanceof JViewport v && v.getWidth() > getPreferredSize().width;
  }

  @Override
  public boolean getScrollableTracksViewportHeight() {
    return getParent() instanceof JViewport v && v.getHeight() > getPreferredSize().height;
  }
}
