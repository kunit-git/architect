package dev.architect.desktop;

import dev.architect.profiles.Capabilities;
import dev.architect.project.Project;
import dev.architect.project.ProjectManifest.ModelEntry;
import dev.architect.storage.GenericReader;
import java.awt.*;
import java.awt.event.*;
import java.util.*;
import java.util.List;
import java.util.function.Consumer;
import javax.swing.*;
import javax.swing.tree.*;

/**
 * The open project (docs/projects.md): its models, with the profile version each uses, and the
 * versions in its profile library. Double-click or Enter opens a model; the open one is bold.
 */
final class ProjectPanel extends JPanel {
  /** A model row: the entry, its name and the profile it pins. */
  record ModelRow(ModelEntry entry, String name, String profile) {
    @Override
    public String toString() {
      return name + "  —  " + profile;
    }
  }

  private final JTree tree = new JTree(new DefaultMutableTreeNode("No project"));
  private final Consumer<ModelEntry> open;
  private UUID current;

  ProjectPanel(Consumer<ModelEntry> open) {
    super(new BorderLayout());
    this.open = open;
    tree.setRootVisible(true);
    tree.getAccessibleContext().setAccessibleName("Project");
    tree.setCellRenderer(
        new DefaultTreeCellRenderer() {
          @Override
          public Component getTreeCellRendererComponent(
              JTree t,
              Object value,
              boolean sel,
              boolean exp,
              boolean leaf,
              int row,
              boolean focus) {
            super.getTreeCellRendererComponent(t, value, sel, exp, leaf, row, focus);
            var font = t.getFont();
            if (value instanceof DefaultMutableTreeNode n
                && n.getUserObject() instanceof ModelRow m
                && m.entry().id().equals(current)) setFont(font.deriveFont(Font.BOLD));
            else setFont(font);
            return this;
          }
        });
    tree.addMouseListener(
        new MouseAdapter() {
          @Override
          public void mouseClicked(MouseEvent e) {
            if (e.getClickCount() == 2) openSelected();
          }
        });
    tree.getInputMap(JComponent.WHEN_FOCUSED)
        .put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "openModel");
    tree.getActionMap()
        .put(
            "openModel",
            new AbstractAction() {
              @Override
              public void actionPerformed(ActionEvent e) {
                openSelected();
              }
            });
    add(new JScrollPane(tree), BorderLayout.CENTER);
  }

  private void openSelected() {
    var path = tree.getSelectionPath();
    if (path != null
        && path.getLastPathComponent() instanceof DefaultMutableTreeNode n
        && n.getUserObject() instanceof ModelRow m) open.accept(m.entry());
  }

  /** Shows {@code project} (null: none) with {@code currentModel} marked. */
  void show(Project project, UUID currentModel, Capabilities capabilities) {
    current = currentModel;
    if (project == null) {
      tree.setModel(new DefaultTreeModel(new DefaultMutableTreeNode("No project")));
      return;
    }
    var root = new DefaultMutableTreeNode(project.name());
    var models = new DefaultMutableTreeNode("Models (" + project.models().size() + ")");
    for (var row : rows(project, capabilities)) models.add(new DefaultMutableTreeNode(row, false));
    root.add(models);
    var library = project.profiles().repository().all();
    var profiles = new DefaultMutableTreeNode("Profiles (" + library.size() + ")");
    for (var p : library)
      profiles.add(new DefaultMutableTreeNode(p.manifest().label() + "  —  " + p.key(), false));
    root.add(profiles);
    for (var d : project.diagnostics()) root.add(new DefaultMutableTreeNode(d.toString(), false));
    tree.setModel(new DefaultTreeModel(root));
    for (int i = 0; i < tree.getRowCount(); i++) tree.expandRow(i);
  }

  /** The project's models by name, read from their folders. */
  static List<ModelRow> rows(Project project, Capabilities capabilities) {
    var rows = new ArrayList<ModelRow>();
    for (var m : project.models()) {
      var load = GenericReader.load(project.folder(m), capabilities);
      var profile =
          load.snapshot() == null
              ? "cannot be read"
              : load.snapshot().environment().root().label()
                  + " "
                  + load.snapshot().manifest().version();
      rows.add(new ModelRow(m, project.name(m, capabilities), profile));
    }
    rows.sort(Comparator.comparing(ModelRow::name, String.CASE_INSENSITIVE_ORDER));
    return rows;
  }

  /** The text of every visible row, for tests and the driver. */
  List<String> rowsText() {
    var out = new ArrayList<String>();
    for (int i = 0; i < tree.getRowCount(); i++)
      out.add(String.valueOf(tree.getPathForRow(i).getLastPathComponent()));
    return out;
  }
}
