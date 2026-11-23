package dev.architect.desktop;

import dev.architect.commands.CommandException;
import dev.architect.commands.generic.*;
import dev.architect.diagrams.Arrange;
import dev.architect.diagrams.Pt;
import dev.architect.diagrams.Rect;
import dev.architect.diagrams.Routing;
import dev.architect.diagrams.profile.ProfileScene;
import dev.architect.profiles.DiagramType;
import dev.architect.profiles.Notation;
import dev.architect.profiles.Recipe;
import dev.architect.profiles.model.Names;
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
 * or from the selection ({@link ProfileToolBinding}); a tool that takes more clicks than it needs
 * draws what it would create until the user finishes it. Dropping a shape on another nests it as
 * the diagram type's nesting rules allow, with their declared ownership effect ({@link PlaceNode});
 * items dragged from the tree are shown at the drop point. A recipe step that may reuse an item
 * asks whether to use one the model has or create a new one. Nothing here knows a stereotype:
 * shapes, palettes and rules all come from the profile. Every change is one command transaction.
 */
final class ProfileModelCanvas extends JComponent implements Scrollable {
  static final double MARGIN = 40;
  static final String ITEM_FLAVOR_PREFIX = "architect-item:";

  interface Listener {
    default void selectionChanged(ProfileModelCanvas canvas) {}

    default void status(String text) {}

    /**
     * The element was double-clicked; true if the listener opened something for it, such as the
     * diagram it leads to.
     */
    default boolean opened(ProfileModelCanvas canvas, UUID itemId) {
      return false;
    }

    /** The context menu was asked for at a point of the canvas, after selecting what is there. */
    default void contextMenu(ProfileModelCanvas canvas, int x, int y) {}
  }

  /** The model this canvas's diagram belongs to. */
  ModelWorkspace model() {
    return workspace;
  }

  private final ModelWorkspace workspace;
  private final UUID diagramId;
  private final Consumer<Exception> failures;
  private final Dialogs dialogs;
  private final List<Listener> listeners = new ArrayList<>();
  private ProfileScene scene;
  private ProfileScene preview;

  /** The views an armed tool's preview adds to the scene. */
  private Set<UUID> previewed = Set.of();

  private final LinkedHashSet<UUID> selection = new LinkedHashSet<>();

  /** Whether the views away from the selection are drawn faded; a viewing aid, never saved. */
  private boolean focus;

  private ProfileToolBinding binding;
  private DiagramType.Tool tool;
  private double zoom = 1;
  private Pt pressed;
  private Rect resizing;
  private boolean draggingHub;

  /** The bend of the selected line being dragged, or -1; added on press when {@code addingBend}. */
  private int draggingBend = -1;

  private boolean addingBend;
  private Pt bendPressed;
  private List<Pt> bendsPressed = List.of();
  private ProfileScene.ViewLabel draggingLabel;

  /** How far the text of selected nodes that overflow them is scrolled; reset on deselection. */
  private final Map<UUID, Double> scrolled = new HashMap<>();

  /** The node whose scroll thumb is being dragged, and its offset when pressed. */
  private UUID draggingScroll;

  private double scrollPressed;

  ProfileModelCanvas(
      ModelWorkspace workspace, UUID diagramId, Consumer<Exception> failures, Dialogs dialogs) {
    this.workspace = workspace;
    this.diagramId = diagramId;
    this.failures = failures;
    this.dialogs = dialogs;
    setOpaque(true);
    setFocusable(true);
    setBackground(Color.WHITE);
    getAccessibleContext().setAccessibleName("Diagram");
    refresh();
    var mouse = new Mouse();
    addMouseListener(mouse);
    addMouseMotionListener(mouse);
    addMouseWheelListener(mouse);
    bind(KeyEvent.VK_ESCAPE, 0, "cancel", this::cancelTool);
    bind(KeyEvent.VK_ENTER, 0, "finish", this::finishTool);
    bind(KeyEvent.VK_DELETE, 0, "remove", this::removeSelectedViews);
    bind(KeyEvent.VK_F10, InputEvent.SHIFT_DOWN_MASK, "popup", this::keyboardContextMenu);
    bind(KeyEvent.VK_CONTEXT_MENU, 0, "popup-key", this::keyboardContextMenu);
    bind(
        KeyEvent.VK_BACK_SPACE,
        0,
        "remove-back",
        () -> {
          if (binding != null) backTool();
          else removeSelectedViews();
        });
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
    scene = ProfileScene.of(state.shown(), diagramId, workspace.runtime().layouts());
    preview = null;
    previewed = Set.of();
    if (binding != null) showToolPreview();
    if (selection.removeIf(id -> !scene.contains(id))) fireSelection();
    scrolled.replaceAll(
        (id, offset) -> scene.node(id).map(n -> Math.min(offset, n.overflow())).orElse(0.0));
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
    scrolled.keySet().retainAll(selection);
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
   * A palette tool chosen: one that points at shapes (a relationship) and finds shapes selected is
   * run from the selection; otherwise it is armed for clicks.
   */
  void paletteTool(DiagramType.Tool t) {
    var type = scene.type();
    if (type == null) return;
    boolean points =
        type.recipe(t.recipe()).orElseThrow().inputs().stream().anyMatch(i -> !i.context());
    if (points && !selection.isEmpty()) createFromSelection(t);
    else useTool(t);
  }

  /**
   * Creation from the selection: binds the tool's inputs from the selected shapes (in selection
   * order) and runs its recipe at once, new shapes inside the selected shape that may hold them,
   * else at a free position. When the selection does not fit the tool, the tool is armed instead
   * and the status says why.
   */
  void createFromSelection(DiagramType.Tool t) {
    cancelTool();
    var type = scene.type();
    if (type == null) return;
    var b =
        new ProfileToolBinding(scene.snapshot().environment(), type, t, scene.diagram().ownerId());
    var problem = b.select(scene, selectedItems());
    if (problem.isPresent()) {
      useTool(t);
      status(problem.get() + "; " + binding.prompt());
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
    preview = null;
    previewed = Set.of();
    setCursor(Cursor.getDefaultCursor());
    status("");
    repaint();
  }

  /**
   * A click while a tool is armed; runs the recipe once no input takes more, else shows what it
   * would create as soon as it could run.
   */
  void toolClick(Pt p) {
    if (binding == null) return;
    if (!binding.click(scene, p)) {
      status(binding.prompt() + " (that is not accepted here)");
      return;
    }
    if (binding.finished()) {
      runTool();
      return;
    }
    showToolPreview();
    status(binding.prompt());
    repaint();
  }

  /** Enter or a double-click: runs an armed tool whose inputs are enough. */
  void finishTool() {
    if (binding == null) return;
    if (!binding.complete()) {
      status(binding.prompt() + " (not enough yet)");
      return;
    }
    runTool();
  }

  /** Backspace while a tool is armed: takes back its last click. */
  void backTool() {
    if (binding == null || !binding.back()) return;
    showToolPreview();
    status(binding.prompt());
    repaint();
  }

  private void runTool() {
    var done = binding;
    cancelTool();
    var place = placement(done);
    run(done, place.getKey(), place.getValue());
  }

  /** Where a clicked tool's new shapes go, and the node view they are drawn inside. */
  private Map.Entry<Pt, UUID> placement(ProfileToolBinding b) {
    var at = b.at() == null ? freePosition() : b.at();
    // A shape the clicked input cannot hold goes beside that input rather than over it.
    var pointed = b.pointedView() == null ? null : scene.node(b.pointedView()).orElse(null);
    if (pointed != null && !b.pointedView().equals(b.parentView()))
      at = new Pt(pointed.bounds().maxX() + 40, pointed.bounds().y());
    return new AbstractMap.SimpleImmutableEntry<>(at, b.parentView());
  }

  /**
   * Draws what the armed tool would create from its inputs so far, on a copy of the model that is
   * never committed; nothing while the inputs are not enough or the profile refuses them.
   */
  private void showToolPreview() {
    preview = null;
    previewed = Set.of();
    if (binding == null || !binding.complete()) return;
    var place = placement(binding);
    var parent = place.getValue();
    var at = parent == null ? place.getKey() : relative(parent, place.getKey());
    try {
      var trial = new Editor(workspace.state().snapshot());
      trial.setForeignModels(workspace.state().foreign());
      var result =
          trial.execute(
              new RunRecipe(
                  diagramId,
                  binding.recipe().id(),
                  binding.inputs(),
                  at.toPoint(),
                  parent,
                  Map.of()));
      var shown = ProfileScene.of(result.state().shown(), diagramId, workspace.runtime().layouts());
      previewed = Set.copyOf(result.created().stream().filter(shown::contains).toList());
      preview = shown;
    } catch (CommandException e) {
      status(binding.prompt() + " (" + e.getMessage() + ")");
    }
  }

  private void run(ProfileToolBinding b, Pt at, UUID parent) {
    var existing = reused(b);
    if (existing == null) {
      status(b.tool().label() + " cancelled");
      return;
    }
    var place = parent == null ? at : relative(parent, at);
    try {
      var result =
          workspace.execute(
              b.tool().label(),
              List.of(
                  new RunRecipe(
                      diagramId, b.recipe().id(), b.inputs(), place.toPoint(), parent, existing)));
      refresh();
      var views = result.created().stream().filter(scene::contains).toList();
      select(views.isEmpty() ? List.of() : List.of(views.getFirst()));
      status(b.tool().label() + " created");
    } catch (CommandException e) {
      failures.accept(e);
    }
  }

  /** The picker's choice that creates a new item rather than reusing one. */
  static final UUID NEW = new UUID(0, 0);

  /**
   * For each {@code reuse} step of the tool's recipe, the item the user picks among those of its
   * stereotype in the model, or none for a new one; null when the user cancels. A step with no
   * candidate creates its item without asking.
   */
  private Map<String, UUID> reused(ProfileToolBinding b) {
    var s = workspace.state().snapshot();
    var env = s.environment();
    var out = new HashMap<String, UUID>();
    for (var step : b.recipe().steps()) {
      if (!(step instanceof Recipe.Step.Create c) || !c.reuse()) continue;
      var choices = new ArrayList<Dialogs.Choice>();
      for (var item : s.items())
        if (env.isA(item.stereotype(), c.stereotype())) {
          var owner = item.ownerId();
          choices.add(
              new Dialogs.Choice(
                  item.id(),
                  Names.name(s, item.id()),
                  owner == null || owner.equals(s.modelId())
                      ? "in the model"
                      : "in " + Names.qualified(s, owner),
                  null));
        }
      if (choices.isEmpty()) continue;
      choices.sort(
          Comparator.comparing(Dialogs.Choice::label).thenComparing(Dialogs.Choice::detail));
      var label =
          env.stereotype(c.stereotype()).map(st -> st.label()).orElse(c.stereotype().name());
      choices.addFirst(new Dialogs.Choice(NEW, "New " + label, "created with this tool", null));
      var picked = dialogs.pick(b.tool().label() + ": choose the " + label, choices);
      if (picked == null) return null;
      if (!picked.equals(NEW)) out.put(c.as(), picked);
    }
    return out;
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
    draggingBend = -1;
    draggingLabel = null;
    draggingScroll = null;
    if (selection.size() == 1) {
      var only = selection.iterator().next();
      var node = scene.node(only);
      if (node.isPresent() && nearHandle(node.get().bounds(), p) && scene.movable(only)) {
        resizing = node.get().bounds();
        return;
      }
      var track = node.map(ProfileModelPainter::scrollTrack).orElse(null);
      if (track != null && track.contains(p)) {
        // Pressing the track off the thumb pages towards the press; the thumb then drags.
        var n = node.get();
        var thumb = ProfileModelPainter.scrollThumb(n, scrollOffset(only));
        if (!thumb.contains(p))
          scrollBy(only, (p.y() < thumb.y() ? -1 : 1) * (n.bounds().height() - ProfileScene.LINE));
        draggingScroll = only;
        scrollPressed = scrollOffset(only);
        return;
      }
      var edge = scene.edge(only);
      if (edge.isPresent()
          && edge.get().hub() != null
          && edge.get().hubBounds().grow(tolerance()).contains(p)) {
        draggingHub = true;
        return;
      }
      if (!toggle && edge.isPresent() && edge.get().bendable()) {
        var line = edge.get();
        int bend = bendAt(line, p);
        boolean onLine =
            Routing.distance(line.path(), p) <= tolerance() && scene.labelAt(p, 2).isEmpty();
        if (bend >= 0 || onLine) {
          // Dragging a bend moves it; dragging the line elsewhere adds a bend there.
          bendsPressed = line.bends();
          bendPressed = p;
          addingBend = bend < 0;
          draggingBend = addingBend ? scene.bendIndexAt(only, p) : bend;
          return;
        }
      }
    }
    // A line's label or a node's outside text is moved by hand (UB-S13); pressing it selects its
    // view.
    var label = toggle ? Optional.<ProfileScene.ViewLabel>empty() : scene.labelAt(p, 2);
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
    if (draggingScroll != null) {
      var n = scene.node(draggingScroll).orElse(null);
      var track = n == null ? null : ProfileModelPainter.scrollTrack(n);
      if (track == null) return;
      double travel = track.height() - ProfileModelPainter.scrollThumb(n, 0).height();
      if (travel > 0) scrollTo(draggingScroll, scrollPressed + dy * n.overflow() / travel);
      return;
    }
    if (resizing != null) {
      var only = selection.iterator().next();
      preview = scene.resized(only, resized(only, dx, dy));
    } else if (draggingBend >= 0) {
      var only = selection.iterator().next();
      preview = scene.rebent(only, bendsDragged(dx, dy));
    } else if (draggingLabel != null) {
      preview =
          scene.relabeled(
              draggingLabel.view(),
              draggingLabel.key(),
              draggingLabel.offset().plus(snap(dx), snap(dy)));
    } else if (draggingHub) preview = null;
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
    if (draggingScroll != null) {
      draggingScroll = null;
      return;
    }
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
    } else if (draggingBend >= 0) {
      var only = selection.iterator().next();
      edits.add(new SetRoute(only, bendsDragged(dx, dy).stream().map(Pt::toPoint).toList(), null));
      label = addingBend ? "Add bend" : "Move bend";
      draggingBend = -1;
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
        // A port is stored where it is drawn: on the point of its parent's border nearest the drop.
        if (parent != null
            && parent.equals(scene.parent(view).orElse(null))
            && !moved.contains(parent)) b = scene.onParentBorder(view, b);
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

  /**
   * Puts the labels of the selected lines and the outside text of the selected shapes back where
   * they are drawn by default (UB-S13).
   */
  void resetLabels() {
    var edits = new ArrayList<Edit>();
    for (var view : selection) {
      var e = scene.snapshot().edges().get(view);
      var n = scene.snapshot().nodes().get(view);
      var keys =
          e != null ? e.labels().keySet() : n != null ? n.labels().keySet() : Set.<String>of();
      for (var key : keys) edits.add(new SetLabelOffset(view, key, null));
    }
    if (edits.isEmpty()) return;
    try {
      workspace.execute("Reset label positions", edits);
    } catch (CommandException e) {
      failures.accept(e);
    }
    refresh();
  }

  /** The bends of the line being edited with the dragged bend at its pointer position, snapped. */
  private List<Pt> bendsDragged(double dx, double dy) {
    var bends = new ArrayList<>(bendsPressed);
    var from = addingBend ? bendPressed : bends.get(draggingBend);
    var at = new Pt(snap(from.x() + dx), snap(from.y() + dy));
    if (addingBend) bends.add(draggingBend, at);
    else bends.set(draggingBend, at);
    return bends;
  }

  /** The index of the bend handle of {@code line} under {@code p}, or -1. */
  private int bendAt(ProfileScene.EdgeShape line, Pt p) {
    double reach = ProfileModelPainter.HANDLE / zoom;
    var bends = line.bends();
    for (int i = 0; i < bends.size(); i++)
      if (Math.abs(p.x() - bends.get(i).x()) <= reach
          && Math.abs(p.y() - bends.get(i).y()) <= reach) return i;
    return -1;
  }

  /** Removes the bend of the one selected line under {@code p}; false if there is none. */
  boolean removeBendAt(Pt p) {
    if (selection.size() != 1) return false;
    var line = scene.edge(selection.iterator().next()).orElse(null);
    if (line == null || !line.bendable()) return false;
    int bend = bendAt(line, p);
    if (bend < 0) return false;
    var bends = new ArrayList<>(line.bends());
    bends.remove(bend);
    pressed = null;
    draggingBend = -1;
    try {
      workspace.execute(
          "Remove bend",
          List.of(new SetRoute(line.id(), bends.stream().map(Pt::toPoint).toList(), null)));
    } catch (CommandException e) {
      failures.accept(e);
    }
    refresh();
    return true;
  }

  /**
   * Asks the listeners to open what the innermost element under {@code p} leads to; false if there
   * is no element there or nothing was opened.
   */
  boolean openAt(Pt p) {
    var at = scene.nodesAt(p);
    var item = at.isEmpty() ? null : scene.itemOf(at.getFirst()).orElse(null);
    if (item == null) return false;
    for (var l : List.copyOf(listeners))
      if (l.opened(this, item)) {
        pressed = null;
        return true;
      }
    return false;
  }

  /** Removes the bends of the selected lines, so they take the automatic route again. */
  void straightenLines() {
    var edits = new ArrayList<Edit>();
    for (var view : selection) {
      var e = scene.snapshot().edges().get(view);
      var line = scene.edge(view).orElse(null);
      if (e == null || line == null || !line.bendable() || e.points().isEmpty()) continue;
      edits.add(new SetRoute(view, List.of(), null));
    }
    if (edits.isEmpty()) return;
    try {
      workspace.execute(edits.size() == 1 ? "Straighten line" : "Straighten lines", edits);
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
   * the top level. A shape on its parent's border (a port, a ball or a socket) always stays with
   * that parent, so dragging only slides it along the border.
   */
  UUID dropParent(UUID view, Set<UUID> moving, Pt p) {
    var env = scene.snapshot().environment();
    var item = scene.item(view).orElse(null);
    if (item == null || scene.type() == null) return null;
    var current = scene.parent(view);
    // A shape on its parent's border (a port, a ball or a socket) never leaves that parent: it only
    // slides along the border.
    if (current.isPresent() && !moving.contains(current.get()) && scene.attached(view))
      return current.get();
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

  // ------------------------------------------------------------------ scrolling text

  /** How far the text of {@code view} is scrolled; zero unless it is selected and overflows. */
  double scrollOffset(UUID view) {
    return scrolled.getOrDefault(view, 0.0);
  }

  /**
   * Scrolls the text of a selected node that overflows it to {@code offset}, kept within its
   * overflow; false if the node is not selected or its text fits.
   */
  boolean scrollTo(UUID view, double offset) {
    var n = scene.node(view).orElse(null);
    if (n == null || !selection.contains(view) || ProfileModelPainter.scrollTrack(n) == null)
      return false;
    scrolled.put(view, Math.clamp(offset, 0, n.overflow()));
    repaint();
    return true;
  }

  private boolean scrollBy(UUID view, double delta) {
    return scrollTo(view, scrollOffset(view) + delta);
  }

  /** The selected node under {@code p} whose text overflows it, or null. */
  private UUID scrollableAt(Pt p) {
    for (var v : selection) {
      var n = scene.node(v).orElse(null);
      if (n != null && n.bounds().contains(p) && ProfileModelPainter.scrollTrack(n) != null)
        return v;
    }
    return null;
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
    // An element of another model of the project is shown read-only (docs/projects.md).
    var it =
        s.item(item)
            .or(
                () ->
                    workspace
                        .state()
                        .foreign()
                        .find(item)
                        .map(dev.architect.profiles.model.ForeignModels.Foreign::item))
            .orElse(null);
    if (it == null) {
      status("Save the model that owns this element to show it in other models");
      return;
    }
    boolean foreign = workspace.state().snapshot().item(item).isEmpty();
    Edit edit;
    if (!foreign && env.isConnection(it.stereotype())) edit = new AddEdge(diagramId, item);
    else {
      var notation = AddNode.defaultPresentation(env, scene.type(), it.stereotype());
      UUID parent = null;
      if (notation.isPresent() && !env.isConnection(it.stereotype()))
        for (var candidate : scene.nodesAt(p)) {
          var host = scene.item(candidate);
          if (host.isPresent()
              && env.nesting(scene.type(), host.get().stereotype(), it.stereotype()).isPresent()) {
            parent = candidate;
            break;
          }
        }
      if (foreign && parent == null)
        edit = new ShowWithContents(diagramId, item, dev.architect.model.Point.of(p.x(), p.y()));
      else {
        if (notation.isEmpty()) {
          status("This diagram has no shape for " + it.stereotype().name());
          return;
        }
        var at = parent == null ? p : relative(parent, p);
        edit =
            new AddNode(
                null,
                diagramId,
                item,
                notation.get().id(),
                parent,
                null,
                dev.architect.model.Point.of(at.x(), at.y()));
      }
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

  /** Zooms to {@code z}, keeping the diagram point under ({@code x}, {@code y}) where it is. */
  void zoomAt(double z, int x, int y) {
    var at = toModel(x, y);
    setZoom(z);
    if (!(getParent() instanceof JViewport viewport)) return;
    // Lay out now so the viewport accepts a position within the new size.
    setSize(getPreferredSize());
    var o = origin();
    var view = viewport.getViewPosition();
    int dx = (int) Math.round((at.x() - o.x()) * zoom) - x;
    int dy = (int) Math.round((at.y() - o.y()) * zoom) - y;
    viewport.setViewPosition(
        new java.awt.Point(
            Math.clamp(view.x + dx, 0, Math.max(0, getWidth() - viewport.getWidth())),
            Math.clamp(view.y + dy, 0, Math.max(0, getHeight() - viewport.getHeight()))));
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
    try (var t = dev.architect.storage.Trace.Stats.start("diagram paint")) {
      paintDiagram(graphics);
    }
  }

  private void paintDiagram(Graphics graphics) {
    var g = (Graphics2D) graphics.create();
    try {
      g.setColor(Color.WHITE);
      g.fillRect(0, 0, getWidth(), getHeight());
      var o = origin();
      g.scale(zoom, zoom);
      g.translate(-o.x(), -o.y());
      var shown = preview != null ? preview : scene;
      // An armed tool marks the shapes it has picked as the selection would.
      var marked = new LinkedHashSet<>(selection);
      if (binding != null) marked.addAll(binding.picked());
      ProfileModelPainter.paint(g, shown, marked, dimmed(shown), faded(shown), scrolled, getFont());
    } finally {
      g.dispose();
    }
  }

  /**
   * While a tool is armed, the views its next click cannot use, except what its preview adds; none
   * otherwise.
   */
  Set<UUID> dimmed(ProfileScene shown) {
    if (binding == null) return Set.of();
    var usable = binding.usable(shown);
    var out = new HashSet<UUID>();
    for (var n : shown.nodes()) if (!usable.contains(n.id())) out.add(n.id());
    for (var e : shown.edges()) out.add(e.id());
    out.removeAll(previewed);
    return out;
  }

  boolean focusMode() {
    return focus;
  }

  /** Turns the focus mode on or off: see {@link #faded}. */
  void setFocusMode(boolean on) {
    if (focus == on) return;
    focus = on;
    repaint();
  }

  /**
   * In focus mode, the views drawn faded: every view but the selection's {@link #focused}
   * neighbourhood. None when the mode is off, nothing is selected or a tool is armed (which dims
   * shapes itself).
   */
  Set<UUID> faded(ProfileScene shown) {
    if (!focus || binding != null || selection.isEmpty()) return Set.of();
    var keep = focused(shown, selection);
    var out = new HashSet<UUID>();
    for (var n : shown.nodes()) if (!keep.contains(n.id())) out.add(n.id());
    for (var e : shown.edges()) if (!keep.contains(e.id())) out.add(e.id());
    return out;
  }

  /**
   * The views that stay as drawn around {@code selection}. For a selected shape: the shape, the
   * shapes nested in it, the shapes it is nested in, and every line attached to any of them with
   * all that line's ends. For a selected line: the line and all its ends (more than two for an
   * n-ary one). A line end that sits on another shape's boundary (a port) keeps that shape too.
   */
  static Set<UUID> focused(ProfileScene scene, Collection<UUID> selection) {
    var ends = new LinkedHashMap<UUID, List<UUID>>();
    for (var e : scene.edges()) {
      var view = scene.snapshot().edges().get(e.id());
      ends.put(e.id(), view == null ? List.of() : view.endViews());
    }
    var keep = new HashSet<UUID>();
    var reached = new HashSet<UUID>();
    for (var v : selection) {
      if (!scene.contains(v)) continue;
      keep.add(v);
      if (ends.containsKey(v)) {
        reached.addAll(ends.get(v));
        continue;
      }
      var own = scene.descendants(List.of(v));
      keep.addAll(own);
      for (var p = scene.parent(v); p.isPresent(); p = scene.parent(p.get())) keep.add(p.get());
      for (var line : ends.entrySet())
        if (line.getValue().stream().anyMatch(own::contains)) {
          keep.add(line.getKey());
          reached.addAll(line.getValue());
        }
    }
    for (var end : reached) {
      keep.add(end);
      if (scene.attached(end)) scene.parent(end).ifPresent(keep::add);
    }
    return keep;
  }

  /** The views the armed tool's preview adds; empty when there is no preview. */
  Set<UUID> previewed() {
    return previewed;
  }

  /** The scene drawn in place of {@link #scene()} while previewing, or null. */
  ProfileScene previewScene() {
    return preview;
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

  /**
   * Selects what a context click points at: a view already selected keeps the whole selection,
   * another view becomes the selection, and empty space clears it.
   */
  void selectForContextMenu(Pt p) {
    var view =
        scene.labelAt(p, 2).map(ProfileScene.ViewLabel::view).or(() -> scene.hit(p, tolerance()));
    if (view.isEmpty()) {
      if (!selection.isEmpty()) select(List.of());
    } else if (!selection.contains(view.get())) select(List.of(view.get()));
  }

  private void contextMenu(int x, int y) {
    for (var l : listeners) l.contextMenu(this, x, y);
  }

  /** Shift+F10 or the Menu key: the context menu at the first selected shape, else the corner. */
  private void keyboardContextMenu() {
    if (tool != null) return;
    var first = selection.stream().map(scene::node).flatMap(Optional::stream).findFirst();
    var visible = getVisibleRect();
    int x = visible.x + 8, y = visible.y + 8;
    if (first.isPresent()) {
      var b = first.get().bounds();
      var o = origin();
      int bx = (int) Math.round((b.x() - o.x()) * zoom) + 8;
      int by = (int) Math.round((b.maxY() - o.y()) * zoom);
      if (visible.contains(bx, by)) {
        x = bx;
        y = by;
      }
    }
    contextMenu(x, y);
  }

  private final class Mouse extends MouseAdapter {
    /** The platform's popup trigger (right button; Control-click on macOS) opens the menu. */
    private boolean popup(MouseEvent e) {
      if (!e.isPopupTrigger()) return false;
      if (tool != null) return true;
      requestFocusInWindow();
      pressed = null;
      selectForContextMenu(toModel(e.getX(), e.getY()));
      contextMenu(e.getX(), e.getY());
      return true;
    }

    @Override
    public void mousePressed(MouseEvent e) {
      if (popup(e) || !SwingUtilities.isLeftMouseButton(e)) return;
      // The first press of a double-click picked the shape; the second finishes the tool.
      if (tool != null && e.getClickCount() == 2) {
        finishTool();
        return;
      }
      // Double-clicking a bend of the selected line removes it.
      if (tool == null && e.getClickCount() == 2 && removeBendAt(toModel(e.getX(), e.getY())))
        return;
      // Double-clicking an element opens what it leads to, such as an activity's diagram.
      if (tool == null && e.getClickCount() == 2 && openAt(toModel(e.getX(), e.getY()))) return;
      press(toModel(e.getX(), e.getY()), e.isShiftDown() || e.isMetaDown() || e.isControlDown());
    }

    @Override
    public void mouseDragged(MouseEvent e) {
      drag(toModel(e.getX(), e.getY()));
    }

    @Override
    public void mouseReleased(MouseEvent e) {
      if (popup(e) || !SwingUtilities.isLeftMouseButton(e)) return;
      release(toModel(e.getX(), e.getY()));
    }

    @Override
    public void mouseWheelMoved(MouseWheelEvent e) {
      if (e.isControlDown() || e.isMetaDown()) {
        // A trackpad sends many fractional steps, so the zoom follows the precise rotation: 10%
        // a notch, towards the pointer.
        double rotation = e.getPreciseWheelRotation();
        if (rotation != 0) zoomAt(zoom * Math.pow(1.1, -rotation), e.getX(), e.getY());
      } else {
        // Over a selected note whose text overflows it, the wheel scrolls that text.
        var view = e.isShiftDown() ? null : scrollableAt(toModel(e.getX(), e.getY()));
        if (view != null) scrollBy(view, e.getPreciseWheelRotation() * ProfileScene.LINE);
        else
          getParent()
              .dispatchEvent(
                  SwingUtilities.convertMouseEvent(ProfileModelCanvas.this, e, getParent()));
      }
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
