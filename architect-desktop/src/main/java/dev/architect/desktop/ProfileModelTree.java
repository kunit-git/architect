package dev.architect.desktop;

import dev.architect.model.generic.Diagram;
import dev.architect.model.generic.Item;
import dev.architect.model.generic.Value;
import dev.architect.profiles.*;
import dev.architect.profiles.model.*;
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
 */
final class ProfileModelTree extends JTree {
  /** One tree row: an item or a diagram. */
  record Row(UUID id, String label, String kind, boolean diagram) {
    @Override
    public String toString() {
      return label + "  —  " + kind;
    }
  }

  private final DefaultTreeModel model = new DefaultTreeModel(new DefaultMutableTreeNode());

  ProfileModelTree() {
    setModel(model);
    setRootVisible(true);
    setShowsRootHandles(true);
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

  static String label(Snapshot s, UUID id) {
    var item = s.item(id).orElse(null);
    if (item == null) {
      var d = s.diagrams().get(id);
      return d == null ? id.toString() : d.name();
    }
    if (item.get("name").orElse(null) instanceof Value.Text t && !t.value().isBlank())
      return t.value();
    return s.environment()
        .stereotype(item.stereotype())
        .map(Stereotype::label)
        .orElse(item.stereotype().name());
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

  private static Row row(Object node) {
    return node instanceof DefaultMutableTreeNode n && n.getUserObject() instanceof Row r
        ? r
        : null;
  }

  /** Shows a placeholder row while no model is open. */
  void clear() {
    model.setRoot(new DefaultMutableTreeNode("No model"));
  }

  /** Rebuilds from {@code s}, keeping expansion and selection by ID. */
  void rebuild(Snapshot s, Index index) {
    var expanded = new HashSet<UUID>();
    var rootNode = (DefaultMutableTreeNode) model.getRoot();
    if (rootNode.getUserObject() instanceof Row) {
      var e = getExpandedDescendants(new TreePath(rootNode));
      if (e != null)
        while (e.hasMoreElements()) {
          var r = row(e.nextElement().getLastPathComponent());
          if (r != null) expanded.add(r.id());
        }
    }
    var selected = selectedRow();
    var root = node(s, index, s.modelId(), new HashSet<>());
    model.setRoot(root);
    expandPath(new TreePath(root));
    for (var path : paths(root))
      if (row(path.getLastPathComponent()) instanceof Row r && expanded.contains(r.id()))
        expandPath(path);
    if (selected != null) select(selected.id());
  }

  private DefaultMutableTreeNode node(Snapshot s, Index index, UUID id, Set<UUID> seen) {
    var item = s.item(id).orElseThrow();
    var n = new DefaultMutableTreeNode(new Row(id, label(s, id), kind(s, item), false));
    if (!seen.add(id)) return n;
    var diagrams = new ArrayList<Diagram>();
    for (var d : index.diagrams(id)) diagrams.add(s.diagrams().get(d));
    diagrams.sort(Comparator.comparing(Diagram::name).thenComparing(Diagram::id));
    for (var d : diagrams) {
      var type = s.environment().diagramType(d.type()).map(DiagramType::label).orElse("Diagram");
      n.add(new DefaultMutableTreeNode(new Row(d.id(), d.name(), type, true)));
    }
    var children = new ArrayList<Item>();
    for (var c : index.children(id)) children.add(s.item(c).orElseThrow());
    children.sort(dev.architect.mcp.ProfileTools.treeOrder(s));
    for (var c : children) n.add(node(s, index, c.id(), seen));
    return n;
  }

  private static List<TreePath> paths(DefaultMutableTreeNode root) {
    var out = new ArrayList<TreePath>();
    var e = root.breadthFirstEnumeration();
    while (e.hasMoreElements())
      out.add(new TreePath(((DefaultMutableTreeNode) e.nextElement()).getPath()));
    return out;
  }

  /** Selects and reveals the row of {@code id}; false if it is not in the tree. */
  boolean select(UUID id) {
    for (var path : paths((DefaultMutableTreeNode) model.getRoot()))
      if (row(path.getLastPathComponent()) instanceof Row r && r.id().equals(id)) {
        setSelectionPath(path);
        scrollPathToVisible(path);
        return true;
      }
    return false;
  }

  /** Every row label in display order, for tests and screen readers. */
  List<String> labels() {
    var out = new ArrayList<String>();
    var e = ((DefaultMutableTreeNode) model.getRoot()).preorderEnumeration();
    while (e.hasMoreElements()) if (row(e.nextElement()) instanceof Row r) out.add(r.label());
    return out;
  }
}
