package dev.architect.desktop;

import dev.architect.commands.CommandException;
import dev.architect.commands.generic.*;
import dev.architect.diagrams.Arrange;
import dev.architect.diagrams.Pt;
import dev.architect.diagrams.Rect;
import dev.architect.diagrams.profile.ProfileScene;
import dev.architect.profiles.DiagramType;
import dev.architect.profiles.Notation;
import java.awt.*;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.StringSelection;
import java.awt.event.*;
import java.util.*;
import java.util.List;
import java.util.function.Consumer;
import javax.swing.*;

/**
 * The editor of one diagram of a format-2 model: paints its {@link ProfileScene}, selects, moves
 * and resizes shapes, drags hubs, and runs palette tools by binding their recipe inputs from clicks
 * ({@link ProfileToolBinding}). Dropping a shape on another nests it as the diagram type's nesting
 * rules allow, with their declared ownership effect ({@link PlaceNode}); items dragged from the
 * tree are shown at the drop point. Nothing here knows a stereotype: shapes, palettes and rules all
 * come from the profile. Every change is one command transaction.
 */
final class ProfileModelCanvas extends JComponent implements Scrollable {
  static final double MARGIN = 40;
  static final String ITEM_FLAVOR_PREFIX = "architect-item:";

  interface Listener {
    default void selectionChanged(ProfileModelCanvas canvas) {}

    default void status(String text) {}
  }

  private final ProfileModelWorkspace workspace;
  private final UUID diagramId;
  private final Consumer<Exception> failures;
  private final List<Listener> listeners = new ArrayList<>();
  private ProfileScene scene;
  private ProfileScene preview;
  private final LinkedHashSet<UUID> selection = new LinkedHashSet<>();
  private ProfileToolBinding binding;
  private DiagramType.Tool tool;
  private double zoom = 1;
  private Pt pressed;
  private Rect resizing;
  private boolean draggingHub;
  private ProfileScene.EdgeLabel draggingLabel;

  ProfileModelCanvas(
      ProfileModelWorkspace workspace, UUID diagramId, Consumer<Exception> failures) {
    this.workspace = workspace;
    this.diagramId = diagramId;
    this.failures = failures;
    setOpaque(true);
    setFocusable(true);
    setBackground(Color.WHITE);
    getAccessibleContext().setAccessibleName("Diagram");
    refresh();
    var mouse = new Mouse();
    addMouseListener(mouse);
    addMouseMotionListener(mouse);
    bind(KeyEvent.VK_ESCAPE, 0, "cancel", this::cancelTool);
    bind(KeyEvent.VK_DELETE, 0, "remove", this::removeSelectedViews);
    bind(KeyEvent.VK_BACK_SPACE, 0, "remove-back", this::removeSelectedViews);
    setTransferHandler(new Drop());
  }

  @Override
  public javax.accessibility.AccessibleContext getAccessibleContext() {
    if (accessibleContext == null)
      accessibleContext =
          new AccessibleJComponent() {
            @Override
            public javax.accessibility.AccessibleRole getAccessibleRole() {
              return javax.accessibility.AccessibleRole.CANVAS;
            }
          };
    return accessibleContext;
  }

  void addListener(Listener l) {
    listeners.add(l);
  }

  UUID diagramId() {
    return diagramId;
  }

  ProfileScene scene() {
    return scene;
  }

  /** Recomputes the scene from the current state; drops selected views that no longer exist. */
  void refresh() {
    var state = workspace.state();
    if (state == null) return;
    scene = ProfileScene.of(state.snapshot(), diagramId, workspace.runtime().layouts());
    preview = null;
    if (selection.removeIf(id -> !scene.contains(id))) fireSelection();
    revalidate();
    repaint();
  }

  // ------------------------------------------------------------------ selection

  List<UUID> selection() {
    return List.copyOf(selection);
  }

  /** The items the selected views show, in selection order. */
  List<UUID> selectedItems() {
    var out = new ArrayList<UUID>();
    for (var v : selection) scene.itemOf(v).filter(i -> !out.contains(i)).ifPresent(out::add);
    return out;
  }

  void select(Collection<UUID> views) {
    selection.clear();
    for (var v : views) if (scene.contains(v)) selection.add(v);
    fireSelection();
    repaint();
  }

  /** Selects the views of an item on this diagram; false if it has none. */
  boolean reveal(UUID item) {
    var views = scene.viewsOf(item);
    if (views.isEmpty()) return false;
    select(List.of(views.getFirst()));
    return true;
  }

  private void fireSelection() {
    // Screen readers announce what is selected with the notation's accessibility labels.
    var labels = new ArrayList<String>();
    for (var v : selection) {
      scene.node(v).ifPresent(n -> labels.add(n.accessibility()));
      scene.edge(v).ifPresent(e -> labels.add(e.accessibility()));
    }
    getAccessibleContext()
        .setAccessibleDescription(labels.isEmpty() ? null : String.join("; ", labels));
    for (var l : listeners) l.selectionChanged(this);
  }

  private void status(String text) {
    for (var l : listeners) l.status(text);
  }

  // ------------------------------------------------------------------ palette tools

  DiagramType.Tool tool() {
    return tool;
  }

  /** Arms a palette tool: the next clicks bind its inputs, then its recipe runs. */
  void useTool(DiagramType.Tool t) {
    cancelTool();
    var type = scene.type();
    if (type == null) return;
    tool = t;
    binding =
        new ProfileToolBinding(scene.snapshot().environment(), type, t, scene.diagram().ownerId());
    setCursor(Cursor.getPredefinedCursor(Cursor.CROSSHAIR_CURSOR));
    status(binding.prompt());
    repaint();
  }

  /**
   * Keyboard creation: binds the tool's inputs from the selected shapes (in selection order) and
   * runs its recipe at once, new shapes inside the selected shape that may hold them, else at a
   * free position. When the selection does not give every input, the tool is armed instead.
   */
  void createFromSelection(DiagramType.Tool t) {
    cancelTool();
    var type = scene.type();
    if (type == null) return;
    var b =
        new ProfileToolBinding(scene.snapshot().environment(), type, t, scene.diagram().ownerId());
    if (!b.select(scene, selectedItems())) {
      useTool(t);
      return;
    }
    UUID parent = b.parentIn(scene, selection);
    Pt at;
    if (parent != null) {
      var host = scene.node(parent).orElseThrow().bounds();
      int inside = scene.nested(parent).size();
      at = new Pt(host.x() + 20 + inside * 24, host.y() + 40 + inside * 24);
    } else at = freePosition();
    run(b, at, parent);
  }

  void cancelTool() {
    if (tool == null) return;
    tool = null;
    binding = null;
    setCursor(Cursor.getDefaultCursor());
    status("");
  }

  /** A click while a tool is armed; runs the recipe once its inputs are bound. */
  void toolClick(Pt p) {
    if (binding == null) return;
    if (!binding.click(scene, p)) {
      status(binding.prompt() + " (that is not accepted here)");
      return;
    }
    if (!binding.complete()) {
      status(binding.prompt());
      return;
    }
    var done = binding;
    cancelTool();
    var at = done.at() == null ? freePosition() : done.at();
    // A shape the clicked input cannot hold goes beside that input rather than over it.
    var pointed = done.pointedView() == null ? null : scene.node(done.pointedView()).orElse(null);
    if (pointed != null && !done.pointedView().equals(done.parentView()))
      at = new Pt(pointed.bounds().maxX() + 40, pointed.bounds().y());
    run(done, at, done.parentView());
  }

  private void run(ProfileToolBinding b, Pt at, UUID parent) {
    var place = parent == null ? at : relative(parent, at);
    try {
      var result =
          workspace.execute(
              b.tool().label(),
              List.of(
                  new RunRecipe(diagramId, b.recipe().id(), b.inputs(), place.toPoint(), parent)));
      refresh();
      var views = result.created().stream().filter(scene::contains).toList();
      select(views.isEmpty() ? List.of() : List.of(views.getFirst()));
      status(b.tool().label() + " created");
    } catch (CommandException e) {
      failures.accept(e);
    }
  }

  private Pt relative(UUID parent, Pt p) {
    var r = scene.stored(parent, new Rect(p.x(), p.y(), 0, 0));
    return new Pt(r.x(), r.y());
  }

  /** Right of everything drawn, aligned to the grid. */
  Pt freePosition() {
    if (scene.nodes().isEmpty()) return new Pt(MARGIN, MARGIN);
    var e = scene.extent();
    return new Pt(Arrange.snap(e.maxX() + MARGIN), Arrange.snap(Math.max(e.y(), MARGIN)));
  }

  // ------------------------------------------------------------------ moving

  void press(Pt p, boolean toggle) {
    requestFocusInWindow();
    if (tool != null) {
      toolClick(p);
      return;
    }
    pressed = p;
    resizing = null;
    draggingHub = false;
    draggingLabel = null;
    if (selection.size() == 1) {
      var only = selection.iterator().next();
      var node = scene.node(only);
      if (node.isPresent() && nearHandle(node.get().bounds(), p) && scene.movable(only)) {
        resizing = node.get().bounds();
        return;
      }
      var edge = scene.edge(only);
      if (edge.isPresent()
          && edge.get().hub() != null
          && edge.get().hubBounds().grow(tolerance()).contains(p)) {
        draggingHub = true;
        return;
      }
    }
    // A line's label is moved by hand (UB-S13); pressing it selects its line.
    var label = toggle ? Optional.<ProfileScene.EdgeLabel>empty() : scene.labelAt(p, 2);
    if (label.isPresent()) {
      draggingLabel = label.get();
      if (!selection.contains(draggingLabel.view())) select(List.of(draggingLabel.view()));
      return;
    }
    var hit = scene.hit(p, tolerance());
    if (hit.isEmpty()) {
      if (!toggle) select(List.of());
      return;
    }
    if (toggle) {
      if (!selection.remove(hit.get())) selection.add(hit.get());
      fireSelection();
      repaint();
    } else if (!selection.contains(hit.get())) select(List.of(hit.get()));
  }

  void drag(Pt p) {
    if (pressed == null) return;
    double dx = p.x() - pressed.x(), dy = p.y() - pressed.y();
    if (resizing != null) {
      var only = selection.iterator().next();
      preview = scene.resized(only, resized(only, dx, dy));
    } else if (draggingHub || draggingLabel != null) preview = null;
    else {
      var moving = movingNodes();
      if (moving.isEmpty()) return;
      preview = scene.moved(moving, dx, dy);
    }
    repaint();
  }

  void release(Pt p) {
    if (pressed == null) return;
    double dx = p.x() - pressed.x(), dy = p.y() - pressed.y();
    pressed = null;
    preview = null;
    if (Math.abs(dx) < 0.5 && Math.abs(dy) < 0.5) {
      repaint();
      return;
    }
    var edits = new ArrayList<Edit>();
    String label;
    if (resizing != null) {
      var only = selection.iterator().next();
      var node = scene.snapshot().nodes().get(only);
      edits.add(
          new SetBounds(only, node.parentId(), stored(node.parentId(), resized(only, dx, dy))));
      label = "Resize shape";
    } else if (draggingHub) {
      var edge = scene.edge(selection.iterator().next()).orElseThrow();
      edits.add(new SetRoute(edge.id(), List.of(), edge.hub().plus(dx, dy).toPoint()));
      label = "Move hub";
    } else if (draggingLabel != null) {
      var offset = draggingLabel.offset().plus(snap(dx), snap(dy));
      edits.add(
          new SetLabelOffset(
              draggingLabel.view(),
              draggingLabel.key(),
              offset.x() == 0 && offset.y() == 0 ? null : offset.toPoint()));
      draggingLabel = null;
      label = "Move label";
    } else {
      var moving = movingNodes();
      if (moving.isEmpty()) return;
      var moved = new HashSet<>(scene.descendants(moving));
      for (var view : moving) {
        var b = scene.node(view).orElseThrow().bounds().translate(snap(dx), snap(dy));
        var parent = dropParent(view, moved, moving.size() == 1 ? p : b.center());
        edits.add(new PlaceNode(view, parent, stored(parent, b)));
      }
      for (var line : scene.linesBetween(moved)) {
        var e = scene.snapshot().edges().get(line);
        edits.add(
            new SetRoute(
                line,
                e.points().stream().map(q -> Pt.of(q).plus(snap(dx), snap(dy)).toPoint()).toList(),
                null));
      }
      label = moving.size() == 1 ? "Move shape" : "Move shapes";
    }
    try {
      workspace.execute(label, edits);
    } catch (CommandException e) {
      failures.accept(e);
    }
    refresh();
  }

  /** Puts the labels of the selected lines back where they are drawn by default (UB-S13). */
  void resetLabels() {
    var edits = new ArrayList<Edit>();
    for (var view : selection) {
      var e = scene.snapshot().edges().get(view);
      if (e == null) continue;
      for (var key : e.labels().keySet()) edits.add(new SetLabelOffset(view, key, null));
    }
    if (edits.isEmpty()) return;
    try {
      workspace.execute("Reset label positions", edits);
    } catch (CommandException e) {
      failures.accept(e);
    }
    refresh();
  }

  /** Selected movable node views that are not nested in another selected view. */
  private List<UUID> movingNodes() {
    var out = new ArrayList<UUID>();
    for (var v : selection) {
      if (scene.node(v).isEmpty() || !scene.movable(v)) continue;
      boolean nestedInSelected = false;
      for (var p = scene.parent(v); p.isPresent(); p = scene.parent(p.get()))
        if (selection.contains(p.get())) nestedInSelected = true;
      if (!nestedInSelected) out.add(v);
    }
    return out;
  }

  /**
   * The innermost shape under {@code p} that the diagram type lets hold {@code view}, or null for
   * the top level. A shape on its parent's border stays with that parent while {@code p} is within
   * the shape's size of it, so dragging slides it along the border.
   */
  UUID dropParent(UUID view, Set<UUID> moving, Pt p) {
    var env = scene.snapshot().environment();
    var item = scene.item(view).orElse(null);
    if (item == null || scene.type() == null) return null;
    var current = scene.parent(view);
    if (current.isPresent() && !moving.contains(current.get()) && scene.attached(view)) {
      var size = scene.node(view).orElseThrow().bounds();
      var reach = Math.max(size.width(), size.height());
      if (scene.node(current.get()).orElseThrow().bounds().grow(reach).contains(p))
        return current.get();
    }
    for (var candidate : scene.nodesAt(p)) {
      if (moving.contains(candidate)) continue;
      var host = scene.item(candidate);
      if (host.isPresent()
          && env.nesting(scene.type(), host.get().stereotype(), item.stereotype()).isPresent())
        return candidate;
    }
    return null;
  }

  private dev.architect.model.Bounds stored(UUID parent, Rect absolute) {
    return scene.stored(parent, absolute).toBounds();
  }

  private Rect resized(UUID view, double dx, double dy) {
    var b = scene.node(view).orElseThrow().bounds();
    double minW = 20, minH = 20;
    var presentation = scene.node(view).orElseThrow().presentation();
    if (scene.snapshot().environment().notation(presentation).orElse(null)
            instanceof Notation.Node n
        && n.minimumSize() != null) {
      minW = n.minimumSize().width().doubleValue();
      minH = n.minimumSize().height().doubleValue();
    }
    return new Rect(
        b.x(),
        b.y(),
        Math.max(minW, Arrange.snap(b.width() + dx)),
        Math.max(minH, Arrange.snap(b.height() + dy)));
  }

  private static double snap(double d) {
    return Arrange.snap(d);
  }

  /**
   * True if {@code p} is on the resize handle of {@code b}: near its bottom-right corner and nearer
   * that than the centre, so a small shape such as a port is moved when pressed in its middle.
   */
  private boolean nearHandle(Rect b, Pt p) {
    double reach = ProfileModelPainter.HANDLE / zoom;
    var corner = new Pt(b.maxX(), b.maxY());
    return Math.abs(p.x() - b.maxX()) <= reach
        && Math.abs(p.y() - b.maxY()) <= reach
        && p.distance(corner) < p.distance(b.center());
  }

  private double tolerance() {
    return 4 / zoom;
  }

  // ------------------------------------------------------------------ views

  /** Removes the selected views from this diagram; the items stay in the model. */
  void removeSelectedViews() {
    if (selection.isEmpty()) return;
    try {
      workspace.execute("Remove from diagram", List.of(new RemoveViews(new TreeSet<>(selection))));
    } catch (CommandException e) {
      failures.accept(e);
    }
    refresh();
  }

  /**
   * Shows an item at {@code p}: a shape in the innermost shape that may hold it, or, for a
   * connection, its line between the views of its ends. One undoable step.
   */
  void show(UUID item, Pt p) {
    var s = scene.snapshot();
    var env = s.environment();
    var it = s.item(item).orElse(null);
    if (it == null) return;
    Edit edit;
    if (env.isConnection(it.stereotype())) edit = new AddEdge(diagramId, item);
    else {
      var notation = AddNode.defaultPresentation(env, scene.type(), it.stereotype());
      if (notation.isEmpty()) {
        status("This diagram has no shape for " + it.stereotype().name());
        return;
      }
      UUID parent = null;
      for (var candidate : scene.nodesAt(p)) {
        var host = scene.item(candidate);
        if (host.isPresent()
            && env.nesting(scene.type(), host.get().stereotype(), it.stereotype()).isPresent()) {
          parent = candidate;
          break;
        }
      }
      var size = AddNode.size(notation.get());
      var at = parent == null ? p : relative(parent, p);
      edit =
          new AddNode(
              null,
              diagramId,
              item,
              notation.get().id(),
              parent,
              new Rect(at.x(), at.y(), size.width().doubleValue(), size.height().doubleValue())
                  .toBounds());
    }
    try {
      var result = workspace.execute("Show on diagram", List.of(edit));
      refresh();
      select(List.of(result.created().getFirst()));
    } catch (CommandException e) {
      failures.accept(e);
    }
  }

  // ------------------------------------------------------------------ painting

  double zoom() {
    return zoom;
  }

  void setZoom(double z) {
    zoom = Math.max(0.25, Math.min(4, z));
    revalidate();
    repaint();
  }

  private Pt origin() {
    var e = scene.drawnExtent();
    return new Pt(Math.min(0, e.x() - MARGIN), Math.min(0, e.y() - MARGIN));
  }

  Pt toModel(int x, int y) {
    var o = origin();
    return new Pt(x / zoom + o.x(), y / zoom + o.y());
  }

  @Override
  public Dimension getPreferredSize() {
    var e = scene.drawnExtent();
    var o = origin();
    return new Dimension(
        (int) Math.ceil((e.maxX() - o.x() + 600) * zoom),
        (int) Math.ceil((e.maxY() - o.y() + 400) * zoom));
  }

  @Override
  protected void paintComponent(Graphics graphics) {
    var g = (Graphics2D) graphics.create();
    try {
      g.setColor(Color.WHITE);
      g.fillRect(0, 0, getWidth(), getHeight());
      var o = origin();
      g.scale(zoom, zoom);
      g.translate(-o.x(), -o.y());
      ProfileModelPainter.paint(g, preview != null ? preview : scene, selection, getFont());
    } finally {
      g.dispose();
    }
  }

  @Override
  public Dimension getPreferredScrollableViewportSize() {
    return new Dimension(800, 600);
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

  private final class Mouse extends MouseAdapter {
    @Override
    public void mousePressed(MouseEvent e) {
      if (!SwingUtilities.isLeftMouseButton(e)) return;
      press(toModel(e.getX(), e.getY()), e.isShiftDown() || e.isMetaDown() || e.isControlDown());
    }

    @Override
    public void mouseDragged(MouseEvent e) {
      drag(toModel(e.getX(), e.getY()));
    }

    @Override
    public void mouseReleased(MouseEvent e) {
      if (!SwingUtilities.isLeftMouseButton(e)) return;
      release(toModel(e.getX(), e.getY()));
    }

    @Override
    public void mouseWheelMoved(MouseWheelEvent e) {
      if (e.isControlDown() || e.isMetaDown())
        setZoom(zoom * (e.getWheelRotation() < 0 ? 1.1 : 1 / 1.1));
      else getParent().dispatchEvent(e);
    }
  }

  /** Accepts items dragged from the model tree. */
  private final class Drop extends TransferHandler {
    @Override
    public boolean canImport(TransferSupport support) {
      return support.isDataFlavorSupported(DataFlavor.stringFlavor);
    }

    @Override
    public boolean importData(TransferSupport support) {
      try {
        var text = (String) support.getTransferable().getTransferData(DataFlavor.stringFlavor);
        if (!text.startsWith(ITEM_FLAVOR_PREFIX)) return false;
        var item = UUID.fromString(text.substring(ITEM_FLAVOR_PREFIX.length()));
        var at =
            support.isDrop() ? support.getDropLocation().getDropPoint() : new java.awt.Point(0, 0);
        show(item, toModel(at.x, at.y));
        return true;
      } catch (Exception e) {
        return false;
      }
    }
  }

  /** The transferable the tree exports for an item. */
  static StringSelection transferable(UUID item) {
    return new StringSelection(ITEM_FLAVOR_PREFIX + item);
  }
}
