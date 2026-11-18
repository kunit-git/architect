package dev.architect.desktop;

import dev.architect.model.generic.Diagram;
import dev.architect.model.generic.Item;
import dev.architect.profiles.*;
import dev.architect.profiles.model.*;
import java.awt.Component;
import java.awt.GraphicsEnvironment;
import java.awt.datatransfer.Transferable;
import java.util.*;
import javax.swing.*;
import javax.swing.tree.*;

/**
 * The containment tree of a format-2 model: items under their storage owners in tree order (ordered
 * items by order key, others by label) with each owner's diagrams first. Labels are the {@code
 * name} property, or the stereotype's label when there is none, so a file-defined stereotype shows
 * up without UI code. Expansion and selection survive rebuilds by ID. Items can be dragged onto a
 * diagram.
 *
 * <p>An item that exists only to be one diagram's subject (a UML interaction with its single
 * sequence diagram) shows as one row: the diagram, carrying the item as its {@link Row#subject()},
 * with the item's children under it. The item stays in the model; the tree just does not show it as
 * a separate container. Once the item has another diagram, or no diagram, it shows as usual.
 *
 * <p>An owner's connections (relationships) are listed under one {@link Folder} row after its other
 * children, sorted by type and then in tree order, so an element with many relationships stays easy
 * to navigate. Likewise the features a classifier owns in the {@link #MEMBER_FOLDERS} containment
 * roles (attributes, operations) are listed, in tree order, under one folder per role right after
 * its diagrams. Folders are presentation only: they are not in the model, and an owner with nothing
 * to put in one has none.
 */
final class ProfileModelTree extends JTree {
  /**
   * One tree row: an item or a diagram. A diagram row may carry the {@code subject} item it stands
   * for, whose children it lists and whose edits (create, paste, delete, form) it takes.
   */
  record Row(UUID id, String label, String kind, boolean diagram, UUID subject, Icon icon) {

    /** The model item this row edits: the item, a diagram's subject, or null for a diagram. */
    UUID item() {
      return diagram ? subject : id;
    }

    @Override
    public String toString() {
      return label + "  —  " + kind;
    }
  }

  /**
   * A folder grouping some of {@code owner}'s children under {@code label}; not a model element.
   */
  record Folder(UUID owner, String label, int count) {
    static final String RELATIONSHIPS = "Relationships";

    @Override
    public String toString() {
      return label + "  (" + count + ")";
    }
  }

  /** Containment roles whose children are grouped in a folder, in display order, with its label. */
  static final SequencedMap<String, String> MEMBER_FOLDERS = new LinkedHashMap<>();

  static {
    MEMBER_FOLDERS.put("ownedAttributes", "Attributes");
    MEMBER_FOLDERS.put("ownedOperations", "Operations");
  }

  private final DefaultTreeModel model = new DefaultTreeModel(new DefaultMutableTreeNode());

  ProfileModelTree() {
    setModel(model);
    setRootVisible(true);
    setShowsRootHandles(true);
    setCellRenderer(treeRenderer());
    // Throws HeadlessException without a display (CI, tests); dragging needs one anyway.
    if (!GraphicsEnvironment.isHeadless()) setDragEnabled(true);
    getAccessibleContext().setAccessibleName("Model");
    setTransferHandler(
        new TransferHandler() {
          @Override
          public int getSourceActions(JComponent c) {
            return COPY;
          }

          @Override
          protected Transferable createTransferable(JComponent c) {
            var row = selectedRow();
            return row == null || row.diagram() ? null : ProfileModelCanvas.transferable(row.id());
          }
        });
  }

  static TreeCellRenderer treeRenderer() {
    return new DefaultTreeCellRenderer() {
      @Override
      public Component getTreeCellRendererComponent(
          JTree tree,
          Object value,
          boolean selected,
          boolean expanded,
          boolean leaf,
          int row,
          boolean hasFocus) {
        super.getTreeCellRendererComponent(tree, value, selected, expanded, leaf, row, hasFocus);
        var entry = ProfileModelTree.row(value);
        if (entry != null && entry.icon() != null) setIcon(entry.icon());
        return this;
      }
    };
  }

  static String label(Snapshot s, UUID id) {
    var item = s.item(id).orElse(null);
    if (item == null) {
      var foreign = s.foreignRefs().get(id);
      if (foreign != null)
        return (foreign.name().isBlank() ? foreign.stereotype().name() : foreign.name()) + " ↗";
      var d = s.diagrams().get(id);
      return d == null ? id.toString() : d.name();
    }
    return Names.display(s.environment(), s, item);
  }

  static String kind(Snapshot s, Item item) {
    return s.environment()
        .stereotype(item.stereotype())
        .map(Stereotype::label)
        .orElse(item.stereotype().toString());
  }

  Row selectedRow() {
    var path = getSelectionPath();
    return path == null ? null : row(path.getLastPathComponent());
  }

  /** The selected folder, or null if no folder is selected. */
  Folder selectedFolder() {
    var path = getSelectionPath();
    return path == null ? null : folder(path.getLastPathComponent());
  }

  /** The owner of the selected folder, or null if no folder is selected. */
  UUID selectedFolderOwner() {
    var folder = selectedFolder();
    return folder == null ? null : folder.owner();
  }

  private static Row row(Object node) {
    return node instanceof DefaultMutableTreeNode n && n.getUserObject() instanceof Row r
        ? r
        : null;
  }

  /** Shows a placeholder row while no model is open. */
  void clear() {
    model.setRoot(new DefaultMutableTreeNode("No model"));
  }

  /** An open model the tree shows: its state and whether it has unsaved changes. */
  record Shown(Snapshot snapshot, Index index, boolean dirty) {}

  /** Rebuilds from {@code s}, keeping expansion and selection by ID. */
  void rebuild(Snapshot s, Index index) {
    rebuild(List.of(new Shown(s, index, false)));
  }

  /**
   * Rebuilds from the open models, keeping expansion and selection by ID: one model is the root;
   * several are the top-level rows under a hidden root, a model with unsaved changes marked "*".
   */
  void rebuild(List<Shown> models) {
    var expanded = new HashSet<UUID>();
    var expandedFolders = new HashSet<List<Object>>();
    var rootNode = (DefaultMutableTreeNode) model.getRoot();
    var collapsedModels = new HashSet<UUID>();
    var previousTops = isRootVisible() ? List.of(rootNode) : Collections.list(rootNode.children());
    for (var top : previousTops) {
      if (row(top) instanceof Row r
          && !top.isLeaf()
          && isCollapsed(new TreePath(model.getPathToRoot(top)))) collapsedModels.add(r.id());
    }
    if (rootNode.getChildCount() > 0) {
      var e = getExpandedDescendants(new TreePath(rootNode));
      if (e != null)
        while (e.hasMoreElements()) {
          var last = e.nextElement().getLastPathComponent();
          if (row(last) instanceof Row r) expanded.add(r.id());
          else if (folder(last) instanceof Folder f) expandedFolders.add(key(f));
        }
    }
    var selected = selectedRow();
    var selectedFolder = selectedFolder();
    DefaultMutableTreeNode root;
    var tops = new ArrayList<DefaultMutableTreeNode>();
    if (models.size() == 1) {
      var only = models.getFirst();
      root = node(only.snapshot(), only.index(), only.snapshot().modelId(), new HashSet<>());
      tops.add(root);
    } else {
      root = new DefaultMutableTreeNode("Models");
      for (var shown : models) {
        var s = shown.snapshot();
        var top = node(s, shown.index(), s.modelId(), new HashSet<>());
        if (shown.dirty() && top.getUserObject() instanceof Row r)
          top.setUserObject(
              new Row(r.id(), "* " + r.label(), r.kind(), r.diagram(), r.subject(), r.icon()));
        root.add(top);
        tops.add(top);
      }
    }
    setRootVisible(models.size() == 1);
    model.setRoot(root);
    if (!isRootVisible()) expandPath(new TreePath(root));
    for (var top : tops) {
      var path = new TreePath(top.getPath());
      if (collapsedModels.contains(row(top).id())) collapsePath(path);
      else expandPath(path);
    }
    for (var path : paths(root)) {
      var last = path.getLastPathComponent();
      if (!isVisible(path)) continue;
      if ((row(last) instanceof Row r && expanded.contains(r.id()))
          || (folder(last) instanceof Folder f && expandedFolders.contains(key(f))))
        expandPath(path);
    }
    if (selected != null) select(selected.id(), false);
    else if (selectedFolder != null) selectFolder(selectedFolder);
  }

  private DefaultMutableTreeNode node(Snapshot s, Index index, UUID id, Set<UUID> seen) {
    var item = s.item(id).orElseThrow();
    var merged = id.equals(s.modelId()) ? null : subjectDiagram(s, index, item);
    var n =
        new DefaultMutableTreeNode(
            merged == null
                ? new Row(id, label(s, id), kind(s, item), false, null, TreeIcons.forItem(s, item))
                : new Row(
                    merged.id(), merged.name(), typeLabel(s, merged), true, id, icon(s, merged)));
    if (!seen.add(id)) return n;
    if (merged == null) {
      var diagrams = new ArrayList<Diagram>();
      for (var d : index.diagrams(id)) diagrams.add(s.diagrams().get(d));
      diagrams.sort(Comparator.comparing(Diagram::name).thenComparing(Diagram::id));
      for (var d : diagrams)
        n.add(
            new DefaultMutableTreeNode(
                new Row(d.id(), d.name(), typeLabel(s, d), true, null, icon(s, d))));
    }
    var env = s.environment();
    var children = new ArrayList<Item>();
    var connections = new ArrayList<Item>();
    var members = new LinkedHashMap<String, List<Item>>();
    for (var role : MEMBER_FOLDERS.keySet()) members.put(role, new ArrayList<>());
    for (var c : index.children(id)) {
      var child = s.item(c).orElseThrow();
      if (env.isConnection(child.stereotype())) connections.add(child);
      else members.getOrDefault(env.ownerRole(item, child), children).add(child);
    }
    var order = dev.architect.mcp.ProfileTools.treeOrder(s);
    members.forEach(
        (role, list) -> {
          list.sort(order);
          addFolder(s, index, n, new Folder(id, MEMBER_FOLDERS.get(role), list.size()), list, seen);
        });
    children.sort(order);
    for (var c : children) n.add(node(s, index, c.id(), seen));
    connections.sort(Comparator.comparing((Item c) -> kind(s, c)).thenComparing(order));
    addFolder(
        s, index, n, new Folder(id, Folder.RELATIONSHIPS, connections.size()), connections, seen);
    return n;
  }

  static Icon icon(Snapshot s, Diagram diagram) {
    return TreeIcons.forDiagram(s, diagram);
  }

  /** Adds {@code folder} holding {@code items} under {@code parent}, unless there are none. */
  private void addFolder(
      Snapshot s,
      Index index,
      DefaultMutableTreeNode parent,
      Folder folder,
      List<Item> items,
      Set<UUID> seen) {
    if (items.isEmpty()) return;
    var node = new DefaultMutableTreeNode(folder);
    for (var c : items) node.add(node(s, index, c.id(), seen));
    parent.add(node);
  }

  /** Identifies a folder across rebuilds, whatever its count. */
  private static List<Object> key(Folder f) {
    return List.of(f.owner(), f.label());
  }

  private static Folder folder(Object node) {
    return node instanceof DefaultMutableTreeNode n && n.getUserObject() instanceof Folder f
        ? f
        : null;
  }

  private void selectFolder(Folder folder) {
    for (var path : paths((DefaultMutableTreeNode) model.getRoot()))
      if (folder(path.getLastPathComponent()) instanceof Folder f && key(f).equals(key(folder))) {
        if (isVisible(path)) setSelectionPath(path);
        return;
      }
  }

  /**
   * The one diagram {@code item} owns when that diagram's type declares {@code item}'s stereotype
   * as its subject, or null: the item is then shown as that diagram.
   */
  static Diagram subjectDiagram(Snapshot s, Index index, Item item) {
    var ids = index.diagrams(item.id());
    if (ids.size() != 1) return null;
    var d = s.diagrams().get(ids.iterator().next());
    var subject = s.environment().diagramType(d.type()).map(DiagramType::subject).orElse(null);
    return subject != null && s.environment().isA(item.stereotype(), subject.stereotype())
        ? d
        : null;
  }

  private static String typeLabel(Snapshot s, Diagram d) {
    return s.environment().diagramType(d.type()).map(DiagramType::label).orElse("Diagram");
  }

  private static List<TreePath> paths(DefaultMutableTreeNode root) {
    var out = new ArrayList<TreePath>();
    var e = root.breadthFirstEnumeration();
    while (e.hasMoreElements())
      out.add(new TreePath(((DefaultMutableTreeNode) e.nextElement()).getPath()));
    return out;
  }

  /**
   * Selects and reveals the row of {@code id}, or of the diagram standing for it; false if it is
   * not in the tree.
   */
  boolean select(UUID id) {
    return select(id, true);
  }

  private boolean select(UUID id, boolean reveal) {
    for (var path : paths((DefaultMutableTreeNode) model.getRoot()))
      if (row(path.getLastPathComponent()) instanceof Row r
          && (r.id().equals(id) || id.equals(r.subject()))) {
        if (!reveal && !isVisible(path)) return false;
        setSelectionPath(path);
        if (reveal) scrollPathToVisible(path);
        return true;
      }
    return false;
  }

  /** Every row label in display order, folders included, for tests and readers. */
  List<String> labels() {
    var out = new ArrayList<String>();
    var e = ((DefaultMutableTreeNode) model.getRoot()).preorderEnumeration();
    while (e.hasMoreElements()) {
      var node = e.nextElement();
      if (row(node) instanceof Row r) out.add(r.label());
      else if (folder(node) instanceof Folder f) out.add(f.label());
    }
    return out;
  }
}
