package dev.architect.desktop;

import dev.architect.commands.*;
import dev.architect.diagrams.*;
import dev.architect.model.*;
import java.awt.*;
import java.awt.datatransfer.StringSelection;
import java.util.*;
import java.util.List;
import java.util.function.Consumer;

/**
 * Copy, cut and paste of model elements within one editing session (ADR 0006). The clipboard holds
 * element IDs, and their names as plain text on the system clipboard for other applications.
 *
 * <ul>
 *   <li>Paste after Copy duplicates the elements (with {@link Duplicate}'s copy rules) into the
 *       target if it may own them, otherwise into its nearest owner that may; paste after Cut moves
 *       them there. On a diagram, Paste duplicates them into the owner palette creation would use
 *       and shows the copies at the copied layout, offset by {@value #OFFSET}; Paste as views shows
 *       the same elements instead.
 *   <li>Each paste is one transaction, so one undo step; a rejected paste changes nothing.
 *   <li>The clipboard is cleared when another model is opened; elements deleted since copying are
 *       skipped.
 * </ul>
 */
final class ModelClipboard {
  static final double OFFSET = 20;

  private final ModelActions actions;
  private final Consumer<String> status;
  private UUID session;
  private List<UUID> ids = List.of();
  private boolean cut;

  /** Diagram layout of the copied elements (from a diagram copy), by element. */
  private Map<UUID, Rect> layout = Map.of();

  ModelClipboard(ModelActions actions, Consumer<String> status) {
    this.actions = actions;
    this.status = status;
  }

  /** The copied element IDs that still exist in the open model. */
  List<UUID> contents() {
    var state = actions.workspace().state();
    if (state == null || !Objects.equals(state.sessionId(), session)) return List.of();
    return ids.stream().filter(state.snapshot().elements()::containsKey).toList();
  }

  boolean isCut() {
    return cut;
  }

  boolean isEmpty() {
    return contents().isEmpty();
  }

  /**
   * Copies elements (not the model root); {@code layout} gives their shapes when copied from a
   * diagram.
   */
  boolean copy(Collection<UUID> elementIds, Map<UUID, Rect> layout, boolean cut) {
    var state = actions.workspace().state();
    if (state == null) return false;
    var kept = new ArrayList<UUID>();
    for (var id : new LinkedHashSet<>(elementIds)) {
      var e = state.snapshot().elements().get(id);
      if (e != null && e.ownerId() != null) kept.add(id);
    }
    // Copying an element copies what it owns, so owned elements are not listed twice.
    kept.removeIf(id -> kept.stream().anyMatch(o -> !o.equals(id) && within(state, id, o)));
    if (kept.isEmpty()) return false;
    session = state.sessionId();
    ids = List.copyOf(kept);
    this.cut = cut;
    this.layout = Map.copyOf(layout);
    var text = new StringBuilder();
    for (var id : ids) text.append(Labels.ref(state, id)).append('\n');
    try {
      if (!GraphicsEnvironment.isHeadless())
        Toolkit.getDefaultToolkit()
            .getSystemClipboard()
            .setContents(new StringSelection(text.toString()), null);
    } catch (IllegalStateException e) {
      // The system clipboard is busy; the in-application clipboard still works.
    }
    status.accept(
        (cut ? "Cut " : "Copied ")
            + ids.size()
            + " element(s)"
            + (cut ? "; paste to move them" : "; paste to duplicate them"));
    return true;
  }

  private static boolean within(ModelState state, UUID id, UUID ancestor) {
    return ModelSearch.isWithin(state.snapshot(), id, ancestor);
  }

  /** The nearest of {@code target} and its owners that may own every element of {@code kinds}. */
  static UUID ownerFor(ModelState state, UUID target, Collection<ElementKind> kinds) {
    var seen = new HashSet<UUID>();
    for (var current = state.snapshot().elements().get(target);
        current != null && seen.add(current.id());
        current =
            current.ownerId() == null ? null : state.snapshot().elements().get(current.ownerId())) {
      var owner = current;
      if (kinds.stream().allMatch(k -> UmlRules.canOwn(owner.kind(), k))) return owner.id();
    }
    return null;
  }

  /** Pastes into the tree: duplicates (or, after Cut, moves) into {@code target} or its owners. */
  boolean paste(UUID target) {
    var state = actions.workspace().state();
    var contents = contents();
    if (state == null || contents.isEmpty() || target == null) return false;
    var kinds = contents.stream().map(id -> state.snapshot().elements().get(id).kind()).toList();
    var owner = ownerFor(state, target, kinds);
    if (owner == null) {
      actions
          .dialogs()
          .error(
              "Cannot paste",
              "Neither '"
                  + Labels.ref(state, target)
                  + "' nor its owners can own "
                  + kinds.stream().distinct().map(Labels::kind).toList()
                  + ".");
      return false;
    }
    var commands = new ArrayList<Command>();
    for (var id : contents)
      commands.add(cut ? new Move(id, owner, null) : new Duplicate(id, owner));
    var ok =
        actions.execute(
            cut ? "Cannot move" : "Cannot paste",
            (cut ? "Move " : "Paste ")
                + contents.size()
                + " element(s) into '"
                + Labels.ref(state, owner)
                + "'",
            commands);
    if (ok) {
      status.accept(
          (cut ? "Moved " : "Pasted ")
              + contents.size()
              + " element(s) into '"
              + Labels.ref(actions.workspace().state(), owner)
              + "'");
      if (cut) ids = List.of();
    }
    return ok;
  }

  /**
   * Pastes copies onto a diagram: duplicates node-kind elements into the owner palette creation
   * would use and adds views of the copies, at the copied layout offset by {@value #OFFSET} (or in
   * free space near {@code at}). Returns the new views.
   */
  List<UUID> pasteOnDiagram(UUID diagramId, Pt at) {
    var state = actions.workspace().state();
    var diagram = state == null ? null : state.snapshot().diagrams().get(diagramId);
    var contents = contents();
    if (diagram == null || contents.isEmpty()) return List.of();
    if (cut) {
      status.accept("Paste cut elements in the tree to move them");
      return List.of();
    }
    var scene = DiagramScene.of(state.snapshot(), state.index(), diagramId);
    var occupied = new ArrayList<Rect>();
    scene.nodes().forEach(n -> occupied.add(n.bounds()));
    var commands = new ArrayList<Command>();
    var views = new ArrayList<UUID>();
    var position = at;
    for (var id : contents) {
      var e = state.snapshot().elements().get(id);
      if (!UmlRules.NODE_ELEMENTS.contains(e.kind()) || e.kind() == ElementKind.PORT) continue;
      var owner = DiagramActions.ownerFor(state, diagram, e.kind());
      var copyId = UUID.randomUUID();
      var nodeId = UUID.randomUUID();
      commands.add(new Duplicate(id, owner, copyId));
      var copied = layout.get(id);
      Rect bounds;
      if (copied != null) bounds = copied.translate(OFFSET, OFFSET);
      else {
        var size =
            Notation.defaultSize(Notation.node(state.snapshot(), state.index(), e, diagram.kind()));
        var free = Arrange.freePosition(position, size, occupied);
        bounds = new Rect(free.x(), free.y(), size.width(), size.height());
        position = new Pt(bounds.maxX() + Arrange.GAP, bounds.y());
      }
      occupied.add(bounds);
      commands.add(new AddNode(nodeId, diagramId, copyId, bounds.toBounds()));
      views.add(nodeId);
    }
    if (commands.isEmpty()) {
      status.accept("Nothing to paste on a diagram: only shapes (not members or ports) are pasted");
      return List.of();
    }
    var ok =
        actions.execute(
            "Cannot paste", "Paste " + views.size() + " element(s) on diagram", commands);
    if (!ok) return List.of();
    // Paste again offsets again, so repeated pastes do not stack exactly.
    var shifted = new HashMap<UUID, Rect>();
    layout.forEach((k, v) -> shifted.put(k, v.translate(OFFSET, OFFSET)));
    layout = Map.copyOf(shifted);
    status.accept("Pasted " + views.size() + " copy(ies) on the diagram");
    return views;
  }
}
