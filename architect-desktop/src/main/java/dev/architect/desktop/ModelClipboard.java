package dev.architect.desktop;

import dev.architect.commands.generic.*;
import dev.architect.diagrams.Rect;
import dev.architect.model.Point;
import dev.architect.model.generic.Item;
import dev.architect.profiles.model.Names;
import java.awt.*;
import java.awt.datatransfer.StringSelection;
import java.util.*;
import java.util.List;
import java.util.function.Consumer;

/**
 * Copy, cut and paste of items within one editing session. The clipboard holds item IDs, and their
 * names as plain text on the system clipboard for other applications.
 *
 * <ul>
 *   <li>Paste after Copy duplicates the items (with {@link DuplicateItems}' copy rules) into the
 *       target if it may own them, otherwise into its nearest owner that may; paste after Cut moves
 *       them there. On a diagram, Paste duplicates them into the diagram's owner (or its nearest
 *       owner that may own them) and shows the copies at the copied layout, offset by {@value
 *       #OFFSET}; Paste as views shows the same items instead.
 *   <li>Each paste is one transaction, so one undo step; a rejected paste changes nothing.
 *   <li>The clipboard is cleared when another model is opened; items deleted since copying are
 *       skipped.
 * </ul>
 */
final class ModelClipboard {
  static final double OFFSET = 20;

  private final ModelHost host;
  private final Consumer<String> status;
  private UUID session;
  private List<UUID> ids = List.of();
  private boolean cut;

  /** Diagram layout of the copied items (from a diagram copy), by item. */
  private Map<UUID, Rect> layout = Map.of();

  ModelClipboard(ModelHost host, Consumer<String> status) {
    this.host = host;
    this.status = status;
  }

  /** The copied item IDs that still exist in the open model. */
  List<UUID> contents() {
    var state = host.workspace().state();
    if (state == null || !Objects.equals(state.sessionId(), session)) return List.of();
    return ids.stream().filter(state.snapshot()::contains).toList();
  }

  boolean isCut() {
    return cut;
  }

  boolean isEmpty() {
    return contents().isEmpty();
  }

  /**
   * Copies items (not the model root); {@code layout} gives their shapes when copied from a
   * diagram.
   */
  boolean copy(Collection<UUID> itemIds, Map<UUID, Rect> layout, boolean cut) {
    var state = host.workspace().state();
    if (state == null) return false;
    var s = state.snapshot();
    var kept = new ArrayList<UUID>();
    for (var id : new LinkedHashSet<>(itemIds)) {
      var item = s.item(id).orElse(null);
      if (item != null && item.ownerId() != null) kept.add(id);
    }
    // Copying an item copies what it owns, so owned items are not listed twice.
    kept.removeIf(id -> kept.stream().anyMatch(o -> !o.equals(id) && within(state, id, o)));
    if (kept.isEmpty()) return false;
    session = state.sessionId();
    ids = List.copyOf(kept);
    this.cut = cut;
    this.layout = Map.copyOf(layout);
    var text = new StringBuilder();
    for (var id : ids) text.append(Names.qualified(s, id)).append('\n');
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
            + " item(s)"
            + (cut ? "; paste them into their new owner" : ""));
    return true;
  }

  private static boolean within(State state, UUID id, UUID ancestor) {
    var s = state.snapshot();
    var seen = new HashSet<UUID>();
    for (var at = s.item(id).map(Item::ownerId).orElse(null);
        at != null && seen.add(at);
        at = s.item(at).map(Item::ownerId).orElse(null)) if (at.equals(ancestor)) return true;
    return false;
  }

  /** The nearest of {@code target} and its owners that may own every one of {@code items}. */
  static UUID ownerFor(State state, UUID target, Collection<UUID> items) {
    var s = state.snapshot();
    var env = s.environment();
    var seen = new HashSet<UUID>();
    for (var current = s.item(target).orElse(null);
        current != null && seen.add(current.id());
        current = current.ownerId() == null ? null : s.item(current.ownerId()).orElse(null)) {
      var owner = current;
      if (items.stream()
          .map(id -> s.item(id).orElseThrow().stereotype())
          .allMatch(st -> !env.ownerRoles(owner.stereotype(), st).isEmpty())) return owner.id();
    }
    return null;
  }

  /** Pastes into the tree: duplicates (or, after Cut, moves) into {@code target} or its owners. */
  boolean paste(UUID target) {
    var state = host.workspace().state();
    var contents = contents();
    if (state == null || contents.isEmpty() || target == null) return false;
    var s = state.snapshot();
    var owner = ownerFor(state, target, contents);
    if (owner == null) {
      host.dialogs()
          .error(
              "Cannot paste",
              "Neither '"
                  + Names.qualified(s, target)
                  + "' nor its owners can own "
                  + contents.stream().map(id -> Names.kind(s, id)).distinct().toList()
                  + ".");
      return false;
    }
    var edits = new ArrayList<Edit>();
    if (cut) for (var id : contents) edits.add(new MoveItem(id, owner));
    else edits.add(new DuplicateItems(new LinkedHashSet<>(contents), owner));
    var label =
        (cut ? "Move " : "Paste ")
            + contents.size()
            + " item(s) into '"
            + Names.qualified(s, owner)
            + "'";
    var error = host.tryExecute(label, edits);
    if (error.isPresent()) {
      host.dialogs().error(cut ? "Cannot move" : "Cannot paste", error.get());
      return false;
    }
    status.accept(
        (cut ? "Moved " : "Pasted ")
            + contents.size()
            + " item(s) into '"
            + Names.qualified(host.workspace().state().snapshot(), owner)
            + "'");
    if (cut) ids = List.of();
    return true;
  }

  /**
   * Pastes copies onto a diagram: duplicates the items that have a shape on it into its owner (or
   * the nearest owner that may own them) and adds shapes of the copies, at the copied layout offset
   * by {@value #OFFSET} (or right of everything drawn). Returns the new views.
   */
  List<UUID> pasteOnDiagram(ProfileModelCanvas canvas) {
    var state = host.workspace().state();
    var diagram = state == null ? null : state.snapshot().diagrams().get(canvas.diagramId());
    var contents = contents();
    if (diagram == null || contents.isEmpty()) return List.of();
    if (cut) {
      status.accept("Paste cut items in the tree to move them");
      return List.of();
    }
    var s = state.snapshot();
    var env = s.environment();
    var type = canvas.scene().type();
    var shapes =
        contents.stream()
            .filter(
                id ->
                    !env.isConnection(s.item(id).orElseThrow().stereotype())
                        && AddNode.defaultPresentation(
                                env, type, s.item(id).orElseThrow().stereotype())
                            .isPresent())
            .toList();
    if (shapes.isEmpty()) {
      status.accept("Nothing to paste on this diagram: it has no shape for the copied items");
      return List.of();
    }
    var owner = ownerFor(state, diagram.ownerId(), shapes);
    if (owner == null) {
      host.dialogs()
          .error("Cannot paste", "The diagram's owner and its owners cannot own the copied items.");
      return List.of();
    }
    var copies = new LinkedHashMap<UUID, UUID>();
    for (var id : shapes) copies.put(id, UUID.randomUUID());
    var edits = new ArrayList<Edit>();
    edits.add(new DuplicateItems(new LinkedHashSet<>(shapes), owner, copies));
    var views = new ArrayList<UUID>();
    var position = canvas.freePosition();
    for (var id : shapes) {
      var nodeId = UUID.randomUUID();
      var copied = layout.get(id);
      if (copied != null)
        edits.add(
            new AddNode(
                nodeId,
                diagram.id(),
                copies.get(id),
                null,
                null,
                copied.translate(OFFSET, OFFSET).toBounds()));
      else {
        edits.add(
            new AddNode(
                nodeId,
                diagram.id(),
                copies.get(id),
                null,
                null,
                null,
                Point.of(position.x(), position.y())));
        position = new dev.architect.diagrams.Pt(position.x() + 160, position.y());
      }
      views.add(nodeId);
    }
    var error = host.tryExecute("Paste " + views.size() + " item(s) on diagram", edits);
    if (error.isPresent()) {
      host.dialogs().error("Cannot paste", error.get());
      return List.of();
    }
    // Paste again offsets again, so repeated pastes do not stack exactly.
    var shifted = new HashMap<UUID, Rect>();
    layout.forEach((k, v) -> shifted.put(k, v.translate(OFFSET, OFFSET)));
    layout = Map.copyOf(shifted);
    status.accept("Pasted " + views.size() + " copy(ies) on the diagram");
    return views;
  }

  /**
   * Shows the copied items themselves on the diagram (Paste as views); items it already shows are
   * selected instead. Returns their views.
   */
  List<UUID> pasteAsViews(ProfileModelCanvas canvas) {
    var contents = contents();
    if (contents.isEmpty()) return List.of();
    var views = new ArrayList<UUID>();
    var position = canvas.freePosition();
    for (var id : contents) {
      var shown = canvas.scene().viewsOf(id);
      if (shown.isEmpty()) {
        canvas.show(id, position);
        shown = canvas.scene().viewsOf(id);
        position = new dev.architect.diagrams.Pt(position.x() + 160, position.y());
      }
      if (!shown.isEmpty()) views.add(shown.getFirst());
    }
    canvas.select(views);
    return views;
  }
}
