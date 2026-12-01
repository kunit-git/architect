package dev.architect.desktop;

import dev.architect.application.ProfilePreview;
import dev.architect.commands.CommandException;
import dev.architect.commands.generic.*;
import dev.architect.diagrams.profile.ProfileScene;
import dev.architect.diagrams.profile.ProfileSvg;
import dev.architect.interchange.ImportPlan;
import dev.architect.interchange.InterchangeException;
import dev.architect.interchange.ModelFormat;
import dev.architect.model.Diagnostic;
import dev.architect.model.generic.Diagram;
import dev.architect.model.generic.StereotypeId;
import dev.architect.model.generic.Value;
import dev.architect.profiles.*;
import dev.architect.profiles.model.Names;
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
 * The desktop editor of a format-2 model (docs/profile-definition.md, milestone 3): a containment
 * tree, diagram tabs with palettes, a property form and a problems list, all generated from the
 * model's selected profile. The New Element dialog lists the stereotypes an item may own and the
 * diagram types it may own, grouped by the diagram types whose palettes create them; palettes are
 * the diagram types' tools; forms are the stereotypes' descriptors. Every edit is a generic command
 * through one {@link ProfileModelWorkspace}, so it is one undo step, checked by the profile's rules
 * exactly as in headless commands and MCP.
 *
 * <p>The profile menu supports file-based authoring: validate a profile folder, preview it in a
 * temporary sample model built by {@link ProfilePreview}, and create a model selecting it. The
 * model pins the profile's packages, so it opens offline on another installation.
 */
final class ProfileModelPanel extends JPanel implements ModelHost {
  private static final Dimension MIN_DIAGRAMS = new Dimension(240, 160);

  private final ProfileModelWorkspace workspace;
  private final Dialogs dialogs;
  private final UserSettings settings;
  private final ProfileModelTree tree = new ProfileModelTree();
  private final ProfileDiagramTree diagramTree = new ProfileDiagramTree();
  private final JTabbedPane primary = new DocumentTabs();
  private final JTabbedPane tabs = new DocumentTabs();
  private final ProfileModelForm form;
  private final JTabbedPane bottom = new DocumentTabs();
  private final ProblemsPanel problemsPanel;
  private final UsagesPanel usages;
  private final SearchPanel search;
  private final DocumentationPanel documentation;
  private final AgentAccess agentAccess;
  private final AgentPanel agents;
  private final GitActions gitActions;
  private final GitPanel gitPanel;
  private final ReviewPanel review;
  private final ModelClipboard clipboard;
  private final JLabel status = new JLabel(" ");
  private final JPanel banner = new JPanel(new BorderLayout(8, 0));
  private final JLabel bannerText = new JLabel();
  private final JPanel bannerButtons = new JPanel(new FlowLayout(FlowLayout.TRAILING, 4, 0));
  private final JMenu recentMenu = new JMenu("Open Recent");
  private final DockedPanel primaryDock;
  private final DockedPanel secondaryDock;
  private final DockedPanel bottomDock;
  private final Map<UUID, ProfileModelCanvas> canvases = new LinkedHashMap<>();

  /** Open table and matrix editors by diagram ID. */
  private final Map<UUID, ViewEditor> views = new LinkedHashMap<>();

  private final Map<String, Action> actions = new LinkedHashMap<>();
  private Consumer<String> titleListener = t -> {};
  private Runnable exitHandler = () -> {};
  private Path previewDirectory;

  /** The open project (docs/projects.md); null when none is open. */
  private dev.architect.project.Project project;

  /**
   * True in the application: models open only from a project, and a model folder outside one is
   * offered for import. Tests of model editing turn it off to open model folders directly.
   */
  boolean projectsOnly = true;

  /** Set while opening a temporary preview model, which belongs to no project. */
  private boolean directOpen;

  private final ProjectPanel projectPanel =
      new ProjectPanel(
          new ProjectPanel.Commands() {
            @Override
            public void open(dev.architect.project.ProjectManifest.ModelEntry model) {
              openProjectModel(model);
            }

            @Override
            public void close(dev.architect.project.ProjectManifest.ModelEntry model) {
              closeProjectModel(model);
            }

            @Override
            public void export(dev.architect.project.ProjectManifest.ModelEntry model) {
              exportProjectModel(model);
            }

            @Override
            public void openAll() {
              openAllProjectModels();
            }

            @Override
            public void closeAll() {
              closeAllModels();
            }

            @Override
            public void newModel() {
              ProfileModelPanel.this.newModel();
            }

            @Override
            public void importModel() {
              ProfileModelPanel.this.importModel();
            }

            @Override
            public void addProfile() {
              addProfileVersion();
            }

            @Override
            public void upgradeProfile() {
              upgradeProfileModels();
            }
          });
  private boolean syncing;

  /**
   * True when the user last selected on a diagram rather than in the tree: edit commands (copy,
   * paste, delete, duplicate, …) then act on the diagram's selection.
   */
  private boolean diagramContext;

  ProfileModelPanel(ProfileModelWorkspace workspace, Dialogs dialogs) {
    this(workspace, dialogs, UserSettings.inMemory());
  }

  ProfileModelPanel(ProfileModelWorkspace workspace, Dialogs dialogs, UserSettings settings) {
    super(new BorderLayout());
    this.workspace = workspace;
    this.dialogs = dialogs;
    this.settings = settings;
    this.form = new ProfileModelForm(workspace, dialogs, this::rejected, settings);
    form.onOpenForeign(this::openForeign);
    problemsPanel = new ProblemsPanel(this::navigate);
    usages = new UsagesPanel(this::navigate);
    search = new SearchPanel(this::navigate, this::selectedTreeItem);
    documentation = new DocumentationPanel(this);
    agentAccess =
        new AgentAccess(
            workspace,
            settings.file() == null
                ? dev.architect.mcp.AgentStore.inMemory()
                : dev.architect.mcp.AgentStore.at(settings.file().getParent()));
    agents = new AgentPanel(agentAccess, workspace, dialogs, this::setStatus);
    gitActions = new GitActions(this, this::setStatus);
    gitPanel = new GitPanel(gitActions, this::navigate);
    review = new ReviewPanel(gitActions, this::navigate);
    clipboard = new ModelClipboard(this, this::setStatus);
    bottom.addTab("Problems", problemsPanel);
    bottom.addTab("Usages", usages);
    bottom.addTab("Search", search);
    bottom.addTab("Documentation", documentation);
    bottom.addTab("Agents", agents);
    bottom.addTab("Git", gitPanel);
    bottom.addTab("Review", review);
    bottom.setMnemonicAt(0, KeyEvent.VK_P);
    bottom.setMnemonicAt(1, KeyEvent.VK_U);
    bottom.setMnemonicAt(2, KeyEvent.VK_E);
    bottom.setMnemonicAt(3, KeyEvent.VK_D);
    bottom.setMnemonicAt(4, KeyEvent.VK_A);
    bottom.setMnemonicAt(5, KeyEvent.VK_G);
    bottom.setMnemonicAt(6, KeyEvent.VK_R);
    // The diagrams take up window resizes; the panels around them keep their size.
    tabs.setMinimumSize(MIN_DIAGRAMS);
    primary.addTab("Containment", new JScrollPane(tree));
    primary.addTab("Diagrams", new JScrollPane(diagramTree));
    primary.addTab("Project", projectPanel);
    for (var panel : List.<JComponent>of(primary, form, bottom))
      panel.setMinimumSize(new Dimension());
    var centerSplit = new JSplitPane(JSplitPane.VERTICAL_SPLIT, tabs, bottom);
    centerSplit.setResizeWeight(1);
    var editorSplit = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, centerSplit, form);
    editorSplit.setResizeWeight(1);
    var mainSplit = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, primary, editorSplit);
    mainSplit.setResizeWeight(0);
    for (var split : List.of(mainSplit, editorSplit, centerSplit))
      split.setBorder(BorderFactory.createEmptyBorder());
    primaryDock = new DockedPanel(mainSplit, true, "Primary Panel", "primary", 0.22, settings);
    secondaryDock =
        new DockedPanel(editorSplit, false, "Secondary Panel", "secondary", 0.3, settings);
    bottomDock = new DockedPanel(centerSplit, false, "Bottom Panel", "bottom", 0.3, settings);

    banner.setBorder(BorderFactory.createEmptyBorder(4, 8, 4, 8));
    banner.setBackground(new Color(0xFEF3C7));
    bannerButtons.setOpaque(false);
    bannerText.getAccessibleContext().setAccessibleName("Notification");
    banner.add(bannerText, BorderLayout.CENTER);
    banner.add(bannerButtons, BorderLayout.EAST);
    banner.setVisible(false);
    add(banner, BorderLayout.NORTH);
    add(mainSplit, BorderLayout.CENTER);
    status.setBorder(BorderFactory.createEmptyBorder(2, 6, 2, 6));
    status.getAccessibleContext().setAccessibleName("Status");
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
    // Keyboard access to the context menu: Shift+F10 and the Menu key, below the selected row.
    var keyboardPopup =
        new AbstractAction() {
          @Override
          public void actionPerformed(ActionEvent e) {
            var path = tree.getLeadSelectionPath();
            var bounds = path == null ? null : tree.getPathBounds(path);
            showPopup(
                tree,
                bounds == null ? 0 : bounds.x + 8,
                bounds == null ? 0 : bounds.y + bounds.height);
          }
        };
    // Enter does what a double-click does: open a diagram row, else expand or collapse.
    Keys.bindActivate(
        tree,
        () -> {
          var row = tree.selectedRow();
          if (row == null || !row.diagram()) return false;
          openDiagram(row.id());
          return true;
        });
    var treeKeys = tree.getInputMap(JComponent.WHEN_FOCUSED);
    treeKeys.put(
        KeyStroke.getKeyStroke(KeyEvent.VK_F10, InputEvent.SHIFT_DOWN_MASK), "architect-popup");
    treeKeys.put(KeyStroke.getKeyStroke(KeyEvent.VK_CONTEXT_MENU, 0), "architect-popup");
    tree.getActionMap().put("architect-popup", keyboardPopup);
    installDiagramTree();
    tabs.addChangeListener(
        e -> {
          if (!syncing) activateSelectedTab();
          canvasSelected();
        });
    workspace.addListener(
        new ProfileModelWorkspace.Listener() {
          @Override
          public void modelChanged(dev.architect.commands.generic.Event event) {
            refresh();
          }

          @Override
          public void workspaceChanged() {
            followProject();
            hideBanner();
            if (!workspace.isOpen()) {
              canvases.clear();
              views.clear();
              tabs.removeAll();
            }
            refresh();
          }

          @Override
          public void externalChange(ModelWorkspace model, SortedSet<String> paths) {
            if (model.modelId() != null) workspace.activate(model.modelId());
            showExternalChange(paths);
          }
        });
    defineActions();
    // The tree's own transfer bindings would copy node text, and its F2 "startEditing" swallows
    // the key although the tree is not editable; use the model clipboard and Rename instead.
    for (var name : List.of("cut", "copy", "paste", "rename")) {
      var stroke = (KeyStroke) actions.get(name).getValue(Action.ACCELERATOR_KEY);
      for (var t : List.<JTree>of(tree, diagramTree)) {
        t.getInputMap(WHEN_FOCUSED).put(stroke, "architect-" + name);
        t.getActionMap().put("architect-" + name, actions.get(name));
      }
    }
    refresh();
  }

  /**
   * The diagrams tab: selecting a diagram selects it in the containment tree too, so the form,
   * documentation and actions follow it; double-click or Enter opens it.
   */
  private void installDiagramTree() {
    diagramTree.addTreeSelectionListener(
        e -> {
          var row = diagramTree.selectedRow();
          if (!syncing && row != null) tree.select(row.id());
        });
    diagramTree.addMouseListener(
        new MouseAdapter() {
          @Override
          public void mousePressed(MouseEvent e) {
            diagramPopup(e);
          }

          @Override
          public void mouseReleased(MouseEvent e) {
            diagramPopup(e);
          }

          @Override
          public void mouseClicked(MouseEvent e) {
            var row = diagramTree.selectedRow();
            if (e.getClickCount() == 2 && row != null) openDiagram(row.id());
          }
        });
    Keys.bindActivate(
        diagramTree,
        () -> {
          var row = diagramTree.selectedRow();
          if (row == null) return false;
          openDiagram(row.id());
          return true;
        });
    var keys = diagramTree.getInputMap(JComponent.WHEN_FOCUSED);
    keys.put(
        KeyStroke.getKeyStroke(KeyEvent.VK_F10, InputEvent.SHIFT_DOWN_MASK), "architect-popup");
    keys.put(KeyStroke.getKeyStroke(KeyEvent.VK_CONTEXT_MENU, 0), "architect-popup");
    diagramTree
        .getActionMap()
        .put(
            "architect-popup",
            new AbstractAction() {
              @Override
              public void actionPerformed(ActionEvent e) {
                if (diagramTree.selectedRow() == null) return;
                var bounds = diagramTree.getPathBounds(diagramTree.getLeadSelectionPath());
                showPopup(
                    diagramTree,
                    bounds == null ? 0 : bounds.x + 8,
                    bounds == null ? 0 : bounds.y + bounds.height);
              }
            });
  }

  private void diagramPopup(MouseEvent e) {
    if (!e.isPopupTrigger()) return;
    var path = diagramTree.getPathForLocation(e.getX(), e.getY());
    if (path != null) diagramTree.setSelectionPath(path);
    if (diagramTree.selectedRow() != null) showPopup(diagramTree, e.getX(), e.getY());
  }

  /**
   * Restores the saved panel sizes and visibility, or proportional defaults; call once the window
   * is shown.
   */
  void restoreLayout() {
    var window = SwingUtilities.getWindowAncestor(this);
    if (window != null) {
      window.invalidate();
      window.validate();
    }
    for (var dock : docks()) {
      dock.restore();
      validate();
    }
  }

  /** The panel docks: primary (tree), secondary (properties) and bottom (views). */
  List<DockedPanel> docks() {
    return List.of(primaryDock, secondaryDock, bottomDock);
  }

  // ------------------------------------------------------------------ accessors for tests

  @Override
  public ProfileModelWorkspace workspace() {
    return workspace;
  }

  @Override
  public Dialogs dialogs() {
    return dialogs;
  }

  ProblemsPanel problemsPanel() {
    return problemsPanel;
  }

  UsagesPanel usages() {
    return usages;
  }

  SearchPanel search() {
    return search;
  }

  DocumentationPanel documentation() {
    return documentation;
  }

  AgentAccess agentAccess() {
    return agentAccess;
  }

  AgentPanel agents() {
    return agents;
  }

  GitActions gitActions() {
    return gitActions;
  }

  GitPanel git() {
    return gitPanel;
  }

  ReviewPanel review() {
    return review;
  }

  ModelClipboard clipboard() {
    return clipboard;
  }

  JTabbedPane bottomTabs() {
    return bottom;
  }

  String bannerText() {
    return banner.isVisible() ? bannerText.getText() : "";
  }

  ProfileModelTree tree() {
    return tree;
  }

  ProfileDiagramTree diagramTree() {
    return diagramTree;
  }

  private void selectPrimaryTab(String title) {
    for (int i = 0; i < primary.getTabCount(); i++)
      if (title.equals(primary.getTitleAt(i))) primary.setSelectedIndex(i);
  }

  JTabbedPane primaryTabs() {
    return primary;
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

  /** Every finding of the current state, as the problems view lists them. */
  List<Finding> problems() {
    return workspace.isOpen() ? workspace.state().findings() : List.of();
  }

  /** The table or matrix editor of the selected tab, if it shows one. */
  Optional<ViewEditor> activeView() {
    return tabs.getSelectedComponent() instanceof JComponent c
            && c.getClientProperty("view") instanceof ViewEditor view
        ? Optional.of(view)
        : Optional.empty();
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

  @Override
  public void setStatus(String text) {
    status.setText(text.isEmpty() ? " " : text);
  }

  @Override
  public Optional<String> tryExecute(String label, List<? extends Edit> edits) {
    if (!workspace.isOpen()) return Optional.of("No model is open");
    try {
      workspace.execute(label, edits);
      return Optional.empty();
    } catch (CommandException e) {
      return Optional.of(
          e.problems().stream()
              .map(Diagnostic::message)
              .reduce((a, b) -> a + "; " + b)
              .orElse(e.getMessage()));
    } catch (IllegalStateException e) {
      return Optional.of(String.valueOf(e.getMessage()));
    }
  }

  /** Selects an item or diagram in the tree, opening a diagram, and shows the tree. */
  @Override
  public void navigate(UUID id) {
    if (!workspace.isOpen() || id == null) return;
    activateOwner(id);
    var s = workspace.state().snapshot();
    var elsewhere = foreignUsages.get(id);
    if (elsewhere != null && !s.contains(id) && !s.diagrams().containsKey(id)) {
      // A usage in another model: open that model there.
      if (openProjectModel(elsewhere)) navigate(id);
      return;
    }
    var node = s.nodes().get(id);
    var edge = s.edges().get(id);
    if (node != null || edge != null) {
      var canvas = openDiagram(node != null ? node.diagramId() : edge.diagramId());
      if (canvas != null) canvas.select(List.of(id));
      return;
    }
    primaryDock.show();
    primary.setSelectedIndex(0);
    if (s.diagrams().containsKey(id)) openDiagram(id);
    if (tree.select(id)) tree.requestFocusInWindow();
  }

  /** The tree's selected item (not a diagram), or null. */
  private UUID selectedTreeItem() {
    var row = tree.selectedRow();
    return row == null ? null : row.item();
  }

  /** Shows the bottom panel with {@code view}'s tab selected. */
  private void showBottom(Component view) {
    bottomDock.show();
    bottom.setSelectedComponent(view);
  }

  void showUsages(UUID id) {
    usages.show(workspace.state(), id, usagesInOtherModels(id));
    showBottom(usages);
  }

  /** Where usages listed from other models live: item or diagram ID → its model. */
  private final Map<UUID, dev.architect.project.ProjectManifest.ModelEntry> foreignUsages =
      new HashMap<>();

  /**
   * The items and diagrams of the project's other models that reference or show {@code id}, for the
   * Usages panel: open models as they are now, the others as saved (docs/projects.md). For an
   * element of another model shown here, they include that model's own usages of it.
   */
  private List<Dialogs.Choice> usagesInOtherModels(UUID id) {
    foreignUsages.clear();
    if (project == null || !workspace.isOpen()) return List.of();
    var out = new ArrayList<Dialogs.Choice>();
    var state = workspace.state();
    var env = state.snapshot().environment();
    var self = state.snapshot().modelId();
    var home =
        state.snapshot().contains(id)
            ? self
            : state.foreign().find(id).map(f -> f.model()).orElse(self);
    var usages =
        dev.architect.project.ProjectReferences.usages(
            savedModels().current(), state.snapshot(), home, Set.of(id));
    for (var u : usages.incoming()) {
      foreignUsages.put(u.item(), u.model());
      // The source's stereotype as listed: from its open model, else as saved.
      var stereotype =
          workspace
              .model(u.model().id())
              .filter(ModelWorkspace::isOpen)
              .flatMap(m -> m.state().snapshot().item(u.item()))
              .map(i -> i.stereotype())
              .or(() -> state.foreign().find(u.item()).map(f -> f.item().stereotype()));
      var property =
          stereotype
              .flatMap(st -> env.property(st, u.property()))
              .map(p -> p.label().toLowerCase(Locale.ROOT))
              .orElse(u.property());
      out.add(
          new Dialogs.Choice(
              u.item(),
              u.modelName() + " › " + u.itemName() + " " + ProfileScene.FOREIGN_MARK,
              "refers to it as " + property + " (another model)",
              null));
    }
    for (var d : usages.shown()) {
      foreignUsages.put(d.diagram(), d.model());
      out.add(
          new Dialogs.Choice(
              d.diagram(),
              d.modelName() + " › Diagram " + d.diagramName() + " " + ProfileScene.FOREIGN_MARK,
              d.detail() + " (another model)",
              null));
    }
    return out;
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
  @Override
  public boolean open(Path dir) {
    dir = dir.toAbsolutePath().normalize();
    if (dev.architect.project.Project.isProject(dir)) return openProject(dir);
    var owner = projectOf(dir);
    if (owner == null && projectsOnly && !directOpen) return offerImport(dir);
    // A model of the window's project opens beside the others (docs/projects.md).
    boolean beside =
        owner != null
            && project != null
            && project.root().equals(owner)
            && previewDirectory == null
            && workspace.inProject(dir);
    if (beside) {
      var entry = project.modelAt(dir).orElseThrow();
      if (workspace.activate(entry.id())) {
        setStatus("Showing " + modelName());
        return true;
      }
    } else if (!closeAllModels()) return false;
    if (owner != null && (project == null || !project.root().equals(owner))) {
      try {
        setProject(dev.architect.project.Project.open(owner));
      } catch (IOException | dev.architect.project.ProjectException e) {
        dialogs.error("Cannot open project", String.valueOf(e.getMessage()));
        return false;
      }
    } else if (owner == null && !directOpen) setProject(null);
    var version = GenericReader.formatVersion(dir);
    if (version.isEmpty()
        && !Files.isRegularFile(dir.resolve(ModelLayout.MANIFEST), LinkOption.NOFOLLOW_LINKS)) {
      dialogs.error("Cannot open model", dir + " is not an Architect model folder.");
      return false;
    }
    if (version.isPresent() && version.getAsInt() != 2) {
      dialogs.error(
          "Cannot open model",
          "UNSUPPORTED_FORMAT_VERSION: "
              + dir
              + " uses native format "
              + version.getAsInt()
              + ", which this Architect does not open. Models of format 1 were not migrated;"
              + " the folder was not changed.");
      return false;
    }
    long start = System.nanoTime();
    try {
      var inProject = project;
      // The model's project, if any, resolves its references to the project's other models.
      workspace.open(dir);
    } catch (ModelLockedException e) {
      dialogs.error(
          "Model is in use",
          "Another Architect window or process is editing this model.\n\n" + e.getMessage());
      return false;
    } catch (ModelNotWritableException e) {
      return openNotWritable(dir, e);
    } catch (IOException | RuntimeException e) {
      dialogs.error("Cannot open model", String.valueOf(e.getMessage()));
      return false;
    }
    double sessionMs = Trace.ms(start);
    Trace.Stats.record("open model › session", sessionMs, 0);
    Trace.log("open in window: session %.0f ms", sessionMs);
    var stages = Trace.stages("open model (after session)");
    openFirstDiagram();
    stages.mark("first diagram");
    remember(dir);
    stages.mark("recent list");
    gitPanel.show(workspace.state());
    stages.mark("git panel");
    stages.log();
    var root = workspace.state().snapshot().environment().root();
    setStatus("Opened " + dir + " · profile " + root.id() + "@" + root.packageVersion());
    // Usually done already: adding the model to the workspace refreshed the tab (followProject).
    showProjectIfChanged();
    offerUpgrade();
    return true;
  }

  /**
   * A model that cannot be edited: an interrupted save is offered for recovery, Git conflict
   * markers for semantic resolution; other storage errors are listed.
   */
  private boolean openNotWritable(Path dir, ModelNotWritableException e) {
    var recovery = e.diagnostics().stream().anyMatch(d -> d.code().equals("RECOVERY_PENDING"));
    if (recovery) {
      if (!dialogs.confirm(
          "Interrupted save",
          "The last save of this model was interrupted. Recover it now?\n\n"
              + "Recovery completes the save if it reached its commit point, otherwise restores"
              + " the files as they were before it. No model content is guessed.")) return false;
      try {
        var result = Session.recoverDirectory(dir);
        if (!result.resolved()) {
          dialogs.error(
              "Recovery blocked",
              "Files hold unexpected content, so nothing was changed:\n"
                  + String.join("\n", result.problems()));
          return false;
        }
        setStatus("Recovered interrupted save: " + result.outcomes());
      } catch (IOException ex) {
        dialogs.error("Recovery failed", String.valueOf(ex.getMessage()));
        return false;
      }
      return open(dir);
    }
    if (e.diagnostics().stream().anyMatch(d -> d.code().equals("GIT_CONFLICT_MARKERS"))) {
      int choice =
          dialogs.choose(
              "Unresolved Git conflicts",
              "Model files contain Git conflict markers, so the model cannot be opened for"
                  + " editing. Resolve the conflicts by item, with the values of base, ours and"
                  + " theirs?",
              List.of("Resolve conflicts…", "Cancel"));
      if (choice != 0) return false;
      var resolved = gitActions.resolve(dir);
      if (resolved == null || !open(dir)) return false;
      setStatus(resolved);
      return true;
    }
    if (ProfileUpgrades.needsLegacyLoad(e.diagnostics())) return migrateLegacy(dir);
    var errors = e.diagnostics().stream().filter(Diagnostic::isError).limit(10).toList();
    dialogs.error(
        "Model cannot be edited",
        "The model has storage errors and cannot be opened for editing:\n"
            + String.join("\n", errors.stream().map(Diagnostic::toString).toList())
            + "\n\nRun 'java -jar architect.jar check <folder>' for the full report.");
    return false;
  }

  // ------------------------------------------------------------------ profile upgrades

  /** The newest bundled version of the open model's profile, when it is newer than the pinned. */
  private ProfileUpgrades.Target upgradeTarget() {
    return ProfileUpgrades.target(
        workspace.state().snapshot(),
        workspace.runtime().capabilities(),
        project == null ? List.of() : project.repositories(),
        null);
  }

  /** Shows a banner when a newer bundled version of the model's profile is available. */
  private void offerUpgrade() {
    if (previewDirectory != null) return;
    var target = upgradeTarget();
    if (!target.found()) return;
    var manifest = workspace.state().snapshot().manifest();
    var to = target.loaded().environment().root();
    showBanner(
        "This model uses "
            + to.label()
            + " "
            + manifest.version()
            + "; version "
            + to.packageVersion()
            + " is available.",
        List.of(
            bannerAction("Review upgrade…", this::reviewUpgrade),
            bannerAction("Dismiss", this::hideBanner)));
  }

  /**
   * Previews the upgrade to the newest bundled version and applies it as one undoable edit; the
   * model is saved as usual. An upgrade that leaves invalid records is shown, not applied.
   */
  void reviewUpgrade() {
    if (!workspace.isOpen()) return;
    var target = upgradeTarget();
    if (!target.found()) {
      hideBanner();
      setStatus(target.problem());
      return;
    }
    var editor = workspace.session().editor();
    var snapshot = workspace.state().snapshot();
    var plan =
        ProfileMigration.plan(
            editor,
            target.loaded().environment(),
            MigrateRecords.Mapping.NONE,
            workspace.runtime().capabilities());
    if (!plan.ok()) {
      plan =
          askMapping(
              "Upgrade needs a mapping",
              "Some items would be invalid under the new version. Say what becomes of them;"
                  + " Check shows what is still open. The upgrade is one edit: Undo reverts it,"
                  + " and nothing is written until you save.",
              snapshot,
              editor,
              target.loaded().environment(),
              "Upgrade");
      if (plan == null) return;
      try {
        var result = ProfileMigration.apply(editor, plan);
        hideBanner();
        setStatus(result.transaction().label() + " · save to keep it, Undo reverts it");
      } catch (CommandException ex) {
        dialogs.error("Upgrade not applied", ex.getMessage());
      }
      return;
    }
    var lines = ProfileUpgrades.text(plan, snapshot);
    int choice =
        dialogs.showPanel(
            "Upgrade profile",
            upgradePanel(
                "The upgrade is one edit: Undo reverts it, and nothing is written until you"
                    + " save.",
                lines),
            List.of("Upgrade", "Cancel"));
    if (choice != 0) return;
    try {
      var result = ProfileMigration.apply(editor, plan);
      hideBanner();
      setStatus(result.transaction().label() + " · save to keep it, Undo reverts it");
    } catch (CommandException ex) {
      dialogs.error("Upgrade not applied", ex.getMessage());
    }
  }

  /**
   * Changes the model to a profile that extends its own or that its own extends, chosen among the
   * bundled profiles and the project library: adopting an extension keeps every record; dropping
   * one is refused while items, diagrams or views use it.
   */
  void changeProfile() {
    if (!workspace.isOpen()) return;
    var snapshot = workspace.state().snapshot();
    var capabilities = workspace.runtime().capabilities();
    var repositories = project == null ? List.<Path>of() : project.repositories();
    var ids = new TreeSet<dev.architect.model.generic.ProfileId>();
    for (var p : capabilities.bundled()) ids.add(p.id());
    if (project != null) for (var p : project.profiles().repository().all()) ids.add(p.id());
    ids.remove(snapshot.manifest().profile());
    var targets = new ArrayList<ProfileUpgrades.Target>();
    var rows = new ArrayList<List<String>>();
    for (var id : ids) {
      var target = ProfileUpgrades.target(snapshot, capabilities, repositories, id, null);
      if (!target.found()) continue;
      var root = target.loaded().environment().root();
      boolean adopts =
          target.loaded().environment().packages().stream()
              .anyMatch(p -> p.id().equals(snapshot.manifest().profile()));
      targets.add(target);
      rows.add(
          List.of(
              root.label(),
              root.id().value(),
              root.packageVersion().toString(),
              adopts ? "extends this model's profile" : "this model's profile extends it"));
    }
    if (targets.isEmpty()) {
      setStatus(
          "No bundled or library profile extends "
              + snapshot.manifest().profile()
              + " or is extended by it");
      return;
    }
    int chosen =
        dialogs.chooseRow(
            "Change Profile",
            "Change the model from "
                + snapshot.manifest().profile()
                + " "
                + snapshot.manifest().version()
                + " to:",
            List.of("Profile", "ID", "Version", "Relation"),
            rows);
    if (chosen < 0) return;
    var target = targets.get(chosen).loaded().environment();
    var editor = workspace.session().editor();
    var plan = ProfileMigration.plan(editor, target, MigrateRecords.Mapping.NONE, capabilities);
    if (!plan.ok()) {
      if (plan.byCode().containsKey("PROFILE_IN_USE")) {
        dialogs.error(
            "Profile still in use",
            plan.byCode().get("PROFILE_IN_USE").getFirst().message()
                + ". Use Edit › Change Type… on those items first.");
        return;
      }
      plan =
          askMapping(
              "Profile change needs a mapping",
              "Some items would be invalid under the new profile. Say what becomes of them;"
                  + " Check shows what is still open. The change is one edit: Undo reverts it,"
                  + " and nothing is written until you save.",
              snapshot,
              editor,
              target,
              "Change Profile");
      if (plan == null) return;
    } else {
      int choice =
          dialogs.showPanel(
              "Change profile",
              upgradePanel(
                  "The change is one edit: Undo reverts it, and nothing is written until you"
                      + " save. Existing items keep their types; use Edit › Change Type… to use"
                      + " the new profile's types on them.",
                  ProfileUpgrades.text(plan, snapshot)),
              List.of("Change Profile", "Cancel"));
      if (choice != 0) return;
    }
    try {
      var result = ProfileMigration.apply(editor, plan);
      hideBanner();
      setStatus(result.transaction().label() + " · save to keep it, Undo reverts it");
    } catch (CommandException ex) {
      dialogs.error("Profile not changed", ex.getMessage());
    }
  }

  /**
   * Asks for the mapping an upgrade needs (docs/user-guide.md): the questions of {@link
   * MappingQuestions} in a {@link MappingPanel}, checked again after each round, until the user
   * applies a plan that leaves every record valid ({@code apply} button) or cancels (null). The
   * mapping can also be saved as a file for {@code profile upgrade} / {@code project upgrade
   * --mapping}.
   */
  ProfileMigration.Plan askMapping(
      String title,
      String intro,
      dev.architect.profiles.model.Snapshot snapshot,
      Editor editor,
      ProfileEnvironment target,
      String apply) {
    var answers = new HashMap<String, String>();
    while (true) {
      var questions = MappingQuestions.of(snapshot, target, answers);
      var json = MappingQuestions.mapping(questions, answers);
      ProfileMigration.Plan plan = null;
      String status;
      try {
        plan =
            ProfileMigration.plan(
                editor,
                target,
                ProfileUpgrades.mapping(json, target),
                workspace.runtime().capabilities());
        status =
            plan.ok()
                ? "Every item is valid under the new version."
                : plan.blocking().size()
                    + " problem(s) remain: "
                    + String.join(
                        ", ",
                        plan.byCode().entrySet().stream()
                            .map(e -> e.getKey() + " (" + e.getValue().size() + ")")
                            .toList());
      } catch (IllegalArgumentException e) {
        status = "Not a valid answer: " + e.getMessage();
      }
      var ready = plan != null && plan.ok();
      var buttons = new ArrayList<String>();
      if (ready) buttons.add(apply);
      buttons.addAll(List.of("Check", "Save Mapping…", "Cancel"));
      var panel = new MappingPanel(intro, questions, answers, status);
      int choice = dialogs.showPanel(title, panel, buttons);
      var chosen = choice < 0 ? "Cancel" : buttons.get(choice);
      var before = new HashMap<>(answers);
      var given = panel.answers();
      for (var key : panel.keys())
        if (given.containsKey(key)) answers.put(key, given.get(key));
        else answers.remove(key);
      switch (chosen) {
        case "Cancel" -> {
          return null;
        }
        case "Save Mapping…" -> {
          var file = dialogs.chooseSaveFile("Save upgrade mapping", "mapping.json", ".json");
          if (file != null)
            try {
              java.nio.file.Files.write(
                  file,
                  dev.architect.model.json.StrictJson.write(
                      ProfileUpgrades.json(
                          MappingQuestions.mapping(
                              MappingQuestions.of(snapshot, target, answers), answers))));
              setStatus("Saved the mapping to " + file);
            } catch (IOException | IllegalArgumentException e) {
              dialogs.error("Cannot save the mapping", String.valueOf(e.getMessage()));
            }
        }
        case "Check" -> {}
        default -> {
          // Apply, unless the answers changed since the check: then check again first.
          if (ready && answers.equals(before)) return plan;
        }
      }
    }
  }

  /**
   * A model saved by a development build with a bundled profile version this Architect does not
   * include: offers to migrate it to the bundled release, which rewrites the folder in one
   * journaled save, then opens it.
   */
  private boolean migrateLegacy(Path dir) {
    var capabilities = workspace.runtime().capabilities();
    var load = GenericReader.loadLegacy(dir, capabilities);
    if (load.snapshot() == null) {
      dialogs.error(
          "Model cannot be edited",
          String.join(
              "\n",
              load.diagnostics().stream()
                  .filter(Diagnostic::isError)
                  .limit(10)
                  .map(Diagnostic::toString)
                  .toList()));
      return false;
    }
    var snapshot = load.snapshot();
    var target = ProfileUpgrades.target(snapshot, capabilities, List.of(), null);
    if (!target.found()) {
      dialogs.error("Model cannot be migrated", target.problem());
      return false;
    }
    var editor = new Editor(snapshot);
    var plan =
        ProfileMigration.plan(
            editor,
            target.loaded().environment(),
            MigrateRecords.Mapping.NONE,
            workspace.runtime().capabilities());
    var lines = ProfileUpgrades.text(plan, snapshot);
    var root = target.loaded().environment().root();
    var intro =
        "This model was saved by a development build with "
            + snapshot.manifest().profile()
            + " "
            + snapshot.manifest().version()
            + ", which this Architect does not include. It opens after migrating it to the"
            + " bundled "
            + root.label()
            + " "
            + root.packageVersion()
            + ".";
    if (!plan.ok()) {
      plan =
          askMapping(
              "Model needs a migration mapping",
              intro
                  + " Some items would be invalid under that version: say what becomes of them."
                  + " The folder is rewritten in one journaled save.",
              snapshot,
              editor,
              target.loaded().environment(),
              "Migrate and open");
      if (plan == null) return false;
    } else {
      int choice =
          dialogs.showPanel(
              "Migrate model",
              upgradePanel(
                  intro
                      + " The folder is rewritten in one journaled save; with Git you can review or"
                      + " revert the change.",
                  lines),
              List.of("Migrate and open", "Cancel"));
      if (choice != 0) return false;
    }
    try {
      ProfileMigration.apply(editor, plan);
      GenericStore.replace(dir, editor.state().snapshot(), capabilities);
    } catch (CommandException | IOException | IllegalArgumentException ex) {
      dialogs.error("Migration failed", "Nothing was opened: " + ex.getMessage());
      return false;
    }
    if (!open(dir)) return false;
    setStatus("Migrated to " + root.id() + "@" + root.packageVersion() + " and opened " + dir);
    return true;
  }

  private static JComponent upgradePanel(String intro, List<String> lines) {
    var panel = new JPanel(new BorderLayout(0, 8));
    var text = new JTextArea(intro);
    text.setEditable(false);
    text.setLineWrap(true);
    text.setWrapStyleWord(true);
    text.setOpaque(false);
    text.setColumns(60);
    panel.add(text, BorderLayout.NORTH);
    var details = new JTextArea(String.join("\n", lines));
    details.setEditable(false);
    details.setRows(Math.min(16, Math.max(6, lines.size() + 2)));
    details.setColumns(80);
    details.getAccessibleContext().setAccessibleName("Upgrade details");
    panel.add(new JScrollPane(details), BorderLayout.CENTER);
    return panel;
  }

  /** Adds a model folder to the recent models (not previews). */
  private void remember(Path dir) {
    if (previewDirectory != null) return;
    if (project != null) settings.addRecentProject(project.root());
    else settings.addRecent(dir.toAbsolutePath().normalize());
    try {
      settings.save();
    } catch (IOException e) {
      // Preferences are a convenience.
    }
  }

  private void fillRecent() {
    recentMenu.removeAll();
    var recent = new ArrayList<>(settings.recentProjects());
    if (!projectsOnly) recent.addAll(settings.recentModels());
    for (int i = 0; i < recent.size(); i++) {
      var path = recent.get(i);
      var item = new JMenuItem((i + 1) + "  " + path);
      if (i < 9) item.setMnemonic(KeyEvent.VK_1 + i);
      item.addActionListener(e -> openRecent(path));
      recentMenu.add(item);
    }
    recentMenu.setEnabled(!recent.isEmpty());
  }

  /** Opens a recent model; a folder that is gone is removed from the list. */
  boolean openRecent(Path path) {
    if (!Files.isDirectory(path)) {
      settings.removeRecent(path);
      dialogs.error("Cannot open model", path + " no longer exists; it was removed from the list.");
      return false;
    }
    return open(path);
  }

  /** Saves the current state as a new model in a folder the user chooses; the model stays open. */
  @Override
  public boolean saveCopy() {
    if (!workspace.isOpen()) return false;
    var dir = dialogs.chooseDirectory("Save a copy: choose an empty or new folder", "Save copy");
    if (dir == null) return false;
    try {
      var result = workspace.saveCopy(dir);
      setStatus("Saved a copy to " + dir + " (" + result.written().size() + " file(s))");
      return true;
    } catch (IOException | IllegalArgumentException e) {
      dialogs.error("Cannot save a copy", String.valueOf(e.getMessage()));
      return false;
    }
  }

  // ------------------------------------------------------------------ external changes

  private void showExternalChange(SortedSet<String> paths) {
    if (!workspace.isOpen()) return;
    var dirty = workspace.session().isDirty();
    showBanner(
        paths.size()
            + " model file(s) changed on disk"
            + (dirty ? "; you have unsaved edits." : "."),
        dirty
            ? List.of(
                bannerAction("Merge into my edits", this::reload),
                bannerAction("Discard my edits and reload", this::reloadDiscarding),
                bannerAction("Dismiss", this::hideBanner))
            : List.of(
                bannerAction("Reload", this::reload), bannerAction("Dismiss", this::hideBanner)));
  }

  private Action bannerAction(String label, Runnable run) {
    return new AbstractAction(label) {
      @Override
      public void actionPerformed(ActionEvent e) {
        run.run();
      }
    };
  }

  private void showBanner(String text, List<Action> buttons) {
    bannerText.setText(text);
    bannerButtons.removeAll();
    for (var a : buttons) bannerButtons.add(new JButton(a));
    banner.setVisible(true);
    revalidate();
  }

  private void hideBanner() {
    banner.setVisible(false);
    revalidate();
  }

  void reloadDiscarding() {
    if (!workspace.isOpen()) return;
    if (workspace.session().isDirty()
        && !dialogs.confirm(
            "Reload from disk", "Discard every unsaved edit and the undo history, and reload?"))
      return;
    try {
      var result = workspace.reloadDiscardingChanges();
      hideBanner();
      setStatus("Reloaded from disk (" + result.changedPaths().size() + " changed file(s))");
    } catch (IOException | IllegalStateException e) {
      dialogs.error("Reload failed", String.valueOf(e.getMessage()));
    }
  }

  /**
   * Asks for a name and a profile in one dialog, validates the profile, then for an empty model
   * folder; creates a model selecting the profile with one diagram of its first entry type, saved,
   * and opens it.
   */
  boolean newModel() {
    if (project != null || projectsOnly) return newModelInProject();
    if (!closeAllModels()) return false;
    var chosen = askNewModel();
    if (chosen == null) return false;
    var name = chosen.name();
    var loaded = chosen.loaded();
    var dir = dialogs.chooseDirectory("New model: choose an empty or new folder", "Create");
    if (dir == null) return false;
    String gitNote;
    try {
      workspace.create(dir, name.strip(), loaded.environment());
      gitNote = gitActions.initRepository(dir);
      addFirstDiagram(loaded.environment());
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
            + loaded.environment().root().packageVersion()
            + (gitNote == null ? "" : "; " + gitNote));
    return true;
  }

  /** Opens one of the project's models; without a project, a project (or model) folder. */
  boolean openModel() {
    if (project == null) {
      var dir = dialogs.chooseDirectory("Open project folder", "Open");
      return dir != null && open(dir);
    }
    var rows = projectPanel.rows(project, workspace.runtime().capabilities(), openSnapshots());
    if (rows.isEmpty()) {
      dialogs.error("No models", "The project '" + project.name() + "' has no models yet.");
      return false;
    }
    int choice =
        dialogs.choose(
            "Open model",
            "Which model of '" + project.name() + "'?",
            rows.stream().map(ProjectPanel.ModelRow::toString).toList());
    return choice >= 0 && openProjectModel(rows.get(choice).entry());
  }

  // ------------------------------------------------------------------ projects

  /** The project whose models/ folder holds {@code dir}, or null. */
  private static Path projectOf(Path dir) {
    var models = dir.getParent();
    if (models == null || models.getFileName() == null) return null;
    if (!models.getFileName().toString().equals(dev.architect.project.Project.MODELS)) return null;
    var root = models.getParent();
    return root != null && dev.architect.project.Project.isProject(root) ? root : null;
  }

  /** The open project, or null. */
  dev.architect.project.Project project() {
    return project;
  }

  ProjectPanel projectPanel() {
    return projectPanel;
  }

  /** The open models the Project tab last marked. */
  private Set<UUID> shownOpen = Set.of();

  /** The project the Project tab last showed. */
  private dev.architect.project.Project shownProject;

  private void showProject() {
    var open = openSnapshots();
    shownOpen = Set.copyOf(open.keySet());
    shownProject = project;
    projectPanel.show(project, open, workspace.runtime().capabilities());
  }

  /** Refreshes the Project tab unless it already shows this project and these open models. */
  private void showProjectIfChanged() {
    if (project != shownProject || !openModelIds().equals(shownOpen)) showProject();
  }

  private Set<UUID> openModelIds() {
    var open = new HashSet<UUID>();
    for (var m : workspace.models()) open.add(m.modelId());
    return open;
  }

  /** The open models' snapshots by model ID, so the Project tab need not read them again. */
  private Map<UUID, Snapshot> openSnapshots() {
    var open = new HashMap<UUID, Snapshot>();
    for (var m : workspace.models()) open.put(m.modelId(), m.state().snapshot());
    return open;
  }

  /**
   * Follows changes to the project made through the workspace rather than this panel, such as a
   * model an agent creates or opens (docs/mcp.md): adopts the newer project and refreshes the
   * Project tab when its models or the open ones changed.
   */
  private void followProject() {
    var current = workspace.project();
    if (current == null || project == null || !current.root().equals(project.root())) return;
    if (current == project && openModelIds().equals(shownOpen)) return;
    project = current;
    showProject();
  }

  /** Sets the window's project, here and in the workspace that opens its models. */
  private void setProject(dev.architect.project.Project next) {
    project = next;
    workspace.setProject(next);
  }

  /** Opens a project: closes the open models, shows the project's models and profiles. */
  boolean openProject(Path dir) {
    if (!closeAllModels()) return false;
    try {
      setProject(dev.architect.project.Project.open(dir));
    } catch (IOException | dev.architect.project.ProjectException e) {
      if (!(e instanceof dev.architect.project.ProjectException p
          && p.code().equals("INVALID_PROJECT")
          && gitActions.offerProjectFileMerge(dir))) {
        dialogs.error("Cannot open project", String.valueOf(e.getMessage()));
        return false;
      }
      try {
        setProject(dev.architect.project.Project.open(dir));
      } catch (IOException | dev.architect.project.ProjectException again) {
        dialogs.error("Cannot open project", String.valueOf(again.getMessage()));
        return false;
      }
    }
    settings.addRecentProject(project.root());
    try {
      settings.save();
    } catch (IOException e) {
      // Preferences are a convenience.
    }
    showProject();
    selectPrimaryTab("Project");
    updateTitle();
    setStatus(
        "Opened project '"
            + project.name()
            + "' · "
            + project.models().size()
            + " model(s); double-click one to open it"
            + (project.diagnostics().isEmpty()
                ? ""
                : " · " + project.diagnostics().size() + " problem(s), see the Project panel"));
    return true;
  }

  boolean openProject() {
    var dir = dialogs.chooseDirectory("Open project folder", "Open");
    return dir != null && open(dir);
  }

  /** Creates a project in an empty folder the user chooses, with Git, and opens it. */
  boolean newProject() {
    if (!closeAllModels()) return false;
    var dir = dialogs.chooseDirectory("New project: choose an empty or new folder", "Create");
    if (dir == null) return false;
    var defaultName = dir.getFileName() == null ? "Project" : dir.getFileName().toString();
    var name = dialogs.askText("New project", "Project name:", defaultName);
    if (name == null || name.isBlank()) return false;
    String gitNote;
    try {
      dev.architect.project.Project.create(dir, name.strip());
      gitNote = gitActions.initRepository(dir);
    } catch (IOException | dev.architect.project.ProjectException e) {
      dialogs.error("Cannot create project", String.valueOf(e.getMessage()));
      return false;
    }
    if (!openProject(dir.toAbsolutePath().normalize())) return false;
    if (gitNote != null) setStatus("Created project '" + name.strip() + "'; " + gitNote);
    return true;
  }

  /**
   * Closes the window's project: closes its models first, asking about unsaved changes, then leaves
   * the project, which also stops agent access to it. False if none is open or the user cancelled.
   */
  boolean closeProject() {
    if (project == null) return false;
    if (!closeAllModels()) return false;
    var name = project.name();
    setProject(null);
    showProject();
    updateTitle();
    updateActions();
    setStatus("Closed project '" + name + "'");
    return true;
  }

  boolean openProjectModel(dev.architect.project.ProjectManifest.ModelEntry entry) {
    return project != null && open(project.folder(entry));
  }

  /**
   * Opens every model of the project that is not open yet, beside the open ones; false when one
   * could not be opened (those before it stay open).
   */
  boolean openAllProjectModels() {
    if (project == null) return false;
    var active = workspace.isOpen() ? workspace.active() : null;
    var open = openModelIds();
    int opened = 0;
    for (var entry : List.copyOf(project.models())) {
      if (open.contains(entry.id())) continue;
      if (!openProjectModel(entry)) return false;
      opened++;
    }
    // The model the user was working on stays in front.
    if (active != null && active.isOpen()) workspace.activate(active.modelId());
    setStatus(opened == 0 ? "Every model is open" : "Opened " + opened + " model(s)");
    return true;
  }

  /** Closes one of the project's models if it is open; false if the user cancelled. */
  boolean closeProjectModel(dev.architect.project.ProjectManifest.ModelEntry entry) {
    var model = workspace.model(entry.id()).orElse(null);
    return model == null || closeModel(model);
  }

  /** Copies a model folder the user chooses into the open project and opens it. */
  boolean importModel() {
    if (project == null) {
      dialogs.error("No project", "Open or create a project first; models are imported into it.");
      return false;
    }
    var dir = dialogs.chooseDirectory("Import model: choose the model folder", "Import");
    return dir != null && importInto(project, dir);
  }

  /**
   * A model folder outside any project: Architect keeps models in projects, so it offers to import
   * a copy into the open project, a new project or another project; the folder itself is not
   * changed.
   */
  private boolean offerImport(Path dir) {
    if (!Files.isRegularFile(dir.resolve(ModelLayout.MANIFEST), LinkOption.NOFOLLOW_LINKS)) {
      dialogs.error("Cannot open", dir + " is not an Architect project or model folder.");
      return false;
    }
    var options = new ArrayList<String>();
    if (project != null) options.add("Import into '" + project.name() + "'");
    options.add("Import into a new project…");
    options.add("Import into another project…");
    options.add("Cancel");
    int choice =
        dialogs.choose(
            "Model outside a project",
            dir
                + "\nis not part of a project.\n\nArchitect keeps models in projects, which hold"
                + " the profiles they use\nand allow references between models. Import a copy?"
                + " The folder itself is not changed.",
            options);
    if (choice < 0 || choice == options.size() - 1) return false;
    if (project != null && choice == 0) return importInto(project, dir);
    var label = options.get(choice);
    if (label.startsWith("Import into a new")) {
      if (!newProject()) return false;
      return importInto(project, dir);
    }
    var target = dialogs.chooseDirectory("Import model: choose the project folder", "Choose");
    if (target == null) return false;
    try {
      return importInto(dev.architect.project.Project.open(target), dir);
    } catch (IOException | dev.architect.project.ProjectException e) {
      dialogs.error("Cannot open project", String.valueOf(e.getMessage()));
      return false;
    }
  }

  private boolean importInto(dev.architect.project.Project target, Path dir) {
    boolean same = project != null && project.root().equals(target.root());
    if (!same && !closeAllModels()) return false;
    dev.architect.project.Project.Imported imported;
    try {
      imported = target.importModel(dir, workspace.runtime().capabilities());
    } catch (IOException | dev.architect.project.ProjectException e) {
      dialogs.error("Cannot import model", String.valueOf(e.getMessage()));
      return false;
    }
    setProject(imported.project());
    if (!open(project.folder(imported.model()))) return false;
    setStatus(
        "Imported "
            + dir
            + " into '"
            + project.name()
            + "' as "
            + imported.model().path()
            + (imported.addedProfiles().isEmpty()
                ? ""
                : "; added " + String.join(", ", imported.addedProfiles()) + " to the library"));
    return true;
  }

  /**
   * A new model in the open project (a new project first when none is open): a bundled, library or
   * folder profile, a name, one diagram of the first entry type; saved and opened.
   */
  private boolean newModelInProject() {
    if (project == null && !newProject()) return false;
    var chosen = askNewModel();
    if (chosen == null) return false;
    var name = chosen.name();
    var loaded = chosen.loaded();
    try {
      var created = workspace.createInProject(name.strip(), loaded.environment());
      setProject(workspace.project());
      remember(created.session().root());
      addFirstDiagram(loaded.environment());
      workspace.save();
      showProjectIfChanged();
    } catch (IOException
        | IllegalArgumentException
        | CommandException
        | dev.architect.project.ProjectException e) {
      dialogs.error("Cannot create model", String.valueOf(e.getMessage()));
      return false;
    }
    openFirstDiagram();
    setStatus(
        "Created model '"
            + name.strip()
            + "' in '"
            + project.name()
            + "' selecting "
            + loaded.environment().root().key());
    return true;
  }

  /**
   * Removes the models the user checks from the project: their folders are deleted or moved out of
   * the project. Other models that reference them are named first (their references become
   * warnings); open models are closed first, asking about unsaved edits.
   */
  boolean removeModelFromProject() {
    if (project == null) {
      dialogs.error("No project", "Open a project first.");
      return false;
    }
    var capabilities = workspace.runtime().capabilities();
    var models = project.models();
    if (models.isEmpty()) {
      dialogs.error("No models", "The project has no models.");
      return false;
    }
    var picks =
        dialogs.chooseMany(
            "Remove models",
            "Remove which models from '" + project.name() + "'?",
            models.stream().map(m -> project.name(m) + "  (" + m.path() + ")").toList());
    if (picks.isEmpty()) return false;
    return removeModels(picks.stream().map(models::get).toList());
  }

  /**
   * Removes the open model {@code id} from the project, as {@link #removeModelFromProject} does for
   * a checked one; false when the model is not one of the project's.
   */
  boolean deleteModel(UUID id) {
    var entry = project == null ? null : project.model(id).orElse(null);
    return entry != null && removeModels(List.of(entry));
  }

  /** Asks how to remove {@code entries} (delete or move their folders), then removes them. */
  private boolean removeModels(List<dev.architect.project.ProjectManifest.ModelEntry> entries) {
    var capabilities = workspace.runtime().capabilities();
    var removed = entries.stream().map(e -> e.id()).collect(java.util.stream.Collectors.toSet());
    var names = entries.stream().map(e -> project.name(e)).toList();
    var message = new StringBuilder();
    if (entries.size() == 1) {
      message.append(
          "Remove '"
              + names.getFirst()
              + "' ("
              + entries.getFirst().path()
              + ") from the project?");
    } else {
      message.append("Remove these " + entries.size() + " models from the project?");
      for (int i = 0; i < entries.size(); i++)
        message
            .append("\n  ")
            .append(names.get(i))
            .append("  (")
            .append(entries.get(i).path())
            .append(")");
    }
    var dependents = new java.util.LinkedHashSet<String>();
    for (var entry : entries)
      for (var d : dev.architect.project.ProjectReferences.dependents(savedModels(), entry.id()))
        if (!removed.contains(d.model().id())) dependents.add(d.modelName());
    if (!dependents.isEmpty()) {
      message.append(
          "\n\nOther models reference or show their elements; they will show warnings until"
              + " changed:");
      for (var d : dependents) message.append("\n  ").append(d);
    }
    boolean one = entries.size() == 1;
    int how =
        dialogs.choose(
            "Remove models",
            message.toString(),
            List.of(
                one ? "Delete Its Folder" : "Delete Their Folders",
                one ? "Move It Out of the Project…" : "Move Them Out of the Project…",
                "Cancel"));
    if (how < 0 || how == 2) return false;
    Path dir = null;
    if (how == 1) {
      dir =
          dialogs.chooseDirectory(
              one
                  ? "Move the model into: choose a folder"
                  : "Move the models into: choose a folder",
              "Move");
      if (dir == null) return false;
    }
    for (var entry : entries) {
      var openOne = workspace.model(entry.id()).orElse(null);
      if (openOne != null && !closeModel(openOne)) return false;
    }
    var done = new ArrayList<String>();
    try {
      for (int i = 0; i < entries.size(); i++) {
        var entry = entries.get(i);
        var target =
            dir == null ? null : dir.resolve(project.folder(entry).getFileName().toString());
        setProject(project.removeModel(entry.id(), target));
        done.add(names.get(i));
      }
    } catch (IOException | dev.architect.project.ProjectException e) {
      showProject();
      dialogs.error(
          "Cannot remove model",
          String.valueOf(e.getMessage())
              + (done.isEmpty() ? "" : "\n\nAlready removed: " + String.join(", ", done)));
      return false;
    }
    showProject();
    setStatus(
        "Removed "
            + (one ? "model '" + names.getFirst() + "'" : entries.size() + " models")
            + (dir == null
                ? (one ? "; its folder was deleted" : "; their folders were deleted")
                : "; moved to " + dir));
    return true;
  }

  private static boolean sameFolder(Path a, Path b) {
    try {
      return a.toRealPath().equals(b.toRealPath());
    } catch (IOException e) {
      return a.toAbsolutePath().normalize().equals(b.toAbsolutePath().normalize());
    }
  }

  /**
   * Adds a profile folder the user chooses to the project's library as a new version; models adopt
   * it through an upgrade (the banner, or Upgrade Models of a Profile).
   */
  boolean addProfileVersion() {
    if (project == null) {
      dialogs.error("No project", "Open or create a project first; profiles are added to it.");
      return false;
    }
    var dir = dialogs.chooseDirectory("Add profile version: choose the profile folder", "Add");
    if (dir == null) return false;
    try {
      var before = project.profiles().repository().all().size();
      var p = project.addProfile(dir, workspace.runtime().capabilities());
      setProject(dev.architect.project.Project.open(project.root()));
      var added = project.profiles().repository().all().size() > before;
      showProject();
      setStatus(
          added
              ? "Added " + p.key() + " to the project library"
              : "The project library already has " + p.key());
      if (workspace.isOpen()) offerUpgrade();
      return true;
    } catch (IOException | dev.architect.project.ProjectException e) {
      dialogs.error("Cannot add profile", String.valueOf(e.getMessage()));
      return false;
    }
  }

  /**
   * Moves every model of a profile the user picks to its newest version: a dry run per model is
   * shown first; models that can take it are upgraded and saved one by one, the others are listed
   * and left unchanged. The open model is closed (asking about unsaved edits) and reopened.
   */
  boolean upgradeProfileModels() {
    if (project == null) {
      dialogs.error("No project", "Open a project first.");
      return false;
    }
    var capabilities = workspace.runtime().capabilities();
    var roots =
        new ArrayList<>(
            dev.architect.application.ProjectUpgrade.rootProfiles(project, workspace.runtime())
                .entrySet());
    if (roots.isEmpty()) {
      dialogs.error("No models", "The project has no models.");
      return false;
    }
    int choice =
        dialogs.choose(
            "Upgrade models",
            "Upgrade the models of which profile to its newest version?",
            roots.stream().map(e -> e.getKey() + " (" + e.getValue() + " model(s))").toList());
    if (choice < 0) return false;
    var profile = roots.get(choice).getKey();
    var reopen = workspace.models().stream().map(m -> m.session().root()).toList();
    if (!closeAllModels()) return false;
    var plan =
        dev.architect.application.ProjectUpgrade.run(
            project, profile, null, null, false, workspace.runtime());
    var ready =
        plan.stream()
            .filter(r -> r.status() == dev.architect.application.ProjectUpgrade.Status.READY)
            .count();
    var lines = dev.architect.application.ProjectUpgrade.text(plan);
    boolean applied = false;
    if (ready == 0)
      dialogs.showText(
          "Nothing to upgrade",
          "No model of " + profile + " can be upgraded now:",
          String.join("\n", lines));
    else if (dialogs.showPanel(
            "Upgrade models",
            upgradePanel(
                "Each ready model is upgraded and saved on its own; blocked models are not"
                    + " changed. Open a blocked model and use Review upgrade… to say how its"
                    + " items map (Save Mapping… writes it for 'project upgrade --mapping').",
                lines),
            List.of("Upgrade " + ready + " model(s)", "Cancel"))
        == 0) {
      var done =
          dev.architect.application.ProjectUpgrade.run(
              project, profile, null, null, true, workspace.runtime());
      var upgraded =
          done.stream()
              .filter(r -> r.status() == dev.architect.application.ProjectUpgrade.Status.UPGRADED)
              .count();
      applied = true;
      setStatus("Upgraded " + upgraded + " model(s) of " + profile);
      if (upgraded < done.size())
        dialogs.showText(
            "Upgrade results",
            "Upgraded " + upgraded + " of " + done.size() + " model(s):",
            String.join("\n", dev.architect.application.ProjectUpgrade.text(done)));
    }
    for (var dir : reopen) open(dir);
    if (reopen.isEmpty()) showProject();
    return applied;
  }

  /** One diagram of the first entry type the model root may own. */
  private void addFirstDiagram(ProfileEnvironment env) {
    var root = workspace.state().snapshot().modelId();
    var rootStereotype = workspace.state().snapshot().item(root).orElseThrow().stereotype();
    for (var typeId : env.entryDiagrams()) {
      var type = env.diagramType(typeId).orElseThrow();
      if (env.isAnyOf(rootStereotype, type.owners())) {
        workspace.execute(new CreateDiagram(typeId, root, type.label()));
        break;
      }
    }
  }

  @Override
  public boolean save() {
    if (!workspace.isOpen()) return false;
    if (!documentation.commitPendingEdit()) return false;
    try {
      long start = System.nanoTime();
      var result = workspace.save();
      Trace.log("save in window (including refresh): %.0f ms", Trace.ms(start));
      setStatus(
          "Saved: "
              + result.written().size()
              + " written, "
              + result.deleted().size()
              + " deleted");
      return true;
    } catch (IOException e) {
      saveFailed(e);
    }
    updateTitle();
    return false;
  }

  private void saveFailed(IOException e) {
    if (e instanceof ExternalChangeException x)
      dialogs.error(
          "Files changed on disk",
          "Model files changed since they were loaded; nothing was written. Reload first.\n"
              + String.join("\n", x.paths()));
    else dialogs.error("Save failed", String.valueOf(e.getMessage()));
  }

  /** Closes the active model, asking about unsaved changes; false if the user cancelled. */
  boolean closeModel() {
    return !workspace.isOpen() || closeModel(workspace.active());
  }

  /** Closes every open model, asking about each one's unsaved changes; false if cancelled. */
  boolean closeAllModels() {
    for (var model : workspace.models()) if (!closeModel(model)) return false;
    return true;
  }

  /**
   * Closes one model and its editors, asking about unsaved changes; false if the user cancelled.
   */
  boolean closeModel(ModelWorkspace model) {
    if (!model.isOpen()) return true;
    if (model == workspace.active() && !documentation.commitPendingEdit()) return false;
    if (model.session().isDirty() && previewDirectory == null)
      switch (dialogs.unsaved(modelName(model))) {
        case SAVE -> {
          workspace.activate(model.modelId());
          if (!save()) return false;
        }
        case DISCARD -> {}
        case CANCEL -> {
          return false;
        }
      }
    try {
      workspace.close(model);
    } catch (IOException e) {
      dialogs.error("Close failed", String.valueOf(e.getMessage()));
    }
    removeEditorsOfClosedModels();
    if (!workspace.isOpen() && previewDirectory != null) {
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

  /**
   * Saves every open model with unsaved changes, in opening order, then refreshes once; the active
   * model stays active unless a save fails, which stops there and activates the model it failed
   * for. False when one failed.
   */
  @Override
  public boolean saveAll() {
    if (!workspace.isOpen()) return true;
    if (!documentation.commitPendingEdit()) return false;
    long start = System.nanoTime();
    var failed =
        new Object() {
          ModelWorkspace model;
          IOException error;
        };
    int saved;
    try {
      saved =
          workspace.batch(
              () -> {
                int n = 0;
                for (var model : workspace.models()) {
                  if (!model.session().isDirty()) continue;
                  try {
                    workspace.save(model);
                    n++;
                  } catch (IOException e) {
                    failed.model = model;
                    failed.error = e;
                    break;
                  }
                }
                return n;
              });
    } catch (IOException e) {
      throw new java.io.UncheckedIOException(e); // the batch catches every save's failure
    }
    Trace.log("save all in window (including refresh): %.0f ms", Trace.ms(start));
    if (failed.model != null) {
      workspace.activate(failed.model.modelId());
      saveFailed(failed.error);
      updateTitle();
      return false;
    }
    setStatus(saved == 0 ? "Nothing to save" : "Saved " + saved + " model(s)");
    return true;
  }

  boolean prepareExit() {
    if (!closeAllModels()) return false;
    // A project's endpoint outlives its models; its server threads would keep the JVM running.
    // Its configuration is kept, so access left on starts again when the project is reopened.
    agentAccess.close();
    for (var dock : docks()) dock.save();
    try {
      settings.save();
    } catch (IOException e) {
      // Preferences are a convenience.
    }
    return true;
  }

  void reload() {
    if (!workspace.isOpen()) return;
    try {
      var result = workspace.reload();
      switch (result.outcome()) {
        case UNCHANGED -> {
          hideBanner();
          setStatus("No changes on disk");
        }
        case RELOADED -> {
          hideBanner();
          setStatus("Reloaded " + result.changedPaths().size() + " changed file(s)");
        }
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
    return modelName(workspace.active());
  }

  private static String modelName(ModelWorkspace model) {
    var s = model.state().snapshot();
    return ProfileModelTree.label(s, s.modelId());
  }

  /** The model of an editor tab's component: its canvas's or view's. */
  private static ModelWorkspace modelOf(Component tab) {
    if (tab instanceof JComponent c) {
      if (c.getClientProperty("canvas") instanceof ProfileModelCanvas canvas) return canvas.model();
      if (c.getClientProperty("view") instanceof ViewEditor view) return view.model();
    }
    return null;
  }

  /** Makes the model of the selected editor tab the active one. */
  private void activateSelectedTab() {
    var model = modelOf(tabs.getSelectedComponent());
    if (model != null && model.isOpen() && model != workspace.active())
      workspace.activate(model.modelId());
  }

  /** Makes the open model that holds {@code id} the active one, if another one does. */
  private void activateOwner(UUID id) {
    if (id == null || !workspace.isOpen() || workspace.state().snapshot().contains(id)) return;
    workspace.owner(id).ifPresent(m -> workspace.activate(m.modelId()));
  }

  /** Removes the editors of models that are no longer open. */
  private void removeEditorsOfClosedModels() {
    for (var it = canvases.entrySet().iterator(); it.hasNext(); ) {
      var e = it.next();
      if (e.getValue().model().isOpen()) continue;
      for (int i = tabs.getTabCount() - 1; i >= 0; i--)
        if (tabs.getComponentAt(i) instanceof JComponent c
            && c.getClientProperty("canvas") == e.getValue()) tabs.removeTabAt(i);
      it.remove();
    }
    for (var it = views.entrySet().iterator(); it.hasNext(); ) {
      var e = it.next();
      if (e.getValue().model().isOpen()) continue;
      tabs.remove(e.getValue());
      problemsPanel.showText(e.getKey(), List.of());
      it.remove();
    }
  }

  // ------------------------------------------------------------------ profiles

  /** A new model's name and its compiled profile. */
  private record NewModelChoice(String name, Profiles.Loaded loaded) {}

  /**
   * The name and profile of a new model, asked in one dialog. The profiles offered are the newest
   * version of each in the project's library, then of each bundled with Architect, each group
   * alphabetical, then a profile folder the user chooses next; null when cancelled or the profile
   * has errors.
   */
  private NewModelChoice askNewModel() {
    var capabilities = workspace.runtime().capabilities();
    var library = project == null ? Repository.empty() : project.profiles().repository();
    var packages = new ArrayList<ProfilePackage>();
    var options = new ArrayList<String>();
    for (var p : newestByLabel(library.all())) {
      packages.add(p);
      options.add(p.manifest().label() + " " + p.version() + " (project)");
    }
    for (var p : newestByLabel(capabilities.bundled())) {
      packages.add(p);
      options.add(p.manifest().label() + " " + p.version() + " (bundled)");
    }
    options.add("Profile folder…");
    var answer = dialogs.askNewModel("New model", "Model", options);
    if (answer == null || answer.name().isBlank()) return null;
    int choice = answer.profile();
    if (choice < 0) return null;
    var loaded = loadProfile(choice < packages.size() ? packages.get(choice) : null, library);
    return loaded == null ? null : new NewModelChoice(answer.name().strip(), loaded);
  }

  /** The newest version of each profile, ordered by label (ignoring case), then ID. */
  private static List<ProfilePackage> newestByLabel(Collection<ProfilePackage> profiles) {
    var newest = new HashMap<String, ProfilePackage>();
    for (var p : profiles)
      newest.merge(p.id().value(), p, (a, b) -> a.version().compareTo(b.version()) >= 0 ? a : b);
    var sorted = new ArrayList<>(newest.values());
    sorted.sort(
        Comparator.comparing(
                (ProfilePackage p) -> p.manifest().label(), String.CASE_INSENSITIVE_ORDER)
            .thenComparing(p -> p.id().value()));
    return sorted;
  }

  /**
   * Compiles a bundled or library profile, or with null loads a profile folder the user chooses;
   * null when cancelled or the profile has errors.
   */
  private Profiles.Loaded loadProfile(ProfilePackage chosen, Repository library) {
    var capabilities = workspace.runtime().capabilities();
    if (chosen != null) {
      var loaded = Profiles.compile(chosen, library, capabilities);
      if (!loaded.ok()) {
        dialogs.showText(
            "Profile has errors",
            "The profile " + chosen.key() + " cannot be used:",
            String.join("\n", loaded.problems().stream().map(Diagnostic::toString).toList()));
        return null;
      }
      return loaded;
    }
    var profileDir = dialogs.chooseDirectory("New model: choose the profile folder", "Use profile");
    return profileDir == null ? null : load(profileDir);
  }

  /** Loads a profile folder; shows its problems and returns null when it does not compile. */
  private Profiles.Loaded load(Path profileDir) {
    var loaded =
        Profiles.load(
            profileDir,
            project == null ? List.of() : project.repositories(),
            workspace.runtime().capabilities());
    if (!loaded.ok()) {
      dialogs.showText(
          "Profile has errors",
          "The profile in " + profileDir + " cannot be used:",
          String.join("\n", loaded.problems().stream().map(Diagnostic::toString).toList()));
      return null;
    }
    return loaded;
  }

  /** Validates a profile folder and shows the outcome (docs/profile-definition.md). */
  void validateProfile() {
    var dir = dialogs.chooseDirectory("Validate profile: choose the profile folder", "Validate");
    if (dir == null) return;
    var loaded = Profiles.load(dir, List.of(), workspace.runtime().capabilities());
    var lines = new ArrayList<String>();
    for (var d : loaded.problems()) lines.add(d.toString());
    if (loaded.ok()) {
      var env = loaded.environment();
      for (var note :
          Profiles.newerBundledDependencies(env.root(), workspace.runtime().capabilities()))
        lines.add("Note: " + note);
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
   * Builds the sample model of a draft profile in a temporary folder and opens it
   * (docs/profile-definition.md); the folder is deleted when the preview is closed.
   */
  void previewProfile() {
    var dir = dialogs.chooseDirectory("Preview profile: choose the profile folder", "Preview");
    if (dir == null) return;
    var loaded = load(dir);
    if (loaded == null || !closeAllModels()) return;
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
    directOpen = true;
    try {
      if (!open(temp)) return;
    } finally {
      directOpen = false;
    }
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

  /**
   * Help ▸ About ({@link AboutPanel}): version and build, this window's project with the statistics
   * of each of its models, what the other windows have open, the system, and the open-source
   * packages with their licenses.
   */
  void about() {
    dialogs.showPanel("About " + AboutInfo.PRODUCT, aboutPanel(), List.of("Close"));
  }

  /**
   * The About dialog's content; a project's models that are not open are read in the background.
   */
  AboutPanel aboutPanel() {
    var others = new ArrayList<AboutInfo.Window>();
    for (var frame : Frame.getFrames()) {
      if (frame.isDisplayable()
          && frame instanceof JFrame f
          && f.getContentPane() instanceof ProfileModelPanel other
          && other != this) others.add(other.aboutWindow());
    }
    var saved = project == null ? null : savedModels();
    return new AboutPanel(
        aboutWindow(),
        others,
        entry -> saved == null ? Optional.empty() : saved.saved(entry),
        ThirdPartyNotices.bundled(),
        task -> Thread.ofPlatform().daemon().name("about-statistics").start(task));
  }

  /** What this window has open, for Help ▸ About. */
  AboutInfo.Window aboutWindow() {
    var models = new ArrayList<Snapshot>();
    var unsaved = new HashSet<UUID>();
    for (var m : workspace.models())
      if (m.isOpen()) {
        var snapshot = m.state().snapshot();
        models.add(snapshot);
        if (m.session().isDirty()) unsaved.add(snapshot.modelId());
      }
    var active = workspace.isOpen() ? workspace.state().snapshot() : null;
    return new AboutInfo.Window(project, models, active, unsaved);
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
    return env.creatable(item.stereotype()).stream()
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

  /** A role key in words: {@code ownedRules} is "owned rules". */
  static String words(String key) {
    return key.replaceAll("([a-z])([A-Z])", "$1 $2").toLowerCase(java.util.Locale.ROOT);
  }

  /** Creates an item of {@code stereotype} under {@code owner}, named after its label. */
  UUID createItem(UUID owner, StereotypeId stereotype) {
    return createItem(owner, stereotype, null);
  }

  /**
   * Creates an item of {@code stereotype} owned by {@code owner} in {@code role} (or none). The
   * user first picks the target of each required reference and the end of a connection (a slot's
   * attribute, an interval's bounds, an information flow's first conveyed item, a protocol
   * conformance's general machine), and each required enumeration literal (an extension's
   * metaclass); cancelling creates nothing.
   */
  UUID createItem(UUID owner, StereotypeId stereotype, String role) {
    var s = workspace.state().snapshot();
    var env = s.environment();
    var values = new HashMap<String, Value>();
    var label = env.stereotype(stereotype).orElseThrow().label();
    env.nameProperty(stereotype)
        .ifPresent(p -> values.put(p.key(), new Value.Text("New " + label)));
    var ends = new HashSet<String>();
    for (var r : env.roles(stereotype)) if (r instanceof Role.Property e) ends.add(e.key());
    for (var p : env.properties(stereotype)) {
      if (p.derived()
          || (p.lower() < 1 && !ends.contains(p.key()))
          || p.defaultValue() != null
          || p.sequence() != null) continue;
      if (p.type() instanceof ValueType.Enumeration e && !p.many()) {
        var literals = new HashMap<UUID, String>();
        var choices = new ArrayList<Dialogs.Choice>();
        for (var literal : e.literals()) {
          var id = UUID.nameUUIDFromBytes(literal.getBytes(StandardCharsets.UTF_8));
          literals.put(id, literal);
          choices.add(new Dialogs.Choice(id, literal, "", null));
        }
        var picked = dialogs.pick(p.label() + " of the new " + label, choices);
        if (picked == null) return null;
        values.put(p.key(), new Value.Literal(literals.get(picked)));
        continue;
      }
      if (!(p.type() instanceof ValueType.Reference r)) continue;
      var choices = new ArrayList<Dialogs.Choice>();
      for (var candidate : s.items())
        if (env.isAnyOf(candidate.stereotype(), r.targets()))
          choices.add(
              new Dialogs.Choice(
                  candidate.id(),
                  Names.kind(s, candidate.id()) + " " + Names.qualified(s, candidate.id()),
                  "",
                  null));
      if (choices.isEmpty()) {
        setStatus("No item can be the " + p.label().toLowerCase(Locale.ROOT) + " of a " + label);
        return null;
      }
      choices.sort(Comparator.comparing(Dialogs.Choice::label));
      var target = dialogs.pick(p.label() + " of the new " + label, choices);
      if (target == null) return null;
      values.put(
          p.key(),
          p.many() ? new Value.Many(List.of(new Value.Ref(target))) : new Value.Ref(target));
    }
    try {
      var id =
          workspace
              .execute(new CreateItem(null, stereotype, owner, role, values))
              .created()
              .getFirst();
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
        var elsewhere = referencesFromOtherModels(new HashSet<>(impact.deleted()));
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
                + " referring item(s)?"
                + (elsewhere.isEmpty()
                    ? ""
                    : "\n\nOther models of the project reference "
                        + (elsewhere.size() == 1 ? "it" : "them")
                        + " ("
                        + elsewhere.size()
                        + "):\n  "
                        + String.join(
                            "\n  ", elsewhere.stream().limit(10).map(Object::toString).toList())
                        + (elsewhere.size() > 10 ? "\n  …" : "")
                        + "\nThey keep an unresolved-reference warning until they are changed.")))
          return;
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
    if (!diagramContext || activeCanvas().isEmpty() || activeCanvas().get().selection().isEmpty()) {
      var row = tree.selectedRow();
      // A diagram standing for its subject item edits the item: deleting it removes both.
      var id = row == null ? null : row.subject() != null ? row.subject() : row.id();
      return id == null || id.equals(workspace.state().snapshot().modelId())
          ? List.of()
          : List.of(id);
    }
    return activeCanvas().get().selectedItems();
  }

  // ------------------------------------------------------------------ editing

  /** Copies (or cuts) the selected items, from the tree or the active diagram. */
  void copySelection(boolean cut) {
    if (!workspace.isOpen()) return;
    var canvas = activeCanvas().orElse(null);
    var fromDiagram = canvas != null && diagramContext && !canvas.selection().isEmpty();
    var ids = fromDiagram ? canvas.selectedItems() : selectedItems();
    var layout = new HashMap<UUID, dev.architect.diagrams.Rect>();
    if (fromDiagram)
      for (var view : canvas.selection())
        canvas
            .scene()
            .node(view)
            .ifPresent(
                n -> layout.putIfAbsent(canvas.scene().item(view).orElseThrow().id(), n.bounds()));
    if (!clipboard.copy(ids, layout, cut)) setStatus("Select items to " + (cut ? "cut" : "copy"));
    updateActions();
  }

  /** Pastes into the selected item (or its owners), or onto the active diagram. */
  void paste() {
    if (!workspace.isOpen() || clipboard.isEmpty()) return;
    var canvas = activeCanvas().orElse(null);
    if (canvas != null && diagramContext && !clipboard.isCut()) {
      var views = clipboard.pasteOnDiagram(canvas);
      if (!views.isEmpty()) {
        canvas.refresh();
        canvas.select(views);
      }
      return;
    }
    var row = tree.selectedRow();
    var target =
        row != null && row.item() != null
            ? row.item()
            : tree.selectedFolderOwner() != null
                ? tree.selectedFolderOwner()
                : workspace.state().snapshot().modelId();
    clipboard.paste(target);
    updateActions();
  }

  void pasteAsViews() {
    var canvas = activeCanvas().orElse(null);
    if (canvas == null || clipboard.isEmpty()) return;
    var views = clipboard.pasteAsViews(canvas);
    if (!views.isEmpty()) canvas.select(views);
  }

  /** Renames the selected item (the property its stereotype is named by) or diagram. */
  void renameSelection() {
    if (!workspace.isOpen()) return;
    var s = workspace.state().snapshot();
    var row = tree.selectedRow();
    UUID id = row != null ? row.id() : selectedItems().stream().findFirst().orElse(null);
    if (id == null) return;
    if (s.diagrams().containsKey(id)) {
      var name = dialogs.askText("Rename diagram", "Name:", s.diagrams().get(id).name());
      if (name == null || name.isBlank()) return;
      var edits = new ArrayList<Edit>(List.of(new RenameDiagram(id, name.strip())));
      // A diagram shown as its subject renames the subject too, so the two stay one name.
      var subject = row != null && id.equals(row.id()) ? row.subject() : null;
      var nameProperty =
          subject == null
              ? null
              : s.environment()
                  .diagramType(s.diagrams().get(id).type())
                  .map(t -> t.subject().nameProperty())
                  .orElse(null);
      if (nameProperty != null)
        edits.add(SetValue.of(subject, nameProperty, new Value.Text(name.strip())));
      run("Rename diagram", edits);
      return;
    }
    var item = s.item(id).orElse(null);
    if (item == null) return;
    var key = Names.writableName(s.environment(), item).orElse(null);
    if (key == null) {
      setStatus(Names.kind(s, id) + " items have no name");
      return;
    }
    var current = Names.storedName(s.environment(), item);
    var name = dialogs.askText("Rename " + Names.kind(s, id), "Name:", current);
    if (name == null || name.equals(current)) return;
    run("Rename", List.of(SetValue.of(id, key, name.isEmpty() ? null : new Value.Text(name))));
  }

  void duplicateSelection() {
    if (!workspace.isOpen()) return;
    var snapshot = workspace.state().snapshot();
    var ids =
        selectedItems().stream()
            .filter(id -> snapshot.contains(id) || snapshot.diagrams().containsKey(id))
            .toList();
    if (ids.isEmpty()) return;
    try {
      Edit edit =
          ids.size() == 1 && snapshot.diagrams().containsKey(ids.getFirst())
              ? new DuplicateDiagram(ids.getFirst(), null, null)
              : new DuplicateItems(new LinkedHashSet<>(ids), null);
      var result = workspace.execute(edit);
      if (!result.created().isEmpty()) tree.select(result.created().getFirst());
      setStatus("Duplicated " + ids.size() + " item(s)");
    } catch (CommandException e) {
      rejected(e);
    }
  }

  /**
   * <b>Add Library</b>: the profile's libraries (UML's primitive types and standard profile), each
   * enabled until the model holds it; empty when the profile has none.
   */
  Optional<JMenu> libraryMenu() {
    if (!workspace.isOpen()) return Optional.empty();
    var s = workspace.state().snapshot();
    var libraries = s.environment().libraries().values();
    if (libraries.isEmpty()) return Optional.empty();
    var menu = new JMenu("Add Library");
    for (var library : libraries) {
      var item = new JMenuItem(library.label());
      item.setToolTipText(library.description());
      item.setEnabled(library.items().stream().noneMatch(i -> s.item(i.id()).isPresent()));
      item.addActionListener(e -> addLibrary(library.id()));
      menu.add(item);
    }
    return Optional.of(menu);
  }

  /** Adds a profile library to the model root and selects it in the tree. */
  void addLibrary(String id) {
    if (!workspace.isOpen()) return;
    var s = workspace.state().snapshot();
    var library = s.environment().library(id).orElse(null);
    if (library == null) return;
    try {
      workspace.execute(new AddLibrary(id, s.modelId()));
      library.roots().stream().findFirst().ifPresent(r -> tree.select(r.id()));
      setStatus("Added " + library.label());
    } catch (CommandException e) {
      rejected(e);
    }
  }

  /** Moves the selected item to an owner the user picks among those that may own it. */
  void moveSelection() {
    if (!workspace.isOpen()) return;
    var s = workspace.state().snapshot();
    var ids = selectedItems().stream().filter(id -> s.item(id).isPresent()).toList();
    if (ids.isEmpty()) return;
    var env = s.environment();
    var choices = new ArrayList<Dialogs.Choice>();
    for (var candidate : s.items()) {
      if (ids.contains(candidate.id())) continue;
      if (ids.stream().anyMatch(id -> within(s, candidate.id(), id))) continue;
      boolean all =
          ids.stream()
              .allMatch(
                  id ->
                      !env.ownerRoles(candidate.stereotype(), s.item(id).orElseThrow().stereotype())
                          .isEmpty());
      if (!all) continue;
      choices.add(
          new Dialogs.Choice(
              candidate.id(),
              Names.kind(s, candidate.id()) + " " + Names.qualified(s, candidate.id()),
              candidate.ownerId() == null ? "the model root" : "",
              null));
    }
    choices.sort(Comparator.comparing(Dialogs.Choice::label));
    if (choices.isEmpty()) {
      setStatus("No other item may own the selection");
      return;
    }
    var target = dialogs.pick("Move to", choices);
    if (target == null) return;
    var edits = new ArrayList<Edit>();
    for (var id : ids) edits.add(new MoveItem(id, target));
    run("Move", edits);
  }

  /**
   * Changes the selected items to a specialization or generalization their stereotypes share,
   * keeping IDs, references and views; the choice lists the values each type would drop.
   */
  void changeTypeSelection() {
    if (!workspace.isOpen()) return;
    var s = workspace.state().snapshot();
    var items =
        selectedItems().stream()
            .map(id -> s.item(id).orElse(null))
            .filter(Objects::nonNull)
            .toList();
    if (items.isEmpty()) return;
    var env = s.environment();
    var candidates = new ArrayList<>(Retype.candidates(env, items.getFirst().stereotype()));
    for (var item : items.subList(1, items.size()))
      candidates.retainAll(Retype.candidates(env, item.stereotype()));
    candidates.removeIf(c -> items.stream().allMatch(i -> i.stereotype().equals(c)));
    if (candidates.isEmpty()) {
      setStatus("The selection has no specialization or generalization to change to");
      return;
    }
    var rows = new ArrayList<List<String>>();
    for (var c : candidates) {
      var dropped = new TreeSet<String>();
      for (var item : items) dropped.addAll(Retype.dropped(env, s, item, c));
      var label = env.stereotype(c).map(st -> st.label()).orElse(c.name());
      rows.add(
          List.of(
              label,
              c.toString(),
              env.isA(c, items.getFirst().stereotype()) ? "more specific" : "more general",
              dropped.isEmpty() ? "" : String.join(", ", dropped)));
    }
    int chosen =
        dialogs.chooseRow(
            "Change Type",
            "Change "
                + (items.size() == 1
                    ? Names.kind(s, items.getFirst().id())
                    : items.size() + " items")
                + " to:",
            List.of("Type", "ID", "Direction", "Values dropped"),
            rows);
    if (chosen < 0) return;
    var target = candidates.get(chosen);
    var edits = new ArrayList<Edit>();
    for (var item : items) edits.add(new Retype(item.id(), target));
    run("Change type", edits);
  }

  private static boolean within(Snapshot s, UUID id, UUID ancestor) {
    var seen = new HashSet<UUID>();
    for (var at = id;
        at != null && seen.add(at);
        at = s.item(at).map(i -> i.ownerId()).orElse(null)) if (at.equals(ancestor)) return true;
    return false;
  }

  /** Moves the selected ordered item one place up ({@code -1}) or down ({@code 1}). */
  void reorder(int direction) {
    if (!workspace.isOpen()) return;
    var state = workspace.state();
    var s = state.snapshot();
    var id = selectedItems().stream().findFirst().orElse(null);
    var item = id == null ? null : s.item(id).orElse(null);
    if (item == null) return;
    var group = Ordering.scope(s.environment(), s, item).orElse(null);
    if (group == null) {
      setStatus(Names.kind(s, id) + " items are not ordered");
      return;
    }
    var members = state.index().ordered(group);
    int at = -1;
    for (int i = 0; i < members.size(); i++) if (members.get(i).id().equals(id)) at = i;
    int to = at + direction;
    if (at < 0 || to < 0 || to >= members.size()) return;
    var others = new ArrayList<>(members);
    others.remove(at);
    UUID after = to == 0 ? null : others.get(to - 1).id();
    run(direction < 0 ? "Move up" : "Move down", List.of(new Reorder(id, after)));
    tree.select(id);
  }

  void find() {
    if (!workspace.isOpen()) return;
    showBottom(search);
    search.start();
  }

  void findUsages() {
    var id = selectedItems().stream().findFirst().orElse(null);
    if (id == null) return;
    var state = workspace.state();
    // An element of another model shown on a diagram has usages here and in the other models.
    if (state.snapshot().contains(id) || state.foreign().find(id).isPresent()) showUsages(id);
  }

  /**
   * Picks an element of another model of the project that the active diagram can draw and does not
   * show yet, and shows it read-only (docs/projects.md).
   */
  void showFromAnotherModel() {
    var canvas = activeCanvas().orElse(null);
    if (canvas == null || project == null || !workspace.isOpen()) return;
    var state = workspace.state();
    var choices = new ArrayList<Dialogs.Choice>();
    var drawn = new HashSet<UUID>();
    for (var n : canvas.scene().nodes()) drawn.add(n.itemId());
    for (var e : canvas.scene().edges()) drawn.add(e.itemId());
    for (var f : state.foreign().all()) {
      var item = f.item();
      if (drawn.contains(item.id())) continue;
      var name = state.foreign().sourceName(f, state.snapshot().environment());
      choices.add(
          new Dialogs.Choice(
              item.id(),
              (name.isBlank() ? item.stereotype().name() : name) + " — " + item.stereotype().name(),
              f.modelName(),
              null));
    }
    if (choices.isEmpty()) {
      setStatus("The other models of the project have nothing this diagram can show");
      return;
    }
    choices.sort(Comparator.comparing(Dialogs.Choice::detail).thenComparing(Dialogs.Choice::label));
    var picked = dialogs.pickGrouped("Show element from another model", choices);
    if (picked != null) canvas.show(picked, canvas.freePosition());
  }

  /**
   * Opens the model that owns a foreign element shown on a diagram, at that element; the current
   * model is closed first (with the usual prompt to save).
   */
  boolean openForeign(UUID itemId) {
    if (project == null) return false;
    var found = workspace.state().foreign().find(itemId).orElse(null);
    if (found == null) {
      setStatus("The model that owns this element is not in the project");
      return true;
    }
    var entry =
        project.models().stream()
            .filter(m -> m.id().equals(found.model()))
            .findFirst()
            .orElse(null);
    if (entry == null || !openProjectModel(entry)) return true;
    tree.select(itemId);
    form.show(itemId);
    setStatus(
        "Opened "
            + found.modelName()
            + " at "
            + ProfileModelTree.label(workspace.state().snapshot(), itemId));
    return true;
  }

  /** Items of the project's other models that reference any of {@code ids}, as saved. */
  List<dev.architect.project.ProjectReferences.Incoming> referencesFromOtherModels(Set<UUID> ids) {
    if (project == null || !workspace.isOpen()) return List.of();
    return dev.architect.project.ProjectReferences.incoming(
        savedModels(), workspace.state().snapshot().modelId(), ids);
  }

  /**
   * The project's models as saved: the window's shared saved models (open models from memory), or
   * each model read once when the window has no open models of the project.
   */
  private dev.architect.project.SavedModelSource savedModels() {
    var open = workspace.openModels();
    if (open != null) return open.saved();
    return new dev.architect.project.ProjectModels.FromDisk(
        project, workspace.runtime().capabilities());
  }

  void selectAll() {
    activeCanvas()
        .ifPresent(
            c -> {
              var views = new ArrayList<UUID>();
              c.scene().nodes().forEach(n -> views.add(n.id()));
              c.scene().edges().forEach(e -> views.add(e.id()));
              c.select(views);
            });
  }

  /** How {@link #align} lines up the selected shapes. */
  enum Align {
    LEFT("Align Left"),
    CENTER("Align Centers"),
    RIGHT("Align Right"),
    TOP("Align Tops"),
    MIDDLE("Align Middles"),
    BOTTOM("Align Bottoms");

    final String label;

    Align(String label) {
      this.label = label;
    }
  }

  /**
   * Lines up the selected shapes that share the first one's parent with it, in one step; shapes in
   * other containers are left alone.
   */
  void align(Align how) {
    var canvas = activeCanvas().orElse(null);
    if (canvas == null) return;
    var s = workspace.state().snapshot();
    var nodes = canvas.selection().stream().map(s.nodes()::get).filter(Objects::nonNull).toList();
    if (nodes.size() < 2) {
      setStatus("Select two or more shapes to align");
      return;
    }
    var first = nodes.getFirst();
    var edits = new ArrayList<Edit>();
    var a = first.bounds();
    for (var n : nodes.subList(1, nodes.size())) {
      if (!Objects.equals(n.parentId(), first.parentId())) continue;
      var b = n.bounds();
      double ax = a.x().doubleValue(), ay = a.y().doubleValue();
      double aw = a.width().doubleValue(), ah = a.height().doubleValue();
      double bw = b.width().doubleValue(), bh = b.height().doubleValue();
      double x = b.x().doubleValue(), y = b.y().doubleValue();
      switch (how) {
        case LEFT -> x = ax;
        case CENTER -> x = ax + (aw - bw) / 2;
        case RIGHT -> x = ax + aw - bw;
        case TOP -> y = ay;
        case MIDDLE -> y = ay + (ah - bh) / 2;
        case BOTTOM -> y = ay + ah - bh;
      }
      var moved = dev.architect.model.Bounds.of(x, y, bw, bh);
      if (!moved.equals(b)) edits.add(new SetBounds(n.id(), n.parentId(), moved));
    }
    if (edits.isEmpty()) return;
    run(how.label, edits);
  }

  void distribute(boolean horizontal) {
    var canvas = activeCanvas().orElse(null);
    if (canvas == null) return;
    var s = workspace.state().snapshot();
    var nodes = canvas.selection().stream().map(s.nodes()::get).filter(Objects::nonNull).toList();
    if (nodes.isEmpty()) {
      setStatus("Select three or more shapes in the same container to distribute");
      return;
    }
    var parent = nodes.getFirst().parentId();
    var bounds = new java.util.LinkedHashMap<UUID, dev.architect.diagrams.Rect>();
    for (var node : nodes)
      if (Objects.equals(node.parentId(), parent))
        bounds.put(node.id(), dev.architect.diagrams.Rect.of(node.bounds()));
    if (bounds.size() < 3) {
      setStatus("Select three or more shapes in the same container to distribute");
      return;
    }
    var edits = new ArrayList<Edit>();
    dev.architect.diagrams.Arrange.distribute(bounds, horizontal)
        .forEach((id, rect) -> edits.add(new SetBounds(id, parent, rect.toBounds())));
    if (!edits.isEmpty())
      run(horizontal ? "Distribute Horizontally" : "Distribute Vertically", edits);
  }

  /** The diagram of the active tab, as stored. */
  private Optional<Diagram> activeDiagram() {
    if (!workspace.isOpen()) return Optional.empty();
    var diagrams = workspace.state().snapshot().diagrams();
    return activeCanvas().map(c -> diagrams.get(c.diagramId()));
  }

  /** Switches the active diagram between straight lines and right-angle connectors. */
  void toggleConnectors() {
    var d = activeDiagram().orElse(null);
    if (d != null)
      run("Set connector style", List.of(new SetConnectorStyle(d.id(), !d.orthogonal())));
    updateActions();
  }

  /** Switches the active diagram between its colours and black and white only. */
  void toggleMonochrome() {
    var d = activeDiagram().orElse(null);
    if (d != null) run("Set color mode", List.of(new SetColorMode(d.id(), !d.monochrome())));
    updateActions();
  }

  /** Multiplies the zoom of the active diagram, or resets it for {@code 0}. */
  void zoom(double factor) {
    activeCanvas()
        .ifPresent(
            c -> {
              c.setZoom(factor == 0 ? 1 : Math.max(0.1, Math.min(8, c.zoom() * factor)));
              setStatus("Zoom " + Math.round(c.zoom() * 100) + "%");
            });
  }

  void validateModel() {
    if (!workspace.isOpen()) return;
    var findings = workspace.state().findings();
    long errors = findings.stream().filter(f -> f.diagnostic().isError()).count();
    setStatus(errors + " error(s), " + (findings.size() - errors) + " warning(s)");
    showBottom(problemsPanel);
  }

  void reviewChanges() {
    if (!workspace.isOpen()) return;
    showBottom(review);
    review.compare();
  }

  /** Runs edits as one step, reporting a rejection in the status bar. */
  private boolean run(String label, List<? extends Edit> edits) {
    try {
      workspace.execute(label, edits);
      return true;
    } catch (CommandException e) {
      rejected(e);
      return false;
    }
  }

  // ------------------------------------------------------------------ standard files

  /** The installed format to use: the only one, or the one the user chooses. */
  private ModelFormat chooseFormat(String title) {
    return chooseFormat(title, workspace.state().snapshot());
  }

  /** The installed format to use for {@code model}: the only one, or the one the user chooses. */
  private ModelFormat chooseFormat(String title, Snapshot model) {
    var formats = workspace.runtime().formats().forModel(model.environment());
    if (formats.isEmpty()) {
      dialogs.error(title, "No standard-file format is installed for this model's profile.");
      return null;
    }
    if (formats.size() == 1) return formats.getFirst();
    int choice =
        dialogs.choose(title, "Which format?", formats.stream().map(ModelFormat::label).toList());
    return choice < 0 ? null : formats.get(choice);
  }

  /** Writes the model in a standard-file format; derived output, the model does not change. */
  void exportModel() {
    if (workspace.isOpen()) exportModel(workspace.state().snapshot(), modelName());
  }

  /**
   * Exports one of the project's models: an open one as it is in the window, unsaved edits
   * included; a closed one read from its folder without opening it.
   */
  void exportProjectModel(dev.architect.project.ProjectManifest.ModelEntry entry) {
    var open = workspace.model(entry.id()).orElse(null);
    if (open != null) {
      exportModel(open.state().snapshot(), modelName(open));
      return;
    }
    if (project == null) return;
    var load = GenericReader.load(project.folder(entry), workspace.runtime().capabilities());
    var errors = load.diagnostics().stream().filter(d -> d.isError()).toList();
    if (load.snapshot() == null || !errors.isEmpty()) {
      dialogs.showText(
          "Cannot export",
          "The model has storage errors:",
          String.join("\n", errors.stream().map(Object::toString).toList()));
      return;
    }
    var s = load.snapshot();
    exportModel(s, ProfileModelTree.label(s, s.modelId()));
  }

  private void exportModel(Snapshot model, String name) {
    var format = chooseFormat("Export model", model);
    if (format == null) return;
    var file =
        dialogs.chooseSaveFile("Export model as " + format.label(), name, "." + format.extension());
    if (file == null) return;
    var result = format.export(model);
    try {
      Files.write(file, result.bytes());
    } catch (IOException e) {
      dialogs.error("Export failed", String.valueOf(e.getMessage()));
      return;
    }
    if (!result.report().isEmpty())
      dialogs.showText(
          "Exported with omissions",
          "The file does not carry:",
          String.join("\n", result.report().stream().map(Object::toString).toList()));
    setStatus("Exported the model to " + file + " (" + format.label() + ")");
  }

  /**
   * Imports a standard file into the selected container (or the model root) after a review of what
   * it creates, updates and leaves out; one undoable step.
   */
  void importFile() {
    if (!workspace.isOpen()) return;
    var format = chooseFormat("Import");
    if (format == null) return;
    var file = dialogs.chooseOpenFile("Import " + format.label(), "." + format.extension());
    if (file == null) return;
    var state = workspace.state();
    var s = state.snapshot();
    var row = tree.selectedRow();
    var target =
        row != null && row.item() != null && format.acceptsImport(s, row.item())
            ? row.item()
            : s.modelId();
    ImportPlan plan;
    try {
      if (Files.size(file) > 256L * 1024 * 1024) {
        dialogs.error("Cannot import", file + " is larger than 256 MB");
        return;
      }
      plan =
          format.plan(
              s,
              target,
              Files.readAllBytes(file),
              file.toAbsolutePath().normalize().toUri().toString(),
              UUID::randomUUID);
    } catch (IOException | InterchangeException | IllegalArgumentException e) {
      dialogs.error("Cannot import", String.valueOf(e.getMessage()));
      return;
    }
    if (!plan.changesModel() && plan.report().isEmpty()) {
      setStatus("Nothing to import: the model already has the file's content");
      return;
    }
    var panel =
        new ImportReviewPanel(file.getFileName().toString(), Names.qualified(s, target), plan);
    int button =
        dialogs.showPanel("Import " + file.getFileName(), panel, List.of("Import", "Cancel"));
    if (button != 0 || !plan.changesModel()) return;
    try {
      workspace
          .session()
          .execute(
              "Import " + file.getFileName(),
              state.revision(),
              state.environment(),
              List.of(plan.edit("Import")));
      setStatus(
          "Imported "
              + file.getFileName()
              + ": created "
              + plan.created()
              + ", updated "
              + plan.updated());
    } catch (CommandException e) {
      rejected(e);
    }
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
    activateOwner(diagramId);
    var s = workspace.state().snapshot();
    var diagram = s.diagrams().get(diagramId);
    if (diagram == null) return null;
    var type = s.environment().diagramType(diagram.type()).orElse(null);
    if (type != null && !type.graphical()) {
      openView(diagramId);
      return null;
    }
    var canvas = new ProfileModelCanvas(workspace.active(), diagramId, this::rejected, dialogs);
    canvas.addListener(
        new ProfileModelCanvas.Listener() {
          @Override
          public void selectionChanged(ProfileModelCanvas c) {
            if (!syncing) diagramContext = !c.selection().isEmpty();
            canvasSelected();
          }

          @Override
          public void status(String text) {
            setStatus(text);
          }

          @Override
          public boolean opened(ProfileModelCanvas c, UUID itemId) {
            if (workspace.state().snapshot().isForeign(itemId)) return openForeign(itemId);
            var target = DrillDown.target(workspace.state().snapshot(), itemId, c.diagramId());
            target.ifPresent(ProfileModelPanel.this::openDiagram);
            return target.isPresent();
          }

          @Override
          public void contextMenu(ProfileModelCanvas c, int x, int y) {
            canvasPopup(c, x, y);
          }
        });
    var editor = new JPanel(new BorderLayout());
    editor.putClientProperty("canvas", canvas);
    editor.add(
        palette(canvas, s.environment().diagramType(diagram.type()).orElse(null)),
        BorderLayout.WEST);
    editor.add(diagramToolbar(canvas), BorderLayout.NORTH);
    editor.add(new JScrollPane(canvas), BorderLayout.CENTER);
    canvases.put(diagramId, canvas);
    tabs.addTab(diagram.name(), editor);
    tabs.setTabComponentAt(tabs.indexOfComponent(editor), diagramTab(diagramId, editor));
    tabs.setSelectedComponent(editor);
    return canvas;
  }

  /**
   * The configuration bar above a diagram's canvas, laid out like the toolbar of a table. Its
   * controls use the window's shared actions, so they act on the active diagram and are enabled
   * with the menu items.
   */
  private JPanel diagramToolbar(ProfileModelCanvas canvas) {
    var bar = new JPanel(new FlowLayout(FlowLayout.LEADING, 4, 2));
    var alignMenu = new JPopupMenu();
    for (var a : Align.values()) alignMenu.add(new JMenuItem(actions.get("align" + a.name())));
    var align = new JButton("Align ▾");
    align.setToolTipText("Line up the selected shapes with the first one selected");
    align.getAccessibleContext().setAccessibleName("Align");
    align.addActionListener(e -> alignMenu.show(align, 0, align.getHeight()));
    bar.add(align);
    var distributeMenu = new JPopupMenu();
    distributeMenu.add(new JMenuItem(actions.get("distributeHorizontal")));
    distributeMenu.add(new JMenuItem(actions.get("distributeVertical")));
    var distribute = new JButton("Distribute ▾");
    distribute.setToolTipText("Space the selected shapes evenly between the outermost two");
    distribute.getAccessibleContext().setAccessibleName("Distribute");
    distribute.addActionListener(e -> distributeMenu.show(distribute, 0, distribute.getHeight()));
    bar.add(distribute);
    var focus = new JToggleButton("Focus");
    focus.setToolTipText(
        "Fade everything except the selection and what it is directly connected to");
    focus.addActionListener(e -> canvas.setFocusMode(focus.isSelected()));
    bar.add(focus);
    return bar;
  }

  /** Opens (or shows) the editor of a table, matrix or text view; null if it is not one. */
  ViewEditor openView(UUID diagramId) {
    var existing = views.get(diagramId);
    if (existing != null) {
      tabs.setSelectedComponent(existing);
      return existing;
    }
    activateOwner(diagramId);
    var s = workspace.state().snapshot();
    var diagram = s.diagrams().get(diagramId);
    var type = diagram == null ? null : s.environment().diagramType(diagram.type()).orElse(null);
    if (type == null || type.graphical()) return null;
    ViewEditor editor;
    if (type.isText()) {
      var text = new TextEditor(this, diagramId);
      text.onProblems(found -> problemsPanel.showText(diagramId, found));
      editor = text;
    } else
      editor =
          type.isTable() ? new TableEditor(this, diagramId) : new MatrixEditor(this, diagramId);
    editor.putClientProperty("view", editor);
    editor.onSelection(this::viewSelected);
    views.put(diagramId, editor);
    tabs.addTab(diagram.name(), editor);
    tabs.setTabComponentAt(tabs.indexOfComponent(editor), diagramTab(diagramId, editor));
    tabs.setSelectedComponent(editor);
    return editor;
  }

  /** An element selected in a table or matrix: selected in the tree and shown in the form. */
  private void viewSelected(UUID item) {
    if (syncing) return;
    syncing = true;
    try {
      tree.select(item);
    } finally {
      syncing = false;
    }
    form.show(item);
    documentation.show(workspace.state(), documentationTarget());
    updateActions();
  }

  private JComponent diagramTab(UUID diagramId, JComponent editor) {
    return DocumentTabs.header(tabs, editor, "Close diagram", () -> closeDiagram(diagramId));
  }

  /** Closes only the view; diagram edits belong to the model's shared session. */
  private void closeDiagram(UUID diagramId) {
    var view = views.remove(diagramId);
    if (view != null) {
      tabs.remove(view);
      problemsPanel.showText(diagramId, List.of());
      return;
    }
    var canvas = canvases.remove(diagramId);
    if (canvas == null) return;
    for (int i = 0; i < tabs.getTabCount(); i++)
      if (tabs.getComponentAt(i) instanceof JComponent c
          && c.getClientProperty("canvas") == canvas) {
        tabs.removeTabAt(i);
        break;
      }
  }

  /** The diagram type's palette: the selection tool, then a collapsible section per group. */
  private PalettePanel palette(ProfileModelCanvas canvas, DiagramType type) {
    return new PalettePanel(
        type,
        canvas::cancelTool,
        t -> {
          canvas.paletteTool(t);
          canvas.requestFocusInWindow();
        },
        actions.get("palette"),
        settings);
  }

  private void openFirstDiagram() {
    var s = workspace.state().snapshot();
    s.diagrams().values().stream()
        .sorted(
            Comparator.comparing(dev.architect.model.generic.Diagram::name)
                .thenComparing(d -> d.id()))
        .findFirst()
        .ifPresent(d -> openDiagram(d.id()));
  }

  /** Writes the active table or matrix as CSV, the same text as the CLI export. */
  void exportCsv() {
    var view = activeView().orElse(null);
    var diagram = view == null ? null : view.diagram().orElse(null);
    if (diagram == null) return;
    var file = dialogs.chooseSaveFile("Export as CSV", diagram.name(), ".csv");
    if (file == null) return;
    try {
      Files.writeString(file, view.csv(), StandardCharsets.UTF_8);
      setStatus("Exported '" + diagram.name() + "' to " + file);
    } catch (IOException e) {
      dialogs.error("Export failed", String.valueOf(e.getMessage()));
    }
  }

  /** Writes the active diagram as SVG, the same bytes as the CLI export. */
  void exportSvg() {
    var canvas = activeCanvas().orElse(null);
    if (canvas == null) return;
    var diagram = canvas.scene().diagram();
    var file = dialogs.chooseSaveFile("Export diagram as SVG", diagram.name(), ".svg");
    if (file == null) return;
    var scene =
        ProfileScene.of(workspace.state().shown(), diagram.id(), workspace.runtime().layouts());
    try {
      Files.writeString(file, ProfileSvg.write(scene), StandardCharsets.UTF_8);
      setStatus("Exported diagram '" + diagram.name() + "' to " + file);
    } catch (IOException e) {
      dialogs.error("Export failed", String.valueOf(e.getMessage()));
    }
  }

  /** Writes the active diagram as PNG, drawn as on screen at 100%. */
  void exportPng() {
    var canvas = activeCanvas().orElse(null);
    if (canvas == null) return;
    var diagram = canvas.scene().diagram();
    var file = dialogs.chooseSaveFile("Export diagram as PNG", diagram.name(), ".png");
    if (file == null) return;
    var image = image(diagram.id());
    try {
      if (!javax.imageio.ImageIO.write(image, "png", file.toFile()))
        throw new IOException("No PNG writer is available");
      setStatus("Exported diagram '" + diagram.name() + "' to " + file);
    } catch (IOException ex) {
      dialogs.error("Export failed", String.valueOf(ex.getMessage()));
    }
  }

  /** Puts the active diagram on the system clipboard as an image, drawn as the PNG export. */
  void copyImage() {
    var canvas = activeCanvas().orElse(null);
    if (canvas == null) return;
    var diagram = canvas.scene().diagram();
    var image = image(diagram.id());
    try {
      if (!GraphicsEnvironment.isHeadless())
        Toolkit.getDefaultToolkit()
            .getSystemClipboard()
            .setContents(new ImageSelection(image), null);
      setStatus("Copied diagram '" + diagram.name() + "' as an image");
    } catch (IllegalStateException e) {
      dialogs.error("Copy failed", "The system clipboard is busy; try again.");
    }
  }

  /** The diagram as the PNG export and image copy draw it: from the saved state, at 100%. */
  private java.awt.image.BufferedImage image(UUID diagram) {
    var scene = ProfileScene.of(workspace.state().shown(), diagram, workspace.runtime().layouts());
    return ProfileModelPainter.png(scene, getFont());
  }

  /** An image on the clipboard. */
  record ImageSelection(Image image) implements java.awt.datatransfer.Transferable {
    @Override
    public java.awt.datatransfer.DataFlavor[] getTransferDataFlavors() {
      return new java.awt.datatransfer.DataFlavor[] {java.awt.datatransfer.DataFlavor.imageFlavor};
    }

    @Override
    public boolean isDataFlavorSupported(java.awt.datatransfer.DataFlavor flavor) {
      return java.awt.datatransfer.DataFlavor.imageFlavor.equals(flavor);
    }

    @Override
    public Object getTransferData(java.awt.datatransfer.DataFlavor flavor)
        throws java.awt.datatransfer.UnsupportedFlavorException {
      if (!isDataFlavorSupported(flavor))
        throw new java.awt.datatransfer.UnsupportedFlavorException(flavor);
      return image;
    }
  }

  // ------------------------------------------------------------------ refresh and selection

  private void refresh() {
    var state = workspace.state();
    syncing = true;
    try {
      if (state == null) {
        tree.clear();
        diagramTree.clear();
        form.show(null);
        problemsPanel.show(null, List.of());
        usages.show(null, null);
        search.show(null);
        documentation.show(null, null);
        review.show(null);
        gitPanel.show(null);
      } else {
        var stages = Trace.stages("refresh");
        var open = workspace.models();
        boolean several = open.size() > 1;
        tree.rebuild(
            open.stream()
                .map(
                    m ->
                        new ProfileModelTree.Shown(
                            m.state().snapshot(),
                            m.state().index(),
                            m.session().isDirty() && previewDirectory == null))
                .toList());
        stages.mark("tree");
        diagramTree.rebuild(open.stream().map(m -> m.state().snapshot()).toList());
        stages.mark("diagram tree");
        removeEditorsOfClosedModels();
        for (var it = canvases.entrySet().iterator(); it.hasNext(); ) {
          var e = it.next();
          var own = e.getValue().model().state().snapshot();
          if (!own.diagrams().containsKey(e.getKey())) {
            for (int i = tabs.getTabCount() - 1; i >= 0; i--)
              if (tabs.getComponentAt(i) instanceof JComponent c
                  && c.getClientProperty("canvas") == e.getValue()) tabs.removeTabAt(i);
            it.remove();
          } else {
            e.getValue().refresh();
            for (int i = 0; i < tabs.getTabCount(); i++)
              if (tabs.getComponentAt(i) instanceof JComponent c
                  && c.getClientProperty("canvas") == e.getValue())
                tabs.setTitleAt(
                    i,
                    tabTitle(own.diagrams().get(e.getKey()).name(), e.getValue().model(), several));
          }
        }
        for (var it = views.entrySet().iterator(); it.hasNext(); ) {
          var e = it.next();
          var d = e.getValue().model().state().snapshot().diagrams().get(e.getKey());
          if (d == null || !e.getValue().refresh()) {
            tabs.remove(e.getValue());
            problemsPanel.showText(e.getKey(), List.of());
            it.remove();
          } else {
            int i = tabs.indexOfComponent(e.getValue());
            if (i >= 0) tabs.setTitleAt(i, tabTitle(d.name(), e.getValue().model(), several));
          }
        }
        stages.mark("canvases and views");
        form.rebuild();
        stages.mark("form");
        problemsPanel.show(state, workspace.session().storageDiagnostics());
        stages.mark("problems");
        if (usages.subject() != null) usages.show(state, usages.subject());
        search.show(state);
        stages.mark("usages and search");
        documentation.show(state, documentationTarget());
        stages.mark("documentation");
        review.show(state);
        stages.mark("review");
        gitPanel.follow(state);
        stages.mark("git");
        stages.log();
      }
    } finally {
      syncing = false;
    }
    updateActions();
    updateTitle();
  }

  /** A diagram tab's title: its name, and its model's while several models are open. */
  private static String tabTitle(String diagram, ModelWorkspace model, boolean several) {
    return several ? diagram + " — " + modelName(model) : diagram;
  }

  /** What the documentation view edits: the tree selection, item or diagram. */
  private TreeRef documentationTarget() {
    var row = tree.selectedRow();
    return row == null ? null : new TreeRef(row.id(), row.diagram());
  }

  private void treeSelected() {
    if (syncing) return;
    var row = tree.selectedRow();
    if (row != null) activateOwner(row.id());
    if (workspace.isOpen()) documentation.show(workspace.state(), documentationTarget());
    if (row == null) return;
    diagramContext = false;
    if (row.diagram() && row.subject() != null) form.show(row.subject());
    if (!row.diagram()) {
      form.show(row.id());
      syncing = true;
      try {
        activeCanvas().ifPresent(c -> c.reveal(row.id()));
        activeView().ifPresent(v -> v.reveal(row.id()));
      } finally {
        syncing = false;
      }
    }
    updateActions();
  }

  private void canvasSelected() {
    if (syncing) return;
    var canvas = activeCanvas().orElse(null);
    if (canvas == null) {
      diagramContext = false;
      updateActions();
      return;
    }
    var items = canvas.selectedItems();
    if (!items.isEmpty()) {
      syncing = true;
      try {
        tree.select(items.getFirst());
      } finally {
        syncing = false;
      }
      form.show(items.getFirst());
      documentation.show(workspace.state(), documentationTarget());
    }
    updateActions();
  }

  private void updateTitle() {
    if (!workspace.isOpen()) {
      titleListener.accept("Architect");
      return;
    }
    var s = workspace.state().snapshot();
    var root = s.environment().root();
    var open = workspace.models();
    boolean dirty = previewDirectory == null && open.stream().anyMatch(m -> m.session().isDirty());
    titleListener.accept(
        (dirty ? "*" : "")
            + (previewDirectory != null ? "Preview of " : "")
            + modelName()
            + (open.size() > 1
                ? " (+" + (open.size() - 1) + ")"
                : " — " + root.label() + " " + root.packageVersion())
            + (project == null ? "" : " — " + project.name())
            + " — Architect");
  }

  // ------------------------------------------------------------------ actions and menus

  private Action define(String name, String label, KeyStroke key, Runnable run) {
    var a =
        new AbstractAction(label) {
          @Override
          public void actionPerformed(ActionEvent e) {
            if (!Trace.ENABLED && !Trace.Stats.ENABLED) {
              run.run();
              return;
            }
            // Loads started in the background by the action (validation) are not included.
            long start = System.nanoTime();
            var loads = Trace.Loads.mark();
            long dialogs = EdtStats.nestedEvents();
            try {
              run.run();
            } finally {
              // About collects garbage for its live heap figure; neither it nor a reset is work.
              // A command that showed a dialog measured the user, not the application.
              if (!name.equals("about")
                  && !name.equals("resetStats")
                  && EdtStats.nestedEvents() == dialogs)
                Trace.Stats.record(
                    "menu " + label.replace("…", ""), Trace.ms(start), loads.total());
              Trace.log(
                  "action %s: %.0f ms, model loads %s", name, Trace.ms(start), loads.describe());
            }
          }
        };
    if (key != null) a.putValue(Action.ACCELERATOR_KEY, key);
    actions.put(name, a);
    return a;
  }

  private static KeyStroke key(int code, int modifiers) {
    return KeyStroke.getKeyStroke(code, modifiers | MENU_SHORTCUT);
  }

  /** The platform's menu shortcut modifier; the headless toolkit (CI, tests) throws when asked. */
  static final int MENU_SHORTCUT =
      GraphicsEnvironment.isHeadless()
          ? InputEvent.CTRL_DOWN_MASK
          : Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx();

  private void defineActions() {
    int shift = InputEvent.SHIFT_DOWN_MASK;
    define("new", "New Model…", key(KeyEvent.VK_N, 0), this::newModel);
    define("open", "Open Model…", key(KeyEvent.VK_O, 0), this::openModel);
    define("newProject", "New Project…", key(KeyEvent.VK_N, shift), this::newProject);
    define("openProject", "Open Project…", key(KeyEvent.VK_O, shift), this::openProject);
    define("closeProject", "Close Project", null, this::closeProject);
    define("importModel", "Import Model into Project…", null, this::importModel);
    define("removeModel", "Remove Model from Project…", null, this::removeModelFromProject);
    define("addProfile", "Add Profile Version to Project…", null, this::addProfileVersion);
    define("upgradeProject", "Upgrade Models of a Profile…", null, this::upgradeProfileModels);
    define("save", "Save", key(KeyEvent.VK_S, 0), this::save);
    define("saveAll", "Save All", key(KeyEvent.VK_S, InputEvent.ALT_DOWN_MASK), this::saveAll);
    define("saveCopy", "Save a Copy…", null, this::saveCopy);
    define(
        "settings",
        "Settings…",
        key(KeyEvent.VK_COMMA, 0),
        () -> SettingsPanel.show(settings, dialogs));
    define(
        "closeDiagram",
        "Close Diagram",
        key(KeyEvent.VK_W, 0),
        () -> {
          activeCanvas().ifPresent(c -> closeDiagram(c.diagramId()));
          activeView().ifPresent(v -> closeDiagram(v.diagramId()));
        });
    define("close", "Close Model", null, this::closeModel);
    define("closeAll", "Close All Models", null, this::closeAllModels);
    var palette = define("palette", "Palette", null, () -> {});
    palette.putValue(Action.SELECTED_KEY, settings.integer("palette.visible").orElse(1) != 0);
    palette.addPropertyChangeListener(
        e -> {
          if (Action.SELECTED_KEY.equals(e.getPropertyName()))
            settings.setInteger("palette.visible", Boolean.TRUE.equals(e.getNewValue()) ? 1 : 0);
        });
    define("reload", "Reload from Disk", null, this::reload);
    define("import", "Import…", null, this::importFile);
    define("exportModel", "Export Model…", null, this::exportModel);
    define("export", "Export Diagram as SVG…", null, this::exportSvg);
    define("exportPng", "Export Diagram as PNG…", null, this::exportPng);
    define("copyImage", "Copy Diagram as Image", null, this::copyImage);
    define("exportCsv", "Export Table as CSV…", null, this::exportCsv);
    define("info", "Profile Information…", null, this::profileInfo);
    define("changeProfile", "Change Profile…", null, this::changeProfile);
    define("about", "About " + AboutInfo.PRODUCT + "…", null, this::about);
    define(
        "resetStats",
        "Reset Performance Statistics",
        null,
        () -> {
          Trace.Stats.reset();
          setStatus("Performance statistics reset; Help ▸ About shows them");
        });
    define(
        "exit",
        "Close Window",
        key(KeyEvent.VK_W, shift),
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
        key(KeyEvent.VK_Z, shift),
        () -> {
          if (workspace.isOpen()) workspace.redo();
        });
    define("cut", "Cut", key(KeyEvent.VK_X, 0), () -> copySelection(true));
    define("copy", "Copy", key(KeyEvent.VK_C, 0), () -> copySelection(false));
    define("paste", "Paste", key(KeyEvent.VK_V, 0), this::paste);
    define("pasteViews", "Paste as Views", key(KeyEvent.VK_V, shift), this::pasteAsViews);
    define("rename", "Rename…", KeyStroke.getKeyStroke(KeyEvent.VK_F2, 0), this::renameSelection);
    define("duplicate", "Duplicate", key(KeyEvent.VK_D, 0), this::duplicateSelection);
    define("delete", "Delete from Model…", key(KeyEvent.VK_DELETE, 0), this::deleteSelection);
    define("move", "Move to…", null, this::moveSelection);
    define("changeType", "Change Type…", null, this::changeTypeSelection);
    define("newElement", "New Element…", key(KeyEvent.VK_N, shift), this::newElement);
    define("moveUp", "Move Up", key(KeyEvent.VK_UP, InputEvent.ALT_DOWN_MASK), () -> reorder(-1));
    define(
        "moveDown", "Move Down", key(KeyEvent.VK_DOWN, InputEvent.ALT_DOWN_MASK), () -> reorder(1));
    define("find", "Find…", key(KeyEvent.VK_F, shift), this::find);
    define("usages", "Find Usages", key(KeyEvent.VK_U, shift), this::findUsages);
    define(
        "remove",
        "Remove from Diagram",
        null,
        () -> activeCanvas().ifPresent(ProfileModelCanvas::removeSelectedViews));
    define("selectAll", "Select All in Diagram", key(KeyEvent.VK_A, shift), this::selectAll);
    define(
        "resetLabels",
        "Reset Label Positions",
        null,
        () -> activeCanvas().ifPresent(ProfileModelCanvas::resetLabels));
    define(
        "straighten",
        "Straighten Selected Lines",
        null,
        () -> activeCanvas().ifPresent(ProfileModelCanvas::straightenLines));
    define("showForeign", "Show Element from Another Model…", null, this::showFromAnotherModel);
    define("orthogonalConnectors", "Right-Angle Connectors", null, this::toggleConnectors)
        .putValue(Action.SELECTED_KEY, false);
    define("monochrome", "Black & White", null, this::toggleMonochrome)
        .putValue(Action.SELECTED_KEY, false);
    for (var a : Align.values()) define("align" + a.name(), a.label, null, () -> align(a));
    define("distributeHorizontal", "Distribute Horizontally", null, () -> distribute(true));
    define("distributeVertical", "Distribute Vertically", null, () -> distribute(false));
    define("zoomIn", "Zoom In", key(KeyEvent.VK_EQUALS, 0), () -> zoom(1.25));
    define("zoomOut", "Zoom Out", key(KeyEvent.VK_MINUS, 0), () -> zoom(0.8));
    define("zoomReset", "Actual Size", key(KeyEvent.VK_0, 0), () -> zoom(0));
    define("validateModel", "Validate", key(KeyEvent.VK_F7, 0), this::validateModel);
    define("reviewChanges", "Review Changes", null, this::reviewChanges);
    define("stage", "Stage All Changes", null, gitActions::stageModelChanges);
    define("commit", "Commit…", null, gitActions::commit);
    define("resolve", "Resolve Git Conflicts…", null, gitActions::resolveConflicts);
    define(
        "agentAccess",
        "Agent Access…",
        null,
        () -> {
          showBottom(agents);
          if (!agentAccess.isEnabled()) agents.toggle();
        });
    define("validate", "Validate Profile Folder…", null, this::validateProfile);
    define("preview", "Preview Profile Folder…", null, this::previewProfile);
    dock(primaryDock, KeyEvent.VK_A, key(KeyEvent.VK_B, 0));
    dock(secondaryDock, KeyEvent.VK_C, key(KeyEvent.VK_B, InputEvent.ALT_DOWN_MASK));
    dock(bottomDock, KeyEvent.VK_B, key(KeyEvent.VK_J, 0));
  }

  private static void dock(DockedPanel dock, int mnemonic, KeyStroke key) {
    var action = dock.toggleAction();
    action.putValue(Action.MNEMONIC_KEY, mnemonic);
    action.putValue(Action.ACCELERATOR_KEY, key);
  }

  private void updateActions() {
    boolean open = workspace.isOpen();
    boolean canvas = open && activeCanvas().isPresent();
    for (var name :
        List.of(
            "save",
            "saveAll",
            "saveCopy",
            "close",
            "closeAll",
            "reload",
            "info",
            "newElement",
            "delete",
            "remove",
            "cut",
            "copy",
            "rename",
            "duplicate",
            "move",
            "changeType",
            "moveUp",
            "moveDown",
            "find",
            "usages",
            "validateModel",
            "reviewChanges",
            "stage",
            "commit",
            "resolve",
            "changeProfile")) actions.get(name).setEnabled(open);
    // A project is served to agents even with no model open.
    actions.get("agentAccess").setEnabled(agentAccess.isEnabled() || agentAccess.canEnable());
    boolean formats =
        open
            && !workspace
                .runtime()
                .formats()
                .forModel(workspace.state().snapshot().environment())
                .isEmpty();
    actions.get("import").setEnabled(formats);
    actions.get("exportModel").setEnabled(formats);
    actions.get("paste").setEnabled(open && !clipboard.isEmpty());
    actions.get("pasteViews").setEnabled(canvas && !clipboard.isEmpty() && !clipboard.isCut());
    actions.get("undo").setEnabled(open && workspace.session().editor().canUndo());
    actions.get("redo").setEnabled(open && workspace.session().editor().canRedo());
    for (var name :
        List.of(
            "closeDiagram",
            "export",
            "exportPng",
            "copyImage",
            "selectAll",
            "zoomIn",
            "zoomOut",
            "zoomReset")) actions.get(name).setEnabled(canvas);
    actions.get("closeDiagram").setEnabled(canvas || open && activeView().isPresent());
    actions.get("exportCsv").setEnabled(open && activeView().isPresent());
    for (var a : Align.values()) actions.get("align" + a.name()).setEnabled(canvas);
    actions.get("distributeHorizontal").setEnabled(canvas);
    actions.get("distributeVertical").setEnabled(canvas);
    actions.get("straighten").setEnabled(canvas);
    actions.get("showForeign").setEnabled(canvas && project != null);
    actions.get("closeProject").setEnabled(project != null);
    var connectors = actions.get("orthogonalConnectors");
    connectors.setEnabled(canvas);
    connectors.putValue(
        Action.SELECTED_KEY, activeDiagram().map(Diagram::orthogonal).orElse(false));
    var monochrome = actions.get("monochrome");
    monochrome.setEnabled(canvas);
    monochrome.putValue(
        Action.SELECTED_KEY, activeDiagram().map(Diagram::monochrome).orElse(false));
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
    file.setMnemonic('F');
    for (var name : List.of("newProject", "openProject"))
      file.add(new JMenuItem(actions.get(name)));
    file.add(recentMenu);
    file.add(new JMenuItem(actions.get("closeProject")));
    file.addSeparator();
    for (var name : List.of("new", "open", "importModel", "removeModel"))
      file.add(new JMenuItem(actions.get(name)));
    file.addMenuListener(
        new javax.swing.event.MenuListener() {
          @Override
          public void menuSelected(javax.swing.event.MenuEvent e) {
            fillRecent();
          }

          @Override
          public void menuDeselected(javax.swing.event.MenuEvent e) {}

          @Override
          public void menuCanceled(javax.swing.event.MenuEvent e) {}
        });
    fillRecent();
    file.addSeparator();
    for (var name : List.of("save", "saveAll", "saveCopy", "reload"))
      file.add(new JMenuItem(actions.get(name)));
    file.addSeparator();
    for (var name : List.of("import", "exportModel", "export", "exportPng", "exportCsv"))
      file.add(new JMenuItem(actions.get(name)));
    file.addSeparator();
    var profile = new JMenu("Profile");
    for (var name : List.of("info", "validate", "preview"))
      profile.add(new JMenuItem(actions.get(name)));
    profile.addSeparator();
    for (var name : List.of("addProfile", "upgradeProject"))
      profile.add(new JMenuItem(actions.get(name)));
    file.add(profile);
    file.addSeparator();
    file.add(new JMenuItem(actions.get("closeDiagram")));
    file.add(new JMenuItem(actions.get("close")));
    file.add(new JMenuItem(actions.get("closeAll")));
    file.add(new JMenuItem(actions.get("exit")));
    bar.add(file);

    var edit = new JMenu("Edit");
    edit.setMnemonic('E');
    for (var name : List.of("undo", "redo")) edit.add(new JMenuItem(actions.get(name)));
    edit.addSeparator();
    for (var name : List.of("cut", "copy", "copyImage", "paste", "pasteViews"))
      edit.add(new JMenuItem(actions.get(name)));
    edit.addSeparator();
    for (var name :
        List.of("rename", "duplicate", "delete", "move", "changeType", "moveUp", "moveDown"))
      edit.add(new JMenuItem(actions.get(name)));
    edit.addSeparator();
    for (var name : List.of("find", "usages")) edit.add(new JMenuItem(actions.get(name)));
    edit.addSeparator();
    edit.add(new JMenuItem(actions.get("settings")));
    bar.add(edit);

    var model = new JMenu("Model");
    model.setMnemonic('M');
    model.addMenuListener(
        new javax.swing.event.MenuListener() {
          @Override
          public void menuSelected(javax.swing.event.MenuEvent e) {
            model.removeAll();
            model.add(new JMenuItem(actions.get("newElement")));
            showOnDiagram().ifPresent(model::add);
            libraryMenu().ifPresent(model::add);
            model.addSeparator();
            model.add(new JMenuItem(actions.get("validateModel")));
            model.add(new JMenuItem(actions.get("changeProfile")));
            model.addSeparator();
            for (var name : List.of("reviewChanges", "stage", "commit", "resolve"))
              model.add(new JMenuItem(actions.get(name)));
            model.addSeparator();
            model.add(new JMenuItem(actions.get("agentAccess")));
          }

          @Override
          public void menuDeselected(javax.swing.event.MenuEvent e) {}

          @Override
          public void menuCanceled(javax.swing.event.MenuEvent e) {}
        });
    bar.add(model);

    var diagram = new JMenu("Diagram");
    diagram.setMnemonic('D');
    for (var name : List.of("remove", "selectAll")) diagram.add(new JMenuItem(actions.get(name)));
    var align = new JMenu("Align");
    for (var a : Align.values()) align.add(new JMenuItem(actions.get("align" + a.name())));
    diagram.add(align);
    var distribute = new JMenu("Distribute");
    distribute.add(new JMenuItem(actions.get("distributeHorizontal")));
    distribute.add(new JMenuItem(actions.get("distributeVertical")));
    diagram.add(distribute);
    diagram.add(new JMenuItem(actions.get("resetLabels")));
    diagram.add(new JMenuItem(actions.get("straighten")));
    diagram.add(new JMenuItem(actions.get("showForeign")));
    diagram.addSeparator();
    diagram.add(new JCheckBoxMenuItem(actions.get("orthogonalConnectors")));
    diagram.add(new JCheckBoxMenuItem(actions.get("monochrome")));
    diagram.addMenuListener(
        new javax.swing.event.MenuListener() {
          @Override
          public void menuSelected(javax.swing.event.MenuEvent e) {
            updateActions();
          }

          @Override
          public void menuDeselected(javax.swing.event.MenuEvent e) {}

          @Override
          public void menuCanceled(javax.swing.event.MenuEvent e) {}
        });
    diagram.addSeparator();
    for (var name : List.of("zoomIn", "zoomOut", "zoomReset"))
      diagram.add(new JMenuItem(actions.get(name)));
    bar.add(diagram);

    var view = new JMenu("View");
    view.setMnemonic('V');
    for (var dock : docks()) view.add(new JCheckBoxMenuItem(dock.toggleAction()));
    view.add(new JCheckBoxMenuItem(actions.get("palette")));
    view.addSeparator();
    for (int t = 0; t < bottom.getTabCount(); t++) {
      var component = bottom.getComponentAt(t);
      var item = new JMenuItem(bottom.getTitleAt(t));
      item.addActionListener(e -> showBottom(component));
      view.add(item);
    }
    bar.add(view);

    var help = new JMenu("Help");
    help.setMnemonic('H');
    help.add(new JMenuItem(actions.get("about")));
    if (Trace.Stats.ENABLED) help.add(new JMenuItem(actions.get("resetStats")));
    bar.add(help);
    return bar;
  }

  /** One thing the New Element dialog offers to create, in a group of the dialog. */
  record Creation(String group, String label, Runnable run) {}

  static final String DIAGRAMS = "Diagrams";
  static final String VIEWS = "Tables, matrices & text views";
  static final String GENERAL = "General";
  static final String OTHER = "Other";

  /** The owner of new content: the tree selection's item, or the model. */
  private UUID creationOwner() {
    var row = tree.selectedRow();
    if (row != null && row.item() != null) return row.item();
    var folderOwner = tree.selectedFolderOwner();
    return folderOwner != null ? folderOwner : workspace.state().snapshot().modelId();
  }

  /**
   * What may be created under the tree selection's owner, by group: its diagrams; then, under each
   * diagram type, the elements its palette creates; elements every palette creates as general; and
   * the elements no palette creates. An owner holding a stereotype in several roles gets one entry
   * per role.
   */
  List<Creation> creations() {
    if (!workspace.isOpen()) return List.of();
    var owner = creationOwner();
    var env = workspace.state().snapshot().environment();
    var ownerItem = workspace.state().snapshot().item(owner).orElse(null);
    var groups = new LinkedHashMap<String, List<Creation>>();
    groups.put(DIAGRAMS, new ArrayList<>());
    groups.put(VIEWS, new ArrayList<>());
    for (var type : env.diagramTypes())
      if (type.graphical()) groups.putIfAbsent(type.label(), new ArrayList<>());
    groups.putIfAbsent(GENERAL, new ArrayList<>());
    groups.putIfAbsent(OTHER, new ArrayList<>());
    for (var type : diagramTypes(owner)) {
      var group = type.graphical() ? DIAGRAMS : VIEWS;
      groups.get(group).add(new Creation(group, type.label(), () -> createDiagram(owner, type)));
    }
    var homes = paletteGroups(env);
    for (var stereotype : creatable(owner)) {
      var label = env.stereotype(stereotype).orElseThrow().label();
      var roles =
          ownerItem == null
              ? List.<String>of()
              : env.ownerRoles(ownerItem.stereotype(), stereotype);
      for (var group : homes.getOrDefault(stereotype, List.of(OTHER)))
        if (roles.size() < 2)
          groups.get(group).add(new Creation(group, label, () -> createItem(owner, stereotype)));
        else
          for (var role : roles)
            groups
                .get(group)
                .add(
                    new Creation(
                        group,
                        label + " (" + words(role) + ")",
                        () -> createItem(owner, stereotype, role)));
    }
    return groups.values().stream().flatMap(List::stream).toList();
  }

  /**
   * The groups of each stereotype a palette creates: the labels of the diagram types whose palette
   * tools create it, or {@link #GENERAL} if every palette does.
   */
  static Map<StereotypeId, List<String>> paletteGroups(ProfileEnvironment env) {
    var groups = new HashMap<StereotypeId, List<String>>();
    int palettes = 0;
    for (var type : env.diagramTypes()) {
      var created = new LinkedHashSet<StereotypeId>();
      for (var group : type.palette())
        for (var tool : group.tools())
          type.recipe(tool.recipe()).stream()
              .flatMap(r -> r.steps().stream())
              .filter(Recipe.Step.Create.class::isInstance)
              .findFirst()
              .ifPresent(step -> created.add(((Recipe.Step.Create) step).stereotype()));
      if (created.isEmpty()) continue;
      palettes++;
      for (var id : created) groups.computeIfAbsent(id, k -> new ArrayList<>()).add(type.label());
    }
    if (palettes > 1)
      for (var e : groups.entrySet())
        if (e.getValue().size() == palettes) e.setValue(List.of(GENERAL));
    return groups;
  }

  /** Asks which element or diagram to create under the tree selection, and creates it. */
  void newElement() {
    var creations = creations();
    if (creations.isEmpty()) {
      setStatus("Nothing can be created in the selected item");
      return;
    }
    var byId = new HashMap<UUID, Creation>();
    var choices = new ArrayList<Dialogs.Choice>();
    for (var c : creations) {
      var id = UUID.randomUUID();
      byId.put(id, c);
      choices.add(new Dialogs.Choice(id, c.label(), c.group(), null));
    }
    var s = workspace.state().snapshot();
    var picked = dialogs.pickGrouped("New in " + Names.qualified(s, creationOwner()), choices);
    if (picked != null) byId.get(picked).run().run();
  }

  /** "Show on Diagram" for a tree selection the active diagram does not show, or none. */
  private Optional<JMenuItem> showOnDiagram() {
    var canvas = activeCanvas().orElse(null);
    var row = tree.selectedRow();
    if (canvas == null
        || row == null
        || row.diagram()
        || !workspace.isOpen()
        || !canvas.scene().viewsOf(row.id()).isEmpty()) return Optional.empty();
    var show = new JMenuItem("Show on Diagram");
    show.addActionListener(e -> canvas.show(row.id(), canvas.freePosition()));
    return Optional.of(show);
  }

  private void popup(MouseEvent e) {
    if (!e.isPopupTrigger()) return;
    var path = tree.getPathForLocation(e.getX(), e.getY());
    if (path != null) tree.setSelectionPath(path);
    showPopup(tree, e.getX(), e.getY());
  }

  /**
   * The diagram's context menu: for selected shapes and lines, what edits their items and views; on
   * empty space, what applies to the whole diagram.
   */
  private void canvasPopup(ProfileModelCanvas canvas, int x, int y) {
    if (workspace.isOpen()) canvasMenu(canvas).show(canvas, x, y);
  }

  /** The context menu for a diagram's current selection. */
  JPopupMenu canvasMenu(ProfileModelCanvas canvas) {
    var selection = canvas.selection();
    diagramContext = !selection.isEmpty();
    updateActions();
    var menu = new JPopupMenu();
    if (selection.isEmpty()) {
      for (var name : List.of("paste", "pasteViews", "selectAll", "showForeign"))
        menu.add(new JMenuItem(actions.get(name)));
      menu.addSeparator();
      menu.add(new JCheckBoxMenuItem(actions.get("orthogonalConnectors")));
      menu.add(new JCheckBoxMenuItem(actions.get("monochrome")));
      menu.addSeparator();
      for (var name : List.of("copyImage", "export", "exportPng"))
        menu.add(new JMenuItem(actions.get(name)));
    } else {
      for (var name : List.of("cut", "copy", "paste")) menu.add(new JMenuItem(actions.get(name)));
      menu.addSeparator();
      for (var name : List.of("rename", "duplicate", "move", "changeType"))
        menu.add(new JMenuItem(actions.get(name)));
      menu.addSeparator();
      menu.add(new JMenuItem(actions.get("usages")));
      long shapes = selection.stream().filter(v -> canvas.scene().node(v).isPresent()).count();
      boolean lines = selection.stream().anyMatch(v -> canvas.scene().edge(v).isPresent());
      if (shapes > 1 || lines) menu.addSeparator();
      if (shapes > 1) {
        var align = new JMenu("Align");
        for (var a : Align.values()) align.add(new JMenuItem(actions.get("align" + a.name())));
        menu.add(align);
        var distribute = new JMenu("Distribute");
        distribute.add(new JMenuItem(actions.get("distributeHorizontal")));
        distribute.add(new JMenuItem(actions.get("distributeVertical")));
        menu.add(distribute);
      }
      if (lines) menu.add(new JMenuItem(actions.get("straighten")));
      menu.add(new JMenuItem(actions.get("resetLabels")));
      menu.addSeparator();
      menu.add(new JMenuItem(actions.get("remove")));
      menu.add(new JMenuItem(actions.get("delete")));
    }
    return menu;
  }

  private void showPopup(Component invoker, int x, int y) {
    treeMenu().show(invoker, x, y);
  }

  /** The containment tree's context menu for its selected row. */
  JPopupMenu treeMenu() {
    var menu = new JPopupMenu();
    var row = tree.selectedRow();
    if (row != null
        && !row.diagram()
        && workspace.isOpen()
        && row.id().equals(workspace.state().snapshot().modelId())) {
      modelMenu(menu, workspace.active());
      return menu;
    }
    menu.add(new JMenuItem(actions.get("newElement")));
    showOnDiagram().ifPresent(menu::add);
    menu.addSeparator();
    for (var name : List.of("cut", "copy", "paste")) menu.add(new JMenuItem(actions.get(name)));
    menu.addSeparator();
    for (var name : List.of("rename", "duplicate", "move", "changeType", "moveUp", "moveDown"))
      menu.add(new JMenuItem(actions.get(name)));
    menu.addSeparator();
    menu.add(new JMenuItem(actions.get("usages")));
    menu.add(new JMenuItem(actions.get("delete")));
    return menu;
  }

  /**
   * A model row's menu (selecting the row made {@code model} the active model): what applies to the
   * model as a whole, not what edits elements.
   */
  private void modelMenu(JPopupMenu menu, ModelWorkspace model) {
    menu.add(new JMenuItem(actions.get("close")));
    menu.add(new JMenuItem(actions.get("exportModel")));
    menu.addSeparator();
    var id = model.state().snapshot().modelId();
    var delete = new JMenuItem("Delete Model…");
    delete.setEnabled(project != null && project.model(id).isPresent());
    if (!delete.isEnabled()) delete.setToolTipText("Only a project's models can be deleted");
    delete.addActionListener(e -> deleteModel(id));
    menu.add(delete);
  }
}
