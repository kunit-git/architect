package dev.architect.desktop;

import dev.architect.commands.CommandException;
import dev.architect.commands.generic.*;
import dev.architect.diagrams.profile.ProfileScene;
import dev.architect.diagrams.profile.ProfileSvg;
import dev.architect.model.Diagnostic;
import dev.architect.profiles.*;
import dev.architect.profiles.model.Snapshot;
import dev.architect.storage.*;
import java.awt.*;
import java.awt.event.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.List;
import java.util.function.Consumer;
import javax.swing.*;

/**
 * The desktop editor of a format-2 model (PLAN_PROFILE.md §8.2, milestone 3): a containment tree,
 * diagram tabs with palettes, a property form and a problems list, all generated from the model's
 * selected profile. Creation menus list the stereotypes an item may own and the diagram types it
 * may own; palettes are the diagram types' tools; forms are the stereotypes' descriptors. Every
 * edit is a generic command through one {@link ProfileModelWorkspace}, so it is one undo step,
 * checked by the profile's rules exactly as in headless commands and MCP.
 *
 * <p>The profile menu supports file-based authoring: validate a profile folder, preview it in a
 * temporary sample model built by {@link ProfilePreview}, and create a model selecting it. The
 * model pins the profile's packages, so it opens offline on another installation.
 */
final class ProfileModelPanel extends JPanel {
  private final ProfileModelWorkspace workspace;
  private final Dialogs dialogs;
  private final ProfileModelTree tree = new ProfileModelTree();
  private final JTabbedPane tabs = new JTabbedPane();
  private final ProfileModelForm form;
  private final DefaultListModel<Finding> problems = new DefaultListModel<>();
  private final JList<Finding> problemList = new JList<>(problems);
  private final JLabel status = new JLabel(" ");
  private final Map<UUID, ProfileModelCanvas> canvases = new LinkedHashMap<>();
  private final Map<String, Action> actions = new LinkedHashMap<>();
  private Consumer<String> titleListener = t -> {};
  private Runnable exitHandler = () -> {};
  private Path previewDirectory;
  private boolean syncing;

  ProfileModelPanel(ProfileModelWorkspace workspace, Dialogs dialogs) {
    super(new BorderLayout());
    this.workspace = workspace;
    this.dialogs = dialogs;
    this.form = new ProfileModelForm(workspace, dialogs, this::rejected);
    var right = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, tabs, form);
    right.setResizeWeight(0.75);
    var main = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, new JScrollPane(tree), right);
    main.setResizeWeight(0.2);
    problemList.getAccessibleContext().setAccessibleName("Problems");
    problemList.setCellRenderer(
        (list, value, index, selected, focus) -> {
          var l = new JLabel(problemText(value));
          l.setOpaque(true);
          l.setBackground(selected ? list.getSelectionBackground() : list.getBackground());
          l.setForeground(selected ? list.getSelectionForeground() : list.getForeground());
          return l;
        });
    problemList.addMouseListener(
        new MouseAdapter() {
          @Override
          public void mouseClicked(MouseEvent e) {
            if (e.getClickCount() == 2) navigateToProblem();
          }
        });
    var problemsScroll = new JScrollPane(problemList);
    problemsScroll.setPreferredSize(new Dimension(200, 110));
    var center = new JSplitPane(JSplitPane.VERTICAL_SPLIT, main, problemsScroll);
    center.setResizeWeight(0.85);
    add(center, BorderLayout.CENTER);
    status.setBorder(BorderFactory.createEmptyBorder(2, 6, 2, 6));
    add(status, BorderLayout.SOUTH);
    tree.addTreeSelectionListener(e -> treeSelected());
    tree.addMouseListener(
        new MouseAdapter() {
          @Override
          public void mousePressed(MouseEvent e) {
            popup(e);
          }

          @Override
          public void mouseReleased(MouseEvent e) {
            popup(e);
          }

          @Override
          public void mouseClicked(MouseEvent e) {
            var row = tree.selectedRow();
            if (e.getClickCount() == 2 && row != null && row.diagram()) openDiagram(row.id());
          }
        });
    tabs.addChangeListener(e -> canvasSelected());
    workspace.addListener(
        new ProfileModelWorkspace.Listener() {
          @Override
          public void modelChanged(dev.architect.commands.generic.Event event) {
            refresh();
          }

          @Override
          public void workspaceChanged() {
            refresh();
          }
        });
    defineActions();
    refresh();
  }

  // ------------------------------------------------------------------ accessors for tests

  ProfileModelWorkspace workspace() {
    return workspace;
  }

  ProfileModelTree tree() {
    return tree;
  }

  ProfileModelForm form() {
    return form;
  }

  String status() {
    return status.getText();
  }

  Action action(String name) {
    return actions.get(name);
  }

  List<Finding> problems() {
    return Collections.list(problems.elements());
  }

  Optional<ProfileModelCanvas> activeCanvas() {
    return tabs.getSelectedComponent() instanceof JComponent c
            && c.getClientProperty("canvas") instanceof ProfileModelCanvas canvas
        ? Optional.of(canvas)
        : Optional.empty();
  }

  void setTitleListener(Consumer<String> listener) {
    titleListener = Objects.requireNonNull(listener);
    updateTitle();
  }

  void setExitHandler(Runnable handler) {
    exitHandler = Objects.requireNonNull(handler);
  }

  void setStatus(String text) {
    status.setText(text.isEmpty() ? " " : text);
  }

  private void rejected(Exception e) {
    if (e instanceof CommandException c)
      setStatus(
          "Not changed: "
              + c.problems().stream()
                  .map(d -> d.message())
                  .reduce((a, b) -> a + "; " + b)
                  .orElse(c.getMessage()));
    else setStatus(e.getMessage());
    Toolkit.getDefaultToolkit().beep();
  }

  // ------------------------------------------------------------------ lifecycle

  /** Opens a format-2 model directory; closes the current one first. */
  boolean open(Path dir) {
    if (!closeModel()) return false;
    if (GenericReader.formatVersion(dir).orElse(0) != 2) {
      dialogs.error(
          "Cannot open model", dir + " is not a model of native format 2 (a profile model).");
      return false;
    }
    try {
      workspace.open(dir);
    } catch (ModelLockedException e) {
      dialogs.error(
          "Model is in use",
          "Another Architect window or process is editing this model.\n\n" + e.getMessage());
      return false;
    } catch (ModelNotWritableException e) {
      dialogs.error(
          "Cannot open model",
          "The model cannot be edited:\n"
              + String.join(
                  "\n",
                  e.diagnostics().stream()
                      .filter(Diagnostic::isError)
                      .map(Diagnostic::toString)
                      .toList()));
      return false;
    } catch (IOException | RuntimeException e) {
      dialogs.error("Cannot open model", String.valueOf(e.getMessage()));
      return false;
    }
    openFirstDiagram();
    var root = workspace.state().snapshot().environment().root();
    setStatus("Opened " + dir + " · profile " + root.id() + "@" + root.packageVersion());
    return true;
  }

  /**
   * Asks for a profile folder, validates it, then for an empty model folder and a name; creates a
   * model selecting the profile with one diagram of its first entry type, saved, and opens it.
   */
  boolean newModel() {
    if (!closeModel()) return false;
    var profileDir = dialogs.chooseDirectory("New model: choose the profile folder", "Use profile");
    if (profileDir == null) return false;
    var loaded = load(profileDir);
    if (loaded == null) return false;
    var dir = dialogs.chooseDirectory("New model: choose an empty or new folder", "Create");
    if (dir == null) return false;
    var defaultName = dir.getFileName() == null ? "Model" : dir.getFileName().toString();
    var name = dialogs.askText("New model", "Model name:", defaultName);
    if (name == null) return false;
    try {
      workspace.create(dir, name.strip(), loaded.environment());
      var env = loaded.environment();
      var root = workspace.state().snapshot().modelId();
      var rootStereotype = workspace.state().snapshot().item(root).orElseThrow().stereotype();
      for (var typeId : env.entryDiagrams()) {
        var type = env.diagramType(typeId).orElseThrow();
        if (env.isAnyOf(rootStereotype, type.owners())) {
          workspace.execute(new CreateDiagram(typeId, root, type.label()));
          break;
        }
      }
      workspace.save();
    } catch (IllegalArgumentException | IOException | CommandException e) {
      dialogs.error("Cannot create model", String.valueOf(e.getMessage()));
      return false;
    }
    openFirstDiagram();
    setStatus(
        "Created model '"
            + name.strip()
            + "' selecting "
            + loaded.environment().root().id()
            + "@"
            + loaded.environment().root().packageVersion());
    return true;
  }

  boolean openModel() {
    var dir = dialogs.chooseDirectory("Open model folder", "Open");
    return dir != null && open(dir);
  }

  boolean save() {
    if (!workspace.isOpen()) return false;
    try {
      var result = workspace.save();
      setStatus(
          "Saved: "
              + result.written().size()
              + " written, "
              + result.deleted().size()
              + " deleted");
      return true;
    } catch (ExternalChangeException e) {
      dialogs.error(
          "Files changed on disk",
          "Model files changed since they were loaded; nothing was written. Reload first.\n"
              + String.join("\n", e.paths()));
    } catch (IOException e) {
      dialogs.error("Save failed", String.valueOf(e.getMessage()));
    }
    updateTitle();
    return false;
  }

  /** Closes the model, asking about unsaved changes; false if the user cancelled. */
  boolean closeModel() {
    if (!workspace.isOpen()) return true;
    if (workspace.session().isDirty() && previewDirectory == null)
      switch (dialogs.unsaved(modelName())) {
        case SAVE -> {
          if (!save()) return false;
        }
        case DISCARD -> {}
        case CANCEL -> {
          return false;
        }
      }
    try {
      workspace.close();
    } catch (IOException e) {
      dialogs.error("Close failed", String.valueOf(e.getMessage()));
    }
    canvases.clear();
    tabs.removeAll();
    if (previewDirectory != null) {
      try {
        try (var walk = Files.walk(previewDirectory)) {
          for (var p : walk.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(p);
        }
      } catch (IOException e) {
        setStatus("Could not delete the preview folder " + previewDirectory);
      }
      previewDirectory = null;
    }
    refresh();
    return true;
  }

  boolean prepareExit() {
    return closeModel();
  }

  void reload() {
    if (!workspace.isOpen()) return;
    try {
      var result = workspace.reload();
      switch (result.outcome()) {
        case UNCHANGED -> setStatus("No changes on disk");
        case RELOADED -> setStatus("Reloaded " + result.changedPaths().size() + " changed file(s)");
        case CONFLICT ->
            dialogs.error(
                "Cannot reload",
                "Changes on disk conflict with unsaved edits of: " + result.conflicts());
        case BLOCKED ->
            dialogs.error(
                "Cannot reload",
                String.join(
                    "\n", result.diagnostics().stream().map(Diagnostic::toString).toList()));
      }
    } catch (IOException e) {
      dialogs.error("Reload failed", String.valueOf(e.getMessage()));
    }
  }

  private String modelName() {
    var s = workspace.state().snapshot();
    return ProfileModelTree.label(s, s.modelId());
  }

  // ------------------------------------------------------------------ profiles

  /** Loads a profile folder; shows its problems and returns null when it does not compile. */
  private Profiles.Loaded load(Path profileDir) {
    var loaded = Profiles.load(profileDir, List.of(), workspace.runtime().capabilities());
    if (!loaded.ok()) {
      dialogs.showText(
          "Profile has errors",
          "The profile in " + profileDir + " cannot be used:",
          String.join("\n", loaded.problems().stream().map(Diagnostic::toString).toList()));
      return null;
    }
    return loaded;
  }

  /** Validates a profile folder and shows the outcome (PLAN_PROFILE.md §11 step 3). */
  void validateProfile() {
    var dir = dialogs.chooseDirectory("Validate profile: choose the profile folder", "Validate");
    if (dir == null) return;
    var loaded = Profiles.load(dir, List.of(), workspace.runtime().capabilities());
    var lines = new ArrayList<String>();
    for (var d : loaded.problems()) lines.add(d.toString());
    if (loaded.ok()) {
      var env = loaded.environment();
      lines.add(
          "Profile "
              + env.root().key()
              + " is valid: "
              + env.stereotypes().size()
              + " stereotype(s), "
              + env.diagramTypes().size()
              + " diagram type(s), "
              + env.constraints().size()
              + " constraint(s); environment "
              + env.digest());
    }
    dialogs.showText(
        loaded.ok() ? "Profile is valid" : "Profile has errors",
        dir.toString(),
        String.join("\n", lines));
  }

  /**
   * Builds the sample model of a draft profile in a temporary folder and opens it (PLAN_PROFILE.md
   * §11 step 4); the folder is deleted when the preview is closed.
   */
  void previewProfile() {
    var dir = dialogs.chooseDirectory("Preview profile: choose the profile folder", "Preview");
    if (dir == null) return;
    var loaded = load(dir);
    if (loaded == null || !closeModel()) return;
    var result =
        ProfilePreview.run(loaded.environment(), UUID::randomUUID, workspace.runtime().layouts());
    Path temp;
    try {
      temp = Files.createTempDirectory("architect-preview-");
      Files.delete(temp);
      try (var store = GenericStore.create(temp, result.snapshot())) {}
    } catch (IOException e) {
      dialogs.error("Cannot preview", String.valueOf(e.getMessage()));
      return;
    }
    if (!open(temp)) return;
    previewDirectory = temp;
    updateTitle();
    var report = new ArrayList<String>();
    for (var step : result.steps()) report.add(step.toString());
    result
        .sceneProblems()
        .forEach((d, ps) -> ps.forEach(p -> report.add("scene: " + p.code() + " " + p.message())));
    for (var f : result.findings()) report.add(f.toString());
    dialogs.showText(
        "Profile preview",
        "A temporary sample model of "
            + loaded.environment().root().key()
            + (result.complete() ? "; every palette tool ran." : "; some tools did not run.")
            + " It is deleted when you close it.",
        String.join("\n", report));
  }

  /** Shows the selected profile, its versions, digests, packages, capabilities and diagnostics. */
  void profileInfo() {
    if (!workspace.isOpen()) return;
    var s = workspace.state().snapshot();
    dialogs.showText("Profile information", "The language of this model", profileText(s));
  }

  String profileText(Snapshot s) {
    var env = s.environment();
    var root = env.root();
    var out = new StringBuilder();
    out.append("Profile: ").append(root.label()).append(" (").append(root.id()).append(")\n");
    out.append("Package version: ").append(root.packageVersion()).append('\n');
    out.append("Package digest: ").append(s.manifest().digest()).append('\n');
    out.append("Environment digest: ").append(env.digest()).append('\n');
    if (root.baseline() != null)
      out.append("Language baseline: ").append(root.baseline()).append('\n');
    out.append("Licence: ").append(root.license()).append('\n');
    out.append("Packages:\n");
    for (var p : env.lock().packages())
      out.append("  ")
          .append(p.id())
          .append('@')
          .append(p.version())
          .append(' ')
          .append(p.digest())
          .append('\n');
    var capabilities =
        env.packages().stream()
            .flatMap(p -> p.manifest().capabilities().stream())
            .map(c -> c.id() + "/" + c.version())
            .distinct()
            .sorted()
            .toList();
    out.append("Capabilities: ")
        .append(capabilities.isEmpty() ? "none" : String.join(", ", capabilities))
        .append('\n');
    out.append("Stereotypes: ").append(env.stereotypes().size());
    out.append(", diagram types: ").append(env.diagramTypes().size());
    out.append(", constraints: ").append(env.constraints().size()).append('\n');
    var findings = workspace.state().findings();
    long errors = findings.stream().filter(f -> f.diagnostic().isError()).count();
    out.append("Diagnostics: ")
        .append(errors)
        .append(" error(s), ")
        .append(findings.size() - errors)
        .append(" warning(s)\n");
    for (var d : workspace.session().storageDiagnostics())
      out.append("  storage: ").append(d).append('\n');
    return out.toString();
  }

  // ------------------------------------------------------------------ creation

  /** The concrete non-connection stereotypes {@code owner} may own, by label. */
  List<StereotypeId> creatable(UUID owner) {
    var s = workspace.state().snapshot();
    var env = s.environment();
    var item = s.item(owner).orElse(null);
    if (item == null) return List.of();
    var targets = new HashSet<StereotypeId>();
    for (var c : env.containments(item.stereotype())) targets.addAll(c.targets());
    if (targets.isEmpty()) return List.of();
    return env.concrete(targets).stream()
        .filter(id -> !env.isConnection(id))
        .sorted(Comparator.comparing((StereotypeId id) -> env.stereotype(id).orElseThrow().label()))
        .toList();
  }

  /** The diagram types {@code owner} may own. */
  List<DiagramType> diagramTypes(UUID owner) {
    var s = workspace.state().snapshot();
    var env = s.environment();
    var item = s.item(owner).orElse(null);
    if (item == null) return List.of();
    return env.diagramTypes().stream()
        .filter(t -> env.isAnyOf(item.stereotype(), t.owners()))
        .toList();
  }

  /** Creates an item of {@code stereotype} under {@code owner}, named after its label. */
  UUID createItem(UUID owner, StereotypeId stereotype) {
    var env = workspace.state().snapshot().environment();
    var values = new HashMap<String, Value>();
    var label = env.stereotype(stereotype).orElseThrow().label();
    if (env.property(stereotype, "name")
        .filter(p -> !p.many() && p.type() == ValueType.Primitive.TEXT)
        .isPresent()) values.put("name", new Value.Text("New " + label));
    try {
      var id = workspace.execute(new CreateItem(stereotype, owner, values)).created().getFirst();
      tree.select(id);
      return id;
    } catch (CommandException e) {
      rejected(e);
      return null;
    }
  }

  UUID createDiagram(UUID owner, DiagramType type) {
    var name = dialogs.askText("New " + type.label(), "Diagram name:", type.label());
    if (name == null || name.isBlank()) return null;
    try {
      var id =
          workspace.execute(new CreateDiagram(type.id(), owner, name.strip())).created().getFirst();
      openDiagram(id);
      return id;
    } catch (CommandException e) {
      rejected(e);
      return null;
    }
  }

  /** Deletes the selected items after showing what the deletion removes. */
  void deleteSelection() {
    var ids = selectedItems();
    if (ids.isEmpty()) return;
    var s = workspace.state().snapshot();
    var diagrams = ids.stream().filter(s.diagrams()::containsKey).toList();
    var items = ids.stream().filter(id -> s.item(id).isPresent()).toList();
    try {
      if (!items.isEmpty()) {
        var impact = workspace.session().editor().previewDelete(items);
        if (!dialogs.confirm(
            "Delete from model",
            "Delete "
                + impact.deleted().size()
                + " item(s), "
                + impact.diagrams().size()
                + " diagram(s) and "
                + impact.views().size()
                + " view(s), and update "
                + impact.updated().size()
                + " referring item(s)?")) return;
      } else if (!dialogs.confirm("Delete diagram", "Delete " + diagrams.size() + " diagram(s)?"))
        return;
      var edits = new ArrayList<Edit>();
      if (!items.isEmpty()) edits.add(new DeleteItems(new TreeSet<>(items)));
      if (!diagrams.isEmpty()) edits.add(new RemoveViews(new TreeSet<>(diagrams)));
      workspace.execute("Delete", edits);
    } catch (CommandException e) {
      rejected(e);
    }
  }

  /** The tree selection's ID, or the items of the active canvas's selection. */
  private List<UUID> selectedItems() {
    if (tree.hasFocus() || activeCanvas().isEmpty() || activeCanvas().get().selection().isEmpty()) {
      var row = tree.selectedRow();
      return row == null || row.id().equals(workspace.state().snapshot().modelId())
          ? List.of()
          : List.of(row.id());
    }
    return activeCanvas().get().selectedItems();
  }

  // ------------------------------------------------------------------ diagrams

  ProfileModelCanvas openDiagram(UUID diagramId) {
    var existing = canvases.get(diagramId);
    if (existing != null) {
      for (int i = 0; i < tabs.getTabCount(); i++)
        if (tabs.getComponentAt(i) instanceof JComponent c
            && c.getClientProperty("canvas") == existing) tabs.setSelectedIndex(i);
      return existing;
    }
    var s = workspace.state().snapshot();
    var diagram = s.diagrams().get(diagramId);
    if (diagram == null) return null;
    var canvas = new ProfileModelCanvas(workspace, diagramId, this::rejected);
    canvas.addListener(
        new ProfileModelCanvas.Listener() {
          @Override
          public void selectionChanged(ProfileModelCanvas c) {
            canvasSelected();
          }

          @Override
          public void status(String text) {
            setStatus(text);
          }
        });
    var editor = new JPanel(new BorderLayout());
    editor.putClientProperty("canvas", canvas);
    editor.add(
        palette(canvas, s.environment().diagramType(diagram.type()).orElse(null)),
        BorderLayout.NORTH);
    editor.add(new JScrollPane(canvas), BorderLayout.CENTER);
    canvases.put(diagramId, canvas);
    tabs.addTab(diagram.name(), editor);
    tabs.setSelectedComponent(editor);
    return canvas;
  }

  /** The diagram type's palette: one button per tool, grouped, plus the selection tool. */
  private JToolBar palette(ProfileModelCanvas canvas, DiagramType type) {
    var bar = new JToolBar();
    bar.setFloatable(false);
    bar.getAccessibleContext().setAccessibleName("Palette");
    var select = new JButton("Select");
    select.addActionListener(e -> canvas.cancelTool());
    bar.add(select);
    if (type != null)
      for (var group : type.palette()) {
        bar.addSeparator();
        var groupLabel = new JLabel(group.label() + ": ");
        groupLabel.setForeground(Color.GRAY);
        bar.add(groupLabel);
        for (var t : group.tools()) {
          var b = new JButton(t.label());
          b.setName("tool:" + t.id());
          b.getAccessibleContext().setAccessibleName(t.label() + " tool");
          b.setToolTipText(type.recipe(t.recipe()).map(Recipe::label).orElse(t.label()));
          b.addActionListener(
              e -> {
                canvas.useTool(t);
                canvas.requestFocusInWindow();
              });
          bar.add(b);
        }
      }
    return bar;
  }

  private void openFirstDiagram() {
    var s = workspace.state().snapshot();
    s.diagrams().values().stream()
        .sorted(
            Comparator.comparing(dev.architect.profiles.model.Diagram::name)
                .thenComparing(d -> d.id()))
        .findFirst()
        .ifPresent(d -> openDiagram(d.id()));
  }

  /** Writes the active diagram as SVG, the same bytes as the CLI export. */
  void exportSvg() {
    var canvas = activeCanvas().orElse(null);
    if (canvas == null) return;
    var diagram = canvas.scene().diagram();
    var file = dialogs.chooseSaveFile("Export diagram as SVG", diagram.name(), ".svg");
    if (file == null) return;
    var scene =
        ProfileScene.of(workspace.state().snapshot(), diagram.id(), workspace.runtime().layouts());
    try {
      Files.writeString(file, ProfileSvg.write(scene), StandardCharsets.UTF_8);
      setStatus("Exported diagram '" + diagram.name() + "' to " + file);
    } catch (IOException e) {
      dialogs.error("Export failed", String.valueOf(e.getMessage()));
    }
  }

  // ------------------------------------------------------------------ refresh and selection

  private void refresh() {
    var state = workspace.state();
    syncing = true;
    try {
      if (state == null) {
        tree.setModel(
            new javax.swing.tree.DefaultTreeModel(
                new javax.swing.tree.DefaultMutableTreeNode("No model")));
        problems.clear();
        form.show(null);
      } else {
        tree.rebuild(state.snapshot(), state.index());
        for (var it = canvases.entrySet().iterator(); it.hasNext(); ) {
          var e = it.next();
          if (!state.snapshot().diagrams().containsKey(e.getKey())) {
            for (int i = tabs.getTabCount() - 1; i >= 0; i--)
              if (tabs.getComponentAt(i) instanceof JComponent c
                  && c.getClientProperty("canvas") == e.getValue()) tabs.removeTabAt(i);
            it.remove();
          } else {
            e.getValue().refresh();
            for (int i = 0; i < tabs.getTabCount(); i++)
              if (tabs.getComponentAt(i) instanceof JComponent c
                  && c.getClientProperty("canvas") == e.getValue())
                tabs.setTitleAt(i, state.snapshot().diagrams().get(e.getKey()).name());
          }
        }
        problems.clear();
        for (var f : state.findings()) problems.addElement(f);
        form.rebuild();
      }
    } finally {
      syncing = false;
    }
    updateActions();
    updateTitle();
  }

  private void treeSelected() {
    if (syncing) return;
    var row = tree.selectedRow();
    if (row == null) return;
    if (!row.diagram()) {
      form.show(row.id());
      activeCanvas().ifPresent(c -> c.reveal(row.id()));
    }
    updateActions();
  }

  private void canvasSelected() {
    if (syncing) return;
    var canvas = activeCanvas().orElse(null);
    if (canvas == null) return;
    var items = canvas.selectedItems();
    if (!items.isEmpty()) {
      syncing = true;
      try {
        tree.select(items.getFirst());
      } finally {
        syncing = false;
      }
      form.show(items.getFirst());
    }
    updateActions();
  }

  private void navigateToProblem() {
    var f = problemList.getSelectedValue();
    if (f == null || f.diagnostic().ids().isEmpty()) return;
    var id = f.diagnostic().ids().getFirst();
    var s = workspace.state().snapshot();
    if (s.nodes().containsKey(id)) {
      var canvas = openDiagram(s.nodes().get(id).diagramId());
      canvas.select(List.of(id));
    } else if (s.edges().containsKey(id)) {
      var canvas = openDiagram(s.edges().get(id).diagramId());
      canvas.select(List.of(id));
    } else if (s.diagrams().containsKey(id)) openDiagram(id);
    else tree.select(id);
  }

  private static String problemText(Finding f) {
    var d = f.diagnostic();
    return (d.isError() ? "Error " : "Warning ") + d.code() + ": " + d.message();
  }

  private void updateTitle() {
    if (!workspace.isOpen()) {
      titleListener.accept("Architect");
      return;
    }
    var s = workspace.state().snapshot();
    var root = s.environment().root();
    titleListener.accept(
        (workspace.session().isDirty() && previewDirectory == null ? "*" : "")
            + (previewDirectory != null ? "Preview of " : "")
            + modelName()
            + " — "
            + root.label()
            + " "
            + root.packageVersion()
            + " — Architect");
  }

  // ------------------------------------------------------------------ actions and menus

  private Action define(String name, String label, KeyStroke key, Runnable run) {
    var a =
        new AbstractAction(label) {
          @Override
          public void actionPerformed(ActionEvent e) {
            run.run();
          }
        };
    if (key != null) a.putValue(Action.ACCELERATOR_KEY, key);
    actions.put(name, a);
    return a;
  }

  private static KeyStroke key(int code, int modifiers) {
    return KeyStroke.getKeyStroke(
        code, modifiers | Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx());
  }

  private void defineActions() {
    define("new", "New Profile Model…", null, this::newModel);
    define("open", "Open…", key(KeyEvent.VK_O, 0), this::openModel);
    define("save", "Save", key(KeyEvent.VK_S, 0), this::save);
    define("close", "Close", null, this::closeModel);
    define("reload", "Reload from Disk", null, this::reload);
    define("export", "Export Diagram as SVG…", null, this::exportSvg);
    define("info", "Profile Information…", null, this::profileInfo);
    define(
        "exit",
        "Close Window",
        key(KeyEvent.VK_W, InputEvent.SHIFT_DOWN_MASK),
        () -> {
          if (prepareExit()) exitHandler.run();
        });
    define(
        "undo",
        "Undo",
        key(KeyEvent.VK_Z, 0),
        () -> {
          if (workspace.isOpen()) workspace.undo();
        });
    define(
        "redo",
        "Redo",
        key(KeyEvent.VK_Z, InputEvent.SHIFT_DOWN_MASK),
        () -> {
          if (workspace.isOpen()) workspace.redo();
        });
    define("delete", "Delete from Model…", key(KeyEvent.VK_DELETE, 0), this::deleteSelection);
    define(
        "remove",
        "Remove from Diagram",
        null,
        () -> activeCanvas().ifPresent(ProfileModelCanvas::removeSelectedViews));
    define("validate", "Validate Profile Folder…", null, this::validateProfile);
    define("preview", "Preview Profile Folder…", null, this::previewProfile);
  }

  private void updateActions() {
    boolean open = workspace.isOpen();
    for (var name : List.of("save", "close", "reload", "info", "delete", "remove"))
      actions.get(name).setEnabled(open);
    actions.get("undo").setEnabled(open && workspace.session().editor().canUndo());
    actions.get("redo").setEnabled(open && workspace.session().editor().canRedo());
    actions.get("export").setEnabled(open && activeCanvas().isPresent());
    if (open) {
      actions
          .get("undo")
          .putValue(
              Action.NAME,
              workspace.session().editor().nextUndo().map(t -> "Undo " + t.label()).orElse("Undo"));
      actions
          .get("redo")
          .putValue(
              Action.NAME,
              workspace.session().editor().nextRedo().map(t -> "Redo " + t.label()).orElse("Redo"));
    }
  }

  JMenuBar menuBar() {
    var bar = new JMenuBar();
    var file = new JMenu("File");
    for (var name : List.of("new", "open", "save", "close", "reload"))
      file.add(new JMenuItem(actions.get(name)));
    file.addSeparator();
    file.add(new JMenuItem(actions.get("export")));
    file.add(new JMenuItem(actions.get("info")));
    file.addSeparator();
    file.add(new JMenuItem(actions.get("exit")));
    bar.add(file);
    var edit = new JMenu("Edit");
    for (var name : List.of("undo", "redo")) edit.add(new JMenuItem(actions.get(name)));
    edit.addSeparator();
    edit.add(new JMenuItem(actions.get("remove")));
    edit.add(new JMenuItem(actions.get("delete")));
    bar.add(edit);
    var model = new JMenu("Model");
    model.addMenuListener(
        new javax.swing.event.MenuListener() {
          @Override
          public void menuSelected(javax.swing.event.MenuEvent e) {
            model.removeAll();
            for (var item : creationItems()) model.add(item);
            if (model.getMenuComponentCount() == 0)
              model.add(disabled("Select an item in the tree"));
          }

          @Override
          public void menuDeselected(javax.swing.event.MenuEvent e) {}

          @Override
          public void menuCanceled(javax.swing.event.MenuEvent e) {}
        });
    bar.add(model);
    var diagram = new JMenu("Diagram");
    diagram.addMenuListener(
        new javax.swing.event.MenuListener() {
          @Override
          public void menuSelected(javax.swing.event.MenuEvent e) {
            diagram.removeAll();
            for (var item : diagramItems()) diagram.add(item);
            if (diagram.getMenuComponentCount() == 0) diagram.add(disabled("Open a diagram"));
          }

          @Override
          public void menuDeselected(javax.swing.event.MenuEvent e) {}

          @Override
          public void menuCanceled(javax.swing.event.MenuEvent e) {}
        });
    bar.add(diagram);
    var profile = new JMenu("Profile");
    profile.add(new JMenuItem(actions.get("validate")));
    profile.add(new JMenuItem(actions.get("preview")));
    profile.add(new JMenuItem(actions.get("new")));
    bar.add(profile);
    return bar;
  }

  /**
   * Keyboard creation: one item per palette tool of the active diagram, binding the tool's inputs
   * from the selected shapes; then removing views.
   */
  List<JMenuItem> diagramItems() {
    var out = new ArrayList<JMenuItem>();
    var canvas = activeCanvas().orElse(null);
    if (canvas == null || canvas.scene().type() == null) return out;
    for (var group : canvas.scene().type().palette())
      for (var t : group.tools()) {
        var item = new JMenuItem("Add " + t.label());
        item.addActionListener(e -> canvas.createFromSelection(t));
        out.add(item);
      }
    if (!out.isEmpty()) out.add(new JMenuItem(actions.get("remove")));
    return out;
  }

  private static JMenuItem disabled(String text) {
    var item = new JMenuItem(text);
    item.setEnabled(false);
    return item;
  }

  /** "New …" items for the tree selection's owner, and "Show on Diagram". */
  List<JMenuItem> creationItems() {
    var out = new ArrayList<JMenuItem>();
    if (!workspace.isOpen()) return out;
    var row = tree.selectedRow();
    var owner = row == null || row.diagram() ? workspace.state().snapshot().modelId() : row.id();
    var env = workspace.state().snapshot().environment();
    for (var stereotype : creatable(owner)) {
      var item = new JMenuItem("New " + env.stereotype(stereotype).orElseThrow().label());
      item.addActionListener(e -> createItem(owner, stereotype));
      out.add(item);
    }
    for (var type : diagramTypes(owner)) {
      var item = new JMenuItem("New " + type.label() + " Diagram…");
      item.addActionListener(e -> createDiagram(owner, type));
      out.add(item);
    }
    var canvas = activeCanvas().orElse(null);
    if (canvas != null
        && row != null
        && !row.diagram()
        && canvas.scene().viewsOf(row.id()).isEmpty()) {
      var show = new JMenuItem("Show on Diagram");
      show.addActionListener(e -> canvas.show(row.id(), canvas.freePosition()));
      out.add(show);
    }
    return out;
  }

  private void popup(MouseEvent e) {
    if (!e.isPopupTrigger()) return;
    var path = tree.getPathForLocation(e.getX(), e.getY());
    if (path != null) tree.setSelectionPath(path);
    var menu = new JPopupMenu();
    for (var item : creationItems()) menu.add(item);
    if (menu.getComponentCount() > 0) menu.addSeparator();
    menu.add(new JMenuItem(actions.get("delete")));
    menu.show(tree, e.getX(), e.getY());
  }
}
