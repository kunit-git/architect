package dev.architect.desktop;

import dev.architect.commands.ModelState;
import dev.architect.model.*;
import java.util.*;
import java.util.function.BiConsumer;
import javax.swing.event.*;
import javax.swing.tree.*;

/**
 * A lazy {@link TreeModel} projecting semantic ownership: each element's children are the diagrams
 * it owns (by name), then its ordered members grouped by kind in their persisted order, then its
 * other owned elements by label. Diagrams appear under their semantic owners although they are
 * stored in a separate directory. An interaction and its single equally named sequence view share
 * one row, which opens the diagram directly. Children are computed only when the tree asks for them
 * and cached per model state, so collapsed subtrees of a large model cost nothing.
 */
public final class ModelTreeModel implements TreeModel {
  /** Above this many affected parents an update refreshes the whole tree. */
  static final int MAX_TARGETED_UPDATES = 64;

  private final List<TreeModelListener> listeners = new ArrayList<>();
  private final BiConsumer<UUID, String> renamer;
  private ModelState state;
  private Map<UUID, List<TreeRef>> cache = new HashMap<>();

  /**
   * @param renamer receives inline-edited names (element or diagram ID, new name)
   */
  public ModelTreeModel(BiConsumer<UUID, String> renamer) {
    this.renamer = Objects.requireNonNull(renamer);
  }

  public ModelState state() {
    return state;
  }

  /**
   * Replaces the whole content (a model was opened or closed). Fires no event: the root itself may
   * change, so the tree must be given the model again.
   */
  public void reset(ModelState newState) {
    state = newState;
    cache = new HashMap<>();
  }

  /**
   * Moves to a new state of the same model, refreshing only the parents whose children changed.
   *
   * @return the IDs of the refreshed parents
   */
  public Set<UUID> update(ModelState newState, ModelDelta delta) {
    var before = state;
    state = newState;
    cache = new HashMap<>();
    var parents = new LinkedHashSet<UUID>();
    delta
        .elements()
        .values()
        .forEach(
            c -> {
              if (c.before() != null && c.before().ownerId() != null)
                parents.add(c.before().ownerId());
              if (c.after() != null && c.after().ownerId() != null)
                parents.add(c.after().ownerId());
            });
    delta
        .diagrams()
        .values()
        .forEach(
            c -> {
              if (c.before() != null) parents.add(c.before().ownerId());
              if (c.after() != null) parents.add(c.after().ownerId());
            });
    var existing = new LinkedHashSet<UUID>();
    for (var id : parents) if (newState.snapshot().elements().containsKey(id)) existing.add(id);
    var rootChanged =
        before == null
            || delta.elements().containsKey(newState.snapshot().modelId())
            || existing.size() > MAX_TARGETED_UPDATES;
    if (rootChanged) {
      fire(new TreeModelEvent(this, new Object[] {getRoot()}));
      return Set.of(newState.snapshot().modelId());
    }
    for (var id : existing) {
      var path = pathTo(TreeRef.element(id));
      if (path != null) fire(new TreeModelEvent(this, path));
    }
    return existing;
  }

  /** Whether a ref still exists in the current state. */
  public boolean exists(TreeRef ref) {
    if (state == null) return false;
    var snapshot = state.snapshot();
    return ref.diagram()
        ? snapshot.diagrams().containsKey(ref.id())
        : snapshot.elements().containsKey(ref.id());
  }

  /** The ref for an element or diagram ID, or null if neither exists. */
  public TreeRef refOf(UUID id) {
    if (state == null) return null;
    if (state.snapshot().elements().containsKey(id)) return TreeRef.element(id);
    var diagram = state.snapshot().diagrams().get(id);
    if (diagram != null)
      return sequenceDiagram(diagram.ownerId())
          .filter(d -> d.id().equals(id))
          .map(d -> TreeRef.element(d.ownerId()))
          .orElse(TreeRef.diagramRef(id));
    return null;
  }

  /** The sequence view represented directly by this interaction's row, if any. */
  public Optional<Diagram> sequenceDiagram(UUID interactionId) {
    if (state == null) return Optional.empty();
    return Interactions.diagramOf(
        state.snapshot().elements().get(interactionId), state.diagrams(interactionId));
  }

  /** Resolves a visible tree row to the diagram opened by Enter or double-click. */
  public Optional<TreeRef> diagramToOpen(TreeRef ref) {
    if (!exists(ref)) return Optional.empty();
    return ref.diagram()
        ? Optional.of(ref)
        : sequenceDiagram(ref.id()).map(d -> TreeRef.diagramRef(d.id()));
  }

  /** The tree path from the root to {@code ref}, or null if it is not reachable. */
  public TreePath pathTo(TreeRef ref) {
    if (!exists(ref)) return null;
    ref = refOf(ref.id());
    var snapshot = state.snapshot();
    var nodes = new ArrayDeque<TreeRef>();
    nodes.addFirst(ref);
    var owner =
        ref.diagram()
            ? snapshot.diagrams().get(ref.id()).ownerId()
            : snapshot.elements().get(ref.id()).ownerId();
    var seen = new HashSet<UUID>();
    while (owner != null) {
      var element = snapshot.elements().get(owner);
      if (element == null || !seen.add(owner)) return null; // dangling or cyclic ownership
      nodes.addFirst(TreeRef.element(owner));
      owner = element.ownerId();
    }
    if (!nodes.getFirst().id().equals(snapshot.modelId())) return null;
    return new TreePath(nodes.toArray());
  }

  public List<TreeRef> children(TreeRef parent) {
    if (state == null || parent.diagram()) return List.of();
    return cache.computeIfAbsent(
        parent.id(),
        id -> {
          var result = new ArrayList<TreeRef>();
          var represented = sequenceDiagram(id).map(Diagram::id).orElse(null);
          for (var d : state.diagrams(id))
            if (!d.id().equals(represented)) result.add(TreeRef.diagramRef(d.id()));
          var elements = new ArrayList<>(state.children(id));
          // Stable: ordered members grouped by kind (attributes, operations, parameters, operands;
          // messages and combined fragments together), each group in its persisted order; other
          // children keep tree order (by label).
          elements.sort(
              Comparator.comparingInt(
                  (Element e) ->
                      e instanceof Element.Ordered
                          ? UmlRules.orderGroup(e.kind()).iterator().next().ordinal()
                          : Integer.MAX_VALUE));
          for (var e : elements) result.add(TreeRef.element(e.id()));
          return List.copyOf(result);
        });
  }

  @Override
  public TreeRef getRoot() {
    return state == null ? null : TreeRef.element(state.snapshot().modelId());
  }

  @Override
  public Object getChild(Object parent, int index) {
    var list = children((TreeRef) parent);
    return index >= 0 && index < list.size() ? list.get(index) : null;
  }

  @Override
  public int getChildCount(Object parent) {
    return children((TreeRef) parent).size();
  }

  @Override
  public boolean isLeaf(Object node) {
    var ref = (TreeRef) node;
    if (state == null || ref.diagram()) return true;
    if (!state.index().children(ref.id()).isEmpty()) return false;
    var represented = sequenceDiagram(ref.id()).map(Diagram::id).orElse(null);
    return state.index().diagrams(ref.id()).stream().allMatch(id -> id.equals(represented));
  }

  @Override
  public void valueForPathChanged(TreePath path, Object newValue) {
    var ref = (TreeRef) path.getLastPathComponent();
    renamer.accept(ref.id(), String.valueOf(newValue));
  }

  @Override
  public int getIndexOfChild(Object parent, Object child) {
    if (parent == null || child == null) return -1;
    return children((TreeRef) parent).indexOf(child);
  }

  @Override
  public void addTreeModelListener(TreeModelListener l) {
    listeners.add(l);
  }

  @Override
  public void removeTreeModelListener(TreeModelListener l) {
    listeners.remove(l);
  }

  private void fire(TreeModelEvent event) {
    for (var l : List.copyOf(listeners)) l.treeStructureChanged(event);
  }
}
