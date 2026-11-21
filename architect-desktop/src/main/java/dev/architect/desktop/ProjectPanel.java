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
import javax.swing.*;
import javax.swing.tree.*;

/**
 * The open project (docs/projects.md): its models, with the profile version each uses, and the
 * versions in its profile library. Double-click or Enter opens a model; the open one is bold. The
 * context menu (right-click, Shift+F10 or the Menu key) opens, closes and exports the model under
 * it, creates or imports a model, and opens or closes them all; under Profiles it adds a profile
 * version to the library or upgrades the models of a profile.
 */
final class ProjectPanel extends JPanel {
  /** A model row: the entry, its name and the profile it pins. */
  record ModelRow(ModelEntry entry, String name, String profile) {
    @Override
    public String toString() {
      return name + "  —  " + profile;
    }
  }

  /** What the context menu does; the window carries it out. */
  interface Commands {
    /** Opens a model beside the others, or shows it when already open. */
    void open(ModelEntry model);

    /** Closes an open model, asking about unsaved changes. */
    void close(ModelEntry model);

    /** Writes a model, open or not, in a standard-file format. */
    void export(ModelEntry model);

    /** Opens every model of the project that is not open yet. */
    void openAll();

    /** Closes every open model, asking about each one's unsaved changes. */
    void closeAll();

    /** Creates a model in the project. */
    void newModel();

    /** Copies a model folder the user chooses into the project. */
    void importModel();

    /** Adds a profile folder the user chooses to the project's library as a new version. */
    void addProfile();

    /** Moves the models of a profile the user picks to its newest version. */
    void upgradeProfile();
  }

  private final JTree tree = new JTree(new DefaultMutableTreeNode("No project"));
  private final Commands commands;
  private Set<UUID> openModels = Set.of();
  private DefaultMutableTreeNode profilesNode;
  private int modelCount;

  ProjectPanel(Commands commands) {
    super(new BorderLayout());
    this.commands = commands;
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

          @Override
          public void mousePressed(MouseEvent e) {
            popup(e);
          }

          @Override
          public void mouseReleased(MouseEvent e) {
            popup(e);
          }
        });
    Keys.bindActivate(tree, this::openSelected);
    var keys = tree.getInputMap(JComponent.WHEN_FOCUSED);
    keys.put(KeyStroke.getKeyStroke(KeyEvent.VK_F10, InputEvent.SHIFT_DOWN_MASK), "project-popup");
    keys.put(KeyStroke.getKeyStroke(KeyEvent.VK_CONTEXT_MENU, 0), "project-popup");
    tree.getActionMap()
        .put(
            "project-popup",
            new AbstractAction() {
              @Override
              public void actionPerformed(ActionEvent e) {
                var path = tree.getLeadSelectionPath();
                var bounds = path == null ? null : tree.getPathBounds(path);
                menu()
                    .show(
                        tree,
                        bounds == null ? 0 : bounds.x + 8,
                        bounds == null ? 0 : bounds.y + bounds.height);
              }
            });
    add(new JScrollPane(tree), BorderLayout.CENTER);
  }

  /** Opens the selected model; false if no model row is selected. */
  private boolean openSelected() {
    var m = selectedModel();
    if (m == null) return false;
    commands.open(m.entry());
    return true;
  }

  /** The selected model row, or null. */
  private ModelRow selectedModel() {
    var path = tree.getSelectionPath();
    return path != null
            && path.getLastPathComponent() instanceof DefaultMutableTreeNode n
            && n.getUserObject() instanceof ModelRow m
        ? m
        : null;
  }

  private void popup(MouseEvent e) {
    if (!e.isPopupTrigger()) return;
    var path = tree.getPathForLocation(e.getX(), e.getY());
    if (path != null) tree.setSelectionPath(path);
    menu().show(tree, e.getX(), e.getY());
  }

  /** True when the selection is the Profiles row or one of its profiles. */
  private boolean profilesSelected() {
    var path = tree.getSelectionPath();
    return profilesNode != null
        && path != null
        && path.getPathCount() > 1
        && path.getPathComponent(1) == profilesNode;
  }

  /**
   * The context menu for the selection: under Profiles, what adds a profile version or upgrades the
   * models of a profile; elsewhere, on a model row what opens, closes or exports that model, and on
   * any row what creates or imports a model and opens or closes all of them.
   */
  JPopupMenu menu() {
    var menu = new JPopupMenu();
    if (profilesSelected()) {
      menu.add(item("Add Profile Version…", true, commands::addProfile));
      menu.add(item("Upgrade Models of a Profile…", modelCount > 0, commands::upgradeProfile));
      return menu;
    }
    var m = selectedModel();
    if (m != null) {
      boolean isOpen = openModels.contains(m.entry().id());
      menu.add(item("Open Model", true, () -> commands.open(m.entry())));
      menu.add(item("Close Model", isOpen, () -> commands.close(m.entry())));
      menu.add(item("Export Model…", true, () -> commands.export(m.entry())));
      menu.addSeparator();
    }
    boolean hasProject = profilesNode != null;
    menu.add(item("New Model…", hasProject, commands::newModel));
    menu.add(item("Import Model…", hasProject, commands::importModel));
    menu.addSeparator();
    menu.add(item("Open All Models", openModels.size() < modelCount, commands::openAll));
    menu.add(item("Close All Models", !openModels.isEmpty(), commands::closeAll));
    return menu;
  }

  private static JMenuItem item(String label, boolean enabled, Runnable action) {
    var item = new JMenuItem(label);
    item.setEnabled(enabled);
    item.addActionListener(e -> action.run());
    return item;
  }

  /** Selects the model row named {@code name}, for tests and the driver; false if none. */
  boolean selectModel(String name) {
    for (int i = 0; i < tree.getRowCount(); i++) {
      var path = tree.getPathForRow(i);
      if (path.getLastPathComponent() instanceof DefaultMutableTreeNode n
          && n.getUserObject() instanceof ModelRow m
          && m.name().equals(name)) {
        tree.setSelectionPath(path);
        return true;
      }
    }
    return false;
  }

  /** Selects the first row whose text starts with {@code prefix}, for tests; false if none. */
  boolean selectRow(String prefix) {
    for (int i = 0; i < tree.getRowCount(); i++) {
      var path = tree.getPathForRow(i);
      if (String.valueOf(path.getLastPathComponent()).startsWith(prefix)) {
        tree.setSelectionPath(path);
        return true;
      }
    }
    return false;
  }

  /**
   * Shows {@code project} (null: none) with its {@code open} models marked; their rows come from
   * the open snapshots, the others' from one read of their folders.
   */
  void show(Project project, Map<UUID, Snapshot> open, Capabilities capabilities) {
    this.openModels = Set.copyOf(open.keySet());
    this.modelCount = project == null ? 0 : project.models().size();
    this.profilesNode = null;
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
    profilesNode = profiles;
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
