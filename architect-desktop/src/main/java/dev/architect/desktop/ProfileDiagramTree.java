package dev.architect.desktop;

import dev.architect.model.generic.Diagram;
import dev.architect.profiles.DiagramType;
import dev.architect.profiles.model.Names;
import dev.architect.profiles.model.Snapshot;
import java.util.*;
import javax.swing.*;
import javax.swing.tree.*;

/**
 * The diagrams of a format-2 model grouped by diagram type: one group per type (by label), each
 * listing its diagrams by name with their owner. Group expansion and selection survive rebuilds;
 * groups seen for the first time start expanded.
 */
final class ProfileDiagramTree extends JTree {
  private final DefaultTreeModel model = new DefaultTreeModel(new DefaultMutableTreeNode());
  private final Set<String> collapsed = new HashSet<>();

  ProfileDiagramTree() {
    setModel(model);
    setRootVisible(false);
    setShowsRootHandles(true);
    setCellRenderer(ProfileModelTree.treeRenderer());
    getAccessibleContext().setAccessibleName("Diagrams");
  }

  /** The selected diagram's row, or null for a group or no selection. */
  ProfileModelTree.Row selectedRow() {
    var path = getSelectionPath();
    return path == null ? null : row(path.getLastPathComponent());
  }

  private static ProfileModelTree.Row row(Object node) {
    return node instanceof DefaultMutableTreeNode n
            && n.getUserObject() instanceof ProfileModelTree.Row r
        ? r
        : null;
  }

  /** Empties the list while no model is open. */
  void clear() {
    model.setRoot(new DefaultMutableTreeNode());
  }

  /** Rebuilds from {@code s}, keeping group expansion and the selection. */
  void rebuild(Snapshot s) {
    rebuild(List.of(s));
  }

  /** Rebuilds from the open models; with several, each group is labelled "Model › Type". */
  void rebuild(List<Snapshot> models) {
    var root = (DefaultMutableTreeNode) model.getRoot();
    for (int i = 0; i < root.getChildCount(); i++) {
      var group = (DefaultMutableTreeNode) root.getChildAt(i);
      if (!(group.getUserObject() instanceof String label)) continue;
      var path = new TreePath(group.getPath());
      if (isExpanded(path)) collapsed.remove(label);
      else collapsed.add(label);
    }
    var selected = selectedRow();
    var groups = new TreeMap<String, List<Diagram>>(String.CASE_INSENSITIVE_ORDER);
    var snapshotOf = new HashMap<UUID, Snapshot>();
    for (var s : models)
      for (var d : s.diagrams().values()) {
        var label =
            models.size() == 1
                ? typeLabel(s, d)
                : dev.architect.profiles.model.Names.name(s, s.modelId()) + " › " + typeLabel(s, d);
        groups.computeIfAbsent(label, k -> new ArrayList<>()).add(d);
        snapshotOf.put(d.id(), s);
      }
    var newRoot = new DefaultMutableTreeNode();
    for (var e : groups.entrySet()) {
      var group = new DefaultMutableTreeNode(e.getKey());
      var diagrams = e.getValue();
      diagrams.sort(
          Comparator.comparing(Diagram::name, String.CASE_INSENSITIVE_ORDER)
              .thenComparing(Diagram::id));
      for (var d : diagrams) {
        var s = snapshotOf.get(d.id());
        group.add(
            new DefaultMutableTreeNode(
                new ProfileModelTree.Row(
                    d.id(), d.name(), owner(s, d), true, null, ProfileModelTree.icon(s, d))));
      }
      newRoot.add(group);
    }
    model.setRoot(newRoot);
    for (int i = 0; i < newRoot.getChildCount(); i++) {
      var group = (DefaultMutableTreeNode) newRoot.getChildAt(i);
      if (!collapsed.contains((String) group.getUserObject()))
        expandPath(new TreePath(group.getPath()));
    }
    if (selected != null) select(selected.id());
  }

  private static String typeLabel(Snapshot s, Diagram d) {
    return s.environment().diagramType(d.type()).map(DiagramType::label).orElse("Diagram");
  }

  private static String owner(Snapshot s, Diagram d) {
    return s.item(d.ownerId()).isPresent() ? Names.qualified(s, d.ownerId()) : "";
  }

  /** Selects and reveals the row of diagram {@code id}; false if it is not listed. */
  boolean select(UUID id) {
    var e = ((DefaultMutableTreeNode) model.getRoot()).depthFirstEnumeration();
    while (e.hasMoreElements()) {
      var n = (DefaultMutableTreeNode) e.nextElement();
      if (row(n) instanceof ProfileModelTree.Row r && r.id().equals(id)) {
        var path = new TreePath(n.getPath());
        setSelectionPath(path);
        scrollPathToVisible(path);
        return true;
      }
    }
    return false;
  }

  /** Group and diagram labels in display order, groups as "[label]", for tests. */
  List<String> labels() {
    var out = new ArrayList<String>();
    var e = ((DefaultMutableTreeNode) model.getRoot()).preorderEnumeration();
    while (e.hasMoreElements()) {
      var n = (DefaultMutableTreeNode) e.nextElement();
      if (row(n) instanceof ProfileModelTree.Row r) out.add(r.label());
      else if (n.getUserObject() instanceof String g) out.add("[" + g + "]");
    }
    return out;
  }
}
