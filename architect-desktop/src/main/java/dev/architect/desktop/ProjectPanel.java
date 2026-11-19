package dev.architect.desktop;

import dev.architect.profiles.Capabilities;
import dev.architect.profiles.Repository;
import dev.architect.profiles.model.Manifest;
import dev.architect.profiles.model.Names;
import dev.architect.profiles.model.Snapshot;
import dev.architect.project.Project;
import dev.architect.project.ProjectManifest.ModelEntry;
import dev.architect.storage.GenericReader;
import dev.architect.storage.Trace;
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
  private Set<UUID> openModels = Set.of();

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
                && openModels.contains(m.entry().id())) setFont(font.deriveFont(Font.BOLD));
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
    Keys.bindActivate(tree, this::openSelected);
    add(new JScrollPane(tree), BorderLayout.CENTER);
  }

  /** Opens the selected model; false if no model row is selected. */
  private boolean openSelected() {
    var path = tree.getSelectionPath();
    if (path == null
        || !(path.getLastPathComponent() instanceof DefaultMutableTreeNode n)
        || !(n.getUserObject() instanceof ModelRow m)) return false;
    open.accept(m.entry());
    return true;
  }

  /**
   * Shows {@code project} (null: none) with its {@code open} models marked; their rows come from
   * the open snapshots, the others' from one read of their folders.
   */
  void show(Project project, Map<UUID, Snapshot> open, Capabilities capabilities) {
    this.openModels = Set.copyOf(open.keySet());
    if (project == null) {
      tree.setModel(new DefaultTreeModel(new DefaultMutableTreeNode("No project")));
      return;
    }
    var stages = Trace.stages("project tab");
    var root = new DefaultMutableTreeNode(project.name());
    var library = project.profiles().repository();
    stages.mark("profiles");
    var models = new DefaultMutableTreeNode("Models (" + project.models().size() + ")");
    for (var row : rows(project, library, capabilities, open))
      models.add(new DefaultMutableTreeNode(row, false));
    root.add(models);
    stages.mark("models");
    var profiles = new DefaultMutableTreeNode("Profiles (" + library.all().size() + ")");
    for (var p : library.all())
      profiles.add(new DefaultMutableTreeNode(p.manifest().label() + "  —  " + p.key(), false));
    root.add(profiles);
    for (var d : project.diagnostics()) root.add(new DefaultMutableTreeNode(d.toString(), false));
    tree.setModel(new DefaultTreeModel(root));
    for (int i = 0; i < tree.getRowCount(); i++) tree.expandRow(i);
    stages.log();
  }

  /** Model folders this panel has read for rows, for tests: open models are not read. */
  int reads() {
    return reads;
  }

  private int reads;

  /**
   * The project's models by name: an open model's from its {@code open} snapshot, the others' from
   * their {@linkplain GenericReader#summary summaries}, which compile no profile.
   */
  List<ModelRow> rows(Project project, Capabilities capabilities, Map<UUID, Snapshot> open) {
    return rows(project, project.profiles().repository(), capabilities, open);
  }

  private List<ModelRow> rows(
      Project project, Repository library, Capabilities capabilities, Map<UUID, Snapshot> open) {
    var rows = new ArrayList<ModelRow>();
    for (var m : project.models()) {
      var folderName = m.path().substring(Project.MODELS.length() + 1);
      var snapshot = open.get(m.id());
      if (snapshot != null) {
        rows.add(
            new ModelRow(
                m,
                Names.name(snapshot, snapshot.modelId()),
                snapshot.environment().root().label() + " " + snapshot.manifest().version()));
        continue;
      }
      reads++;
      var summary = GenericReader.summary(project.folder(m)).orElse(null);
      if (summary == null) {
        rows.add(new ModelRow(m, folderName, "cannot be read"));
        continue;
      }
      var manifest = summary.manifest();
      rows.add(
          new ModelRow(
              m,
              summary.name().isBlank() ? folderName : summary.name(),
              profileLabel(manifest, library, capabilities) + " " + manifest.version()));
    }
    rows.sort(Comparator.comparing(ModelRow::name, String.CASE_INSENSITIVE_ORDER));
    return rows;
  }

  /**
   * The label of the profile a manifest pins, from the project library or the bundled profiles; its
   * ID when neither has that exact package.
   */
  private static String profileLabel(
      Manifest manifest, Repository library, Capabilities capabilities) {
    for (var repository : List.of(library, capabilities.bundledRepository())) {
      var p = repository.find(manifest.profile(), manifest.version()).orElse(null);
      if (p != null && p.digest().equals(manifest.digest())) return p.manifest().label();
    }
    return manifest.profile().toString();
  }

  /** The text of every visible row, for tests and the driver. */
  List<String> rowsText() {
    var out = new ArrayList<String>();
    for (int i = 0; i < tree.getRowCount(); i++)
      out.add(String.valueOf(tree.getPathForRow(i).getLastPathComponent()));
    return out;
  }
}
