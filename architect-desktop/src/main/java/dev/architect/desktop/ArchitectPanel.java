package dev.architect.desktop;

import dev.architect.commands.*;
import dev.architect.diagrams.*;
import dev.architect.model.*;
import java.awt.*;
import java.awt.event.*;
import java.util.*;
import java.util.List;
import java.util.function.Consumer;
import javax.swing.*;
import javax.swing.event.*;

/**
 * The main window content: the containment tree (primary panel, left), diagram tabs (main area),
 * the property form (secondary panel, right), problems, usages and the other views as tabs in a
 * bottom panel below the diagrams, a banner for external changes and recovery, and a status bar.
 * The three panels are resizable and can be shown or hidden from the View menu. Tree, diagrams and
 * properties show one selection: selecting a shape selects its element in the tree and form, and
 * selecting an element in the tree highlights its views in the active diagram. {@link #menuBar()}
 * provides the menus; every command has a keyboard accelerator or mnemonic. The panel holds no
 * model state of its own: it renders the {@link Workspace}'s current state and sends every edit
 * through {@link ModelActions}.
 */
public final class ArchitectPanel extends JPanel {
  private final ModelActions actions;
  private final Workspace workspace;
  private final UserSettings settings;
  private final ModelTreePanel treePanel;
  private final PropertyPanel properties;
  private final ProblemsPanel problems;
  private final UsagesPanel usages;
  private final SearchPanel search;
  private final DocumentationPanel documentation;
  private final ModelClipboard clipboard;
  private final AgentAccess agentAccess;
  private final AgentPanel agents;
  private final GitActions gitActions;
  private final GitPanel gitPanel;
  private final ReviewPanel review;
  private final DiagramActions diagramActions;
  private final DiagramTabs diagrams;
  private final JTabbedPane bottom = new JTabbedPane();

  /** The smallest the diagram area gets when the panels around it are dragged larger. */
  private static final Dimension MIN_DIAGRAMS = new Dimension(160, 120);

  private final JSplitPane mainSplit;
  private final JSplitPane editorSplit;
  private final JSplitPane centerSplit;
  private final DockedPanel primaryDock;
  private final DockedPanel secondaryDock;
  private final DockedPanel bottomDock;
  private final JLabel status = new JLabel("Open or create a model to begin");
  private final JLabel dirty = new JLabel(" ");
  private final JPanel banner = new JPanel(new BorderLayout(6, 0));
  private final JLabel bannerText = new JLabel();
  private final JPanel bannerButtons = new JPanel(new FlowLayout(FlowLayout.TRAILING, 4, 0));
  private final Map<String, Action> registry = new LinkedHashMap<>();
  private final JMenu recentMenu = new JMenu("Open recent");
  private final JMenu elementMenu = new JMenu("Element");
  private Consumer<String> titleListener = t -> {};
  private Runnable exitHandler = () -> {};
  private final JCheckBoxMenuItem snapItem = new JCheckBoxMenuItem("Snap to grid", true);
  private UUID shownSession;
  private boolean refreshingTree;
  private boolean syncingSelection;

  public ArchitectPanel(Workspace workspace, UserSettings settings, Dialogs dialogs) {
    super(new BorderLayout());
    this.workspace = workspace;
    this.settings = settings;
    this.actions = new ModelActions(workspace, settings, dialogs, this::setStatus);
    treePanel = new ModelTreePanel(actions, this::setStatus);
    properties = new PropertyPanel(actions, this::navigate);
    problems = new ProblemsPanel(this::navigate);
    usages = new UsagesPanel(this::navigate);
    search = new SearchPanel(this::navigate, this::selectedElement);
    documentation = new DocumentationPanel(actions);
    clipboard = new ModelClipboard(actions, this::setStatus);
    agentAccess = new AgentAccess(workspace, 0);
    agents = new AgentPanel(agentAccess, workspace, dialogs, this::setStatus);
    diagramActions = new DiagramActions(actions, this::setStatus);
    gitActions = new GitActions(actions, this::setStatus);
    gitPanel = new GitPanel(gitActions, this::navigate);
    review = new ReviewPanel(gitActions, this::navigate);
    actions.setConflictResolver(gitActions::resolve);
    diagrams = new DiagramTabs(diagramActions, this::attach);
    actions.setSelector(this::navigate);
    actions.setCommitPendingEdits(
        () ->
            treePanel.commitPendingEdit()
                && properties.commitPendingEdits()
                && documentation.commitPendingEdit());
    properties.setUsagesListener(this::showUsages);
    treePanel.setPopupMenu(this::contextMenu);
    treePanel.setOpenHandler(ref -> openDiagram(ref.id()));
    diagrams.tabbedPane().addChangeListener(e -> diagramTabChanged());

    bottom.addTab("Problems", problems);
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
    // The diagrams take up window resizes; the panels around them keep their size. Only the
    // diagrams have a minimum size, so the primary, secondary and bottom panels can each grow
    // until the diagrams reach it, whatever the minimum size of the views inside the panels.
    diagrams.setMinimumSize(MIN_DIAGRAMS);
    for (var panel : List.of(treePanel, properties, bottom)) panel.setMinimumSize(new Dimension());
    centerSplit = new JSplitPane(JSplitPane.VERTICAL_SPLIT, diagrams, bottom);
    centerSplit.setResizeWeight(1);
    editorSplit =
        new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, centerSplit, properties) {
          // The secondary panel keeps its width when the primary panel grows, as it does when
          // the window shrinks: the primary panel stops where the diagrams reach their minimum.
          @Override
          public Dimension getMinimumSize() {
            var min = getLeftComponent().getMinimumSize();
            var right = getRightComponent();
            return right.isVisible()
                ? new Dimension(min.width + getDividerSize() + right.getWidth(), min.height)
                : min;
          }
        };
    editorSplit.setResizeWeight(1);
    mainSplit = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, treePanel, editorSplit);
    mainSplit.setResizeWeight(0);
    // The look and feel frames each split pane, and nested frames would draw two lines between
    // the tree and the diagrams but none beside the property form, so the dividers looked
    // unalike. The panels inside draw their own frames instead.
    for (var split : List.of(mainSplit, editorSplit, centerSplit)) {
      split.setBorder(BorderFactory.createEmptyBorder());
    }
    primaryDock = new DockedPanel(mainSplit, true, "Primary panel", "primary", 0.22, settings);
    secondaryDock =
        new DockedPanel(editorSplit, false, "Secondary panel", "secondary", 0.3, settings);
    bottomDock = new DockedPanel(centerSplit, false, "Bottom panel", "bottom", 0.3, settings);

    banner.setBorder(BorderFactory.createEmptyBorder(4, 8, 4, 8));
    banner.setBackground(new Color(0xFEF3C7));
    bannerButtons.setOpaque(false);
    bannerText.getAccessibleContext().setAccessibleName("Notification");
    banner.add(bannerText, BorderLayout.CENTER);
    banner.add(bannerButtons, BorderLayout.EAST);
    banner.setVisible(false);
    add(banner, BorderLayout.NORTH);
    add(mainSplit, BorderLayout.CENTER);
    var statusBar = new JPanel(new BorderLayout(8, 0));
    statusBar.setBorder(BorderFactory.createEmptyBorder(2, 6, 2, 6));
    status.getAccessibleContext().setAccessibleName("Status");
    statusBar.add(status, BorderLayout.CENTER);
    statusBar.add(dirty, BorderLayout.EAST);
    add(statusBar, BorderLayout.SOUTH);

    createActions();
    diagrams.setWelcomeActions(List.of(registry.get("New model…"), registry.get("Open model…")));
    // The tree's own transfer bindings would copy node text; use the model clipboard instead.
    for (var name : List.of("Cut", "Copy", "Paste")) {
      var stroke = (KeyStroke) registry.get(name).getValue(Action.ACCELERATOR_KEY);
      treePanel.tree().getInputMap(WHEN_FOCUSED).put(stroke, "architect-" + name);
      treePanel.tree().getActionMap().put("architect-" + name, registry.get(name));
    }
    treePanel.tree().addTreeSelectionListener(e -> selectionChanged());
    workspace.addListener(
        new Workspace.Listener() {
          @Override
          public void modelChanged(ModelChange change) {
            ArchitectPanel.this.modelChanged(change);
          }

          @Override
          public void workspaceChanged() {
            ArchitectPanel.this.workspaceChanged();
          }

          @Override
          public void externalChange(SortedSet<String> paths) {
            showExternalChange(paths);
          }
        });
    workspaceChanged();
  }

  /**
   * Restores the saved panel sizes and visibility, or proportional defaults; call once the window
   * is shown. Outer splits are laid out first so the inner ones know their size.
   */
  public void restoreLayout() {
    // A maximized frame gets its size after this panel was laid out; lay out the whole window
    // first so the splits have their final size.
    var window = SwingUtilities.getWindowAncestor(this);
    if (window != null) {
      window.invalidate();
      window.validate();
    }
    for (var dock : List.of(primaryDock, secondaryDock, bottomDock)) {
      dock.restore();
      validate();
    }
  }

  /** The panel docks, for tests: primary (tree), secondary (properties) and bottom (views). */
  List<DockedPanel> docks() {
    return List.of(primaryDock, secondaryDock, bottomDock);
  }

  public ModelActions actions() {
    return actions;
  }

  public ModelTreePanel treePanel() {
    return treePanel;
  }

  public PropertyPanel properties() {
    return properties;
  }

  public ProblemsPanel problems() {
    return problems;
  }

  public UsagesPanel usages() {
    return usages;
  }

  public SearchPanel search() {
    return search;
  }

  public DocumentationPanel documentation() {
    return documentation;
  }

  ModelClipboard clipboard() {
    return clipboard;
  }

  public AgentPanel agents() {
    return agents;
  }

  public AgentAccess agentAccess() {
    return agentAccess;
  }

  public GitActions gitActions() {
    return gitActions;
  }

  public GitPanel git() {
    return gitPanel;
  }

  public ReviewPanel review() {
    return review;
  }

  DiagramTabs diagrams() {
    return diagrams;
  }

  DiagramActions diagramActions() {
    return diagramActions;
  }

  /** A command by its menu name (for example "Save"), for tests and the smoke harness. */
  public Action action(String name) {
    return Objects.requireNonNull(registry.get(name), name);
  }

  public String status() {
    return status.getText();
  }

  public String bannerText() {
    return banner.isVisible() ? bannerText.getText() : "";
  }

  /** Receives the window title whenever the model, its name or its dirty state changes. */
  public void setTitleListener(Consumer<String> listener) {
    titleListener = Objects.requireNonNull(listener);
    updateTitle();
  }

  /** Called by File › Exit after the model was closed. */
  public void setExitHandler(Runnable handler) {
    exitHandler = Objects.requireNonNull(handler);
  }

  /** Closes the model (asking about unsaved changes) and stores layout preferences. */
  public boolean prepareExit() {
    if (!actions.closeModel()) return false;
    for (var dock : docks()) dock.save();
    return true;
  }

  public void setStatus(String text) {
    status.setText(text);
  }

  /** Selects an element or diagram in the tree and shows its properties. */
  public void navigate(UUID id) {
    treePanel.clearFilter();
    if (treePanel.select(id)) treePanel.tree().requestFocusInWindow();
  }

  /** Shows the bottom panel with {@code view}'s tab selected. */
  private void showBottom(Component view) {
    bottomDock.show();
    bottom.setSelectedComponent(view);
  }

  public void showUsages(UUID id) {
    usages.show(workspace.state(), id);
    showBottom(usages);
  }

  // Workspace events.

  private void workspaceChanged() {
    var state = workspace.state();
    var session = state == null ? null : state.sessionId();
    if (!Objects.equals(session, shownSession)) {
      shownSession = session;
      hideBanner();
      diagrams.closeAll();
      diagrams.update(state);
      treePanel.reset(state);
      usages.show(null, null);
      showProblems(state);
      search.show(state);
      var lead = treePanel.selection().isEmpty() ? null : treePanel.selection().getFirst();
      properties.show(state, lead);
      documentation.show(state, lead);
      gitPanel.show(state);
      review.show(state);
    }
    if (workspace.isOpen() && workspace.session().status() == ModelSession.Status.RECOVERY_REQUIRED)
      showBanner(
          "A save failed. Editing is blocked until the interrupted save is recovered.",
          button("Recover", actions::recover),
          button("Save a copy…", actions::saveCopy));
    refresh();
  }

  private void modelChanged(ModelChange change) {
    var state = change.state();
    if (change.kind() != ModelChange.Kind.SAVED) {
      // Structure events temporarily clear selection. Keep the form until restoration finishes.
      refreshingTree = true;
      try {
        treePanel.update(state, change.delta());
      } finally {
        refreshingTree = false;
      }
      showProblems(state);
      if (usages.subject() != null) usages.show(state, usages.subject());
      search.show(state);
      diagrams.update(state);
      review.show(state);
    }
    if (change.kind() == ModelChange.Kind.SAVED || change.kind() == ModelChange.Kind.RELOAD)
      gitPanel.show(state);
    else gitPanel.follow(state);
    if (change.kind() == ModelChange.Kind.RELOAD) hideBanner();
    var lead = treePanel.selection();
    properties.show(state, lead.isEmpty() ? null : lead.getFirst());
    documentation.show(state, lead.isEmpty() ? null : lead.getFirst());
    refresh();
  }

  /** Validation findings of {@code state} with the open model's storage diagnostics. */
  private void showProblems(ModelState state) {
    problems.show(
        state,
        state == null || !workspace.isOpen()
            ? List.of()
            : workspace.session().storageDiagnostics());
  }

  /** The single element selected in the tree, or null (a diagram or several items). */
  private UUID selectedElement() {
    var selection = treePanel.selection();
    return selection.size() == 1 && !selection.getFirst().diagram()
        ? selection.getFirst().id()
        : null;
  }

  private void showExternalChange(SortedSet<String> paths) {
    gitPanel.refresh();
    var status = gitPanel.status();
    if (status != null && !status.unmerged().isEmpty() && status.state().inputs() != null) {
      showBanner(
          status.state().operation().label()
              + " stopped with conflicts in "
              + status.unmerged().size()
              + " file(s). Resolve them by element; your edits stay in memory until then.",
          button("Resolve conflicts…", gitActions::resolveOpenModel),
          button("Dismiss", this::hideBanner));
      return;
    }
    showBanner(
        paths.size()
            + " model file(s) changed on disk (for example by Git). Reload to merge them with your"
            + " edits.",
        button("Reload", actions::reload),
        button("Dismiss", this::hideBanner));
  }

  private JButton button(String text, Runnable action) {
    var b = new JButton(text);
    b.addActionListener(e -> action.run());
    return b;
  }

  private void showBanner(String text, JButton... buttons) {
    bannerText.setText(text);
    bannerButtons.removeAll();
    for (var b : buttons) bannerButtons.add(b);
    banner.setVisible(true);
    banner.revalidate();
    banner.repaint();
  }

  private void hideBanner() {
    banner.setVisible(false);
  }

  private void selectionChanged() {
    if (refreshingTree) return;
    var selection = treePanel.selection();
    properties.show(workspace.state(), selection.isEmpty() ? null : selection.getFirst());
    documentation.show(workspace.state(), selection.isEmpty() ? null : selection.getFirst());
    if (!syncingSelection)
      activeCanvas()
          .ifPresent(
              c ->
                  c.showElements(
                      selection.stream().filter(r -> !r.diagram()).map(TreeRef::id).toList()));
    refresh();
  }

  // Diagrams.

  /** Opens a diagram in a tab (or selects its tab) and focuses its canvas. */
  public DiagramEditor openDiagram(UUID diagramId) {
    var editor = diagrams.open(diagramId);
    editor.canvas().requestFocusInWindow();
    setStatus("Opened diagram '" + editor.canvas().scene().diagram().name() + "'");
    refresh();
    return editor;
  }

  /**
   * Opens the workflow of an activity, or of the activity a call behavior action calls: its first
   * activity diagram (by name), unless that is {@code fromDiagram}. False when {@code elementId} is
   * neither, it calls nothing, or the activity has no other activity diagram.
   */
  boolean openWorkflow(UUID elementId, UUID fromDiagram) {
    var snapshot = workspace.state().snapshot();
    var activity =
        switch (snapshot.elements().get(elementId)) {
          case CallBehaviorAction call -> call.behaviorId();
          case UmlActivity a -> a.id();
          case null, default -> null;
        };
    if (activity == null) return false;
    var diagram =
        snapshot.diagrams().values().stream()
            .filter(d -> d.kind() == DiagramKind.ACTIVITY_DIAGRAM && activity.equals(d.ownerId()))
            .min(Comparator.comparing(Diagram::name).thenComparing(Diagram::id))
            .filter(d -> !d.id().equals(fromDiagram));
    diagram.ifPresent(d -> openDiagram(d.id()));
    return diagram.isPresent();
  }

  /** The canvas of the selected diagram tab. */
  public Optional<DiagramCanvas> activeCanvas() {
    return diagrams.active().map(DiagramEditor::canvas);
  }

  private void attach(DiagramEditor editor) {
    var c = editor.canvas();
    int cmd = shortcut();
    ModelTreePanel.bind(c, KeyEvent.VK_C, cmd, "architect-copy", () -> copyFromDiagram(c, false));
    ModelTreePanel.bind(c, KeyEvent.VK_X, cmd, "architect-cut", () -> copyFromDiagram(c, true));
    ModelTreePanel.bind(c, KeyEvent.VK_V, cmd, "architect-paste", () -> pasteOnDiagram(c));
    ModelTreePanel.bind(
        c,
        KeyEvent.VK_V,
        cmd | InputEvent.ALT_DOWN_MASK,
        "architect-paste-views",
        () -> pasteViews(c));
    editor
        .canvas()
        .addListener(
            new DiagramCanvas.Listener() {
              @Override
              public void selectionChanged(DiagramCanvas canvas) {
                canvasSelectionChanged(canvas);
              }

              @Override
              public void activated(DiagramCanvas canvas, UUID elementId) {
                if (openWorkflow(elementId, canvas.diagramId())) return;
                treePanel.clearFilter();
                treePanel.select(elementId);
                focusProperties();
              }

              @Override
              public void rename(DiagramCanvas canvas, UUID elementId) {
                renameFromDiagram(elementId);
              }

              @Override
              public void contextMenu(DiagramCanvas canvas, int x, int y) {
                diagramMenu(canvas).show(canvas, x, y);
              }
            });
  }

  private void diagramTabChanged() {
    activeCanvas()
        .ifPresent(
            canvas -> {
              if (canvas.selection().isEmpty()) {
                treePanel.clearFilter();
                treePanel.select(canvas.diagramId());
              } else canvasSelectionChanged(canvas);
            });
    refresh();
  }

  private void canvasSelectionChanged(DiagramCanvas canvas) {
    var elements = canvas.selectedElements();
    if (!elements.isEmpty()) {
      syncingSelection = true;
      try {
        treePanel.clearFilter();
        treePanel.select(elements.getFirst());
      } finally {
        syncingSelection = false;
      }
    }
    refresh();
  }

  // Clipboard.

  /** The canvas that has keyboard focus, if any: clipboard commands then act on the diagram. */
  private Optional<DiagramCanvas> focusedCanvas() {
    var owner = KeyboardFocusManager.getCurrentKeyboardFocusManager().getFocusOwner();
    return owner instanceof DiagramCanvas c ? Optional.of(c) : Optional.empty();
  }

  private void copy(boolean cut) {
    var canvas = focusedCanvas();
    if (canvas.isPresent()) {
      copyFromDiagram(canvas.get(), cut);
      return;
    }
    var ids = treePanel.selection().stream().filter(r -> !r.diagram()).map(TreeRef::id).toList();
    clipboard.copy(ids, Map.of(), cut);
    refresh();
  }

  private void copyFromDiagram(DiagramCanvas canvas, boolean cut) {
    var layout = new HashMap<UUID, Rect>();
    for (var id : canvas.selection())
      canvas.scene().node(id).ifPresent(n -> layout.putIfAbsent(n.elementId(), n.bounds()));
    clipboard.copy(canvas.selectedElements(), layout, cut);
    refresh();
  }

  private void paste() {
    var canvas = focusedCanvas();
    if (canvas.isPresent()) {
      pasteOnDiagram(canvas.get());
      return;
    }
    var selection = treePanel.selection();
    UUID target =
        selection.size() == 1 && !selection.getFirst().diagram()
            ? selection.getFirst().id()
            : workspace.state() == null ? null : workspace.state().snapshot().modelId();
    clipboard.paste(target);
    refresh();
  }

  private void pasteOnDiagram(DiagramCanvas canvas) {
    var views = clipboard.pasteOnDiagram(canvas.diagramId(), canvas.visibleOrigin());
    if (!views.isEmpty()) canvas.select(views);
    canvas.requestFocusInWindow();
    refresh();
  }

  private void pasteViews(DiagramCanvas canvas) {
    var ids = clipboard.contents();
    if (ids.isEmpty()) return;
    canvas.dropElements(ids, canvas.visibleOrigin());
    canvas.requestFocusInWindow();
  }

  private void renameFromDiagram(UUID elementId) {
    var state = workspace.state();
    var current = state == null ? null : Labels.name(state, elementId);
    if (current == null) return;
    var name = actions.dialogs().askText("Rename", "New name:", current);
    if (name != null && !name.equals(current)) actions.rename(elementId, name);
  }

  /** The context menu of a diagram canvas for its current selection. */
  public JPopupMenu diagramMenu(DiagramCanvas canvas) {
    var menu = new JPopupMenu();
    var selection = canvas.selection();
    boolean editable =
        workspace.isOpen() && workspace.session().status() == ModelSession.Status.OPEN;
    if (!editable) {
      menu.add(disabled("No editable model"));
      return menu;
    }
    if (selection.isEmpty()) {
      menu.add(newOnDiagramMenu(canvas));
      menu.addSeparator();
    }
    var single = selection.size() == 1 ? selection.getFirst() : null;
    if (single != null && canvas.scene().node(single).isPresent()) {
      var connect = connectMenu(canvas, single);
      if (connect.getItemCount() > 0) menu.add(connect);
      if (canvas.scene().node(single).get().kind() == ElementKind.COMPONENT) {
        var port = new JMenuItem("New port…", Labels.icon(ElementKind.PORT));
        port.setMnemonic('P');
        port.addActionListener(
            e -> {
              var node = diagramActions.createPort(canvas.diagramId(), single, null);
              if (node != null) canvas.select(List.of(node));
              canvas.requestFocusInWindow();
            });
        menu.add(port);
      }
      var contents = contentsMenu(canvas, single);
      if (contents.getItemCount() > 0) menu.add(contents);
      var nested = canvas.scene().nested(single);
      if (!nested.isEmpty()) {
        var hide = new JMenuItem("Hide contents");
        hide.setMnemonic('H');
        hide.addActionListener(
            e -> {
              diagramActions.removeFromDiagram(nested);
              canvas.requestFocusInWindow();
            });
        menu.add(hide);
      }
    }
    for (var name : List.of("Remove from diagram", "Delete from model…"))
      menu.add(registry.get(name));
    menu.addSeparator();
    var copyItem = new JMenuItem("Copy");
    copyItem.addActionListener(e -> copyFromDiagram(canvas, false));
    copyItem.setEnabled(!canvas.selectedElements().isEmpty());
    menu.add(copyItem);
    var pasteItem = new JMenuItem("Paste");
    pasteItem.addActionListener(e -> pasteOnDiagram(canvas));
    pasteItem.setEnabled(!clipboard.isEmpty());
    menu.add(pasteItem);
    var viewsItem = new JMenuItem("Paste as views");
    viewsItem.addActionListener(e -> pasteViews(canvas));
    viewsItem.setEnabled(!clipboard.isEmpty() && !clipboard.isCut());
    menu.add(viewsItem);
    menu.addSeparator();
    menu.add(alignMenu());
    menu.add(styleMenu(canvas));
    menu.add(registry.get("Straighten connector"));
    menu.addSeparator();
    menu.add(registry.get("Select all in diagram"));
    if (single != null) {
      var rename = new JMenuItem("Rename…");
      rename.addActionListener(
          e -> canvas.selectedElements().stream().findFirst().ifPresent(this::renameFromDiagram));
      rename.setEnabled(
          canvas.selectedElements().size() == 1
              && Labels.name(workspace.state(), canvas.selectedElements().getFirst()) != null);
      menu.add(rename);
      var show = new JMenuItem("Show in tree");
      show.addActionListener(
          e -> canvas.selectedElements().stream().findFirst().ifPresent(this::navigate));
      menu.add(show);
    }
    return menu;
  }

  private JMenu newOnDiagramMenu(DiagramCanvas canvas) {
    var menu = new JMenu("New on diagram");
    menu.setMnemonic('N');
    var diagram = canvas.scene().diagram();
    if (diagram == null) return menu;
    for (var tool : DiagramTool.palette(diagram.kind()))
      // Ports are created on a selected component ("New port…").
      if (tool.createsNode() && tool != DiagramTool.PORT) {
        var item = new JMenuItem(tool.label + "…", Labels.icon(tool.kind));
        item.addActionListener(
            e -> {
              var state = workspace.state();
              var occupied = canvas.scene().nodes().stream().map(n -> n.bounds()).toList();
              var size = new Rect(0, 0, 120, 70);
              var at = Arrange.freePosition(canvas.visibleOrigin(), size, occupied);
              if (state != null) {
                var node =
                    diagramActions.createElement(
                        canvas.diagramId(), tool.kind, tool.nodeProperties(), at);
                if (node != null) canvas.select(List.of(node));
                canvas.requestFocusInWindow();
              }
            });
        menu.add(item);
      }
    return menu;
  }

  /**
   * "Show contents ›": the elements the selected shape's element contains that the diagram does not
   * show yet, all at once or one by one; each is drawn inside the shape.
   */
  private JMenu contentsMenu(DiagramCanvas canvas, UUID node) {
    var menu = new JMenu("Show contents");
    menu.setMnemonic('S');
    var hidden = diagramActions.hiddenContents(canvas.scene(), node);
    if (hidden.isEmpty()) return menu;
    if (hidden.size() > 1) {
      var all = new JMenuItem("All (" + hidden.size() + ")");
      all.addActionListener(e -> showContents(canvas, node, hidden));
      menu.add(all);
      menu.addSeparator();
    }
    for (var element : hidden) {
      var item =
          new JMenuItem(Labels.summary(workspace.state(), element), Labels.icon(element.kind()));
      item.addActionListener(e -> showContents(canvas, node, List.of(element)));
      menu.add(item);
    }
    return menu;
  }

  private void showContents(DiagramCanvas canvas, UUID node, List<Element> elements) {
    var views =
        diagramActions.showContents(
            canvas.diagramId(), node, elements.stream().map(Element::id).toList());
    if (!views.isEmpty()) canvas.select(views);
    canvas.requestFocusInWindow();
  }

  /** "Connect to ›": relationship kinds from the selected shape to another shape on the diagram. */
  private JMenu connectMenu(DiagramCanvas canvas, UUID sourceNode) {
    var menu = new JMenu("Connect to");
    menu.setMnemonic('C');
    var diagram = canvas.scene().diagram();
    if (diagram == null) return menu;
    for (var tool : DiagramTool.palette(diagram.kind()))
      if (tool.createsEdge()) {
        var item = new JMenuItem(tool.label + "…");
        item.addActionListener(e -> connectByKeyboard(canvas, sourceNode, tool));
        menu.add(item);
      }
    return menu;
  }

  private void connectByKeyboard(DiagramCanvas canvas, UUID sourceNode, DiagramTool tool) {
    var choices = new ArrayList<Dialogs.Choice>();
    for (var node : canvas.scene().nodes())
      if (node.kind() != null)
        choices.add(
            new Dialogs.Choice(
                node.id(),
                node.content().name(),
                Labels.kind(node.kind()),
                Labels.icon(node.kind())));
    choices.sort(
        Comparator.comparing((Dialogs.Choice c) -> c.label().toLowerCase(Locale.ROOT))
            .thenComparing(Dialogs.Choice::id));
    var target =
        actions
            .dialogs()
            .pick(tool.label + " from '" + canvas.describe(sourceNode) + "' to…", choices);
    if (target == null) return;
    var edge = diagramActions.connect(canvas.diagramId(), tool, sourceNode, target);
    if (edge != null) canvas.select(List.of(edge));
    canvas.requestFocusInWindow();
  }

  private JMenu alignMenu() {
    var menu = new JMenu("Align");
    menu.setMnemonic('L');
    for (var alignment : Arrange.Alignment.values()) menu.add(registry.get(alignName(alignment)));
    return menu;
  }

  private static String alignName(Arrange.Alignment alignment) {
    return switch (alignment) {
      case LEFT -> "Align left";
      case CENTER -> "Align centers";
      case RIGHT -> "Align right";
      case TOP -> "Align top";
      case MIDDLE -> "Align middles";
      case BOTTOM -> "Align bottom";
    };
  }

  /** Theme-independent fill and line colors for the selected views, and a reset. */
  private JMenu styleMenu(DiagramCanvas canvas) {
    var menu = new JMenu("Style");
    menu.setMnemonic('Y');
    var selection = canvas.selection();
    var scene = canvas.scene();
    var nodes = selection.stream().filter(id -> scene.node(id).isPresent()).toList();
    for (var fill :
        List.of(
            Map.entry("Blue fill", "#dbeafe"),
            Map.entry("Green fill", "#dcfce7"),
            Map.entry("Grey fill", "#f1f5f9"),
            Map.entry("Red fill", "#fee2e2"),
            Map.entry("Yellow fill", "#fff4cc"))) {
      var item = new JMenuItem(fill.getKey());
      item.addActionListener(e -> restyle(scene, nodes, fill.getValue(), null, "Set fill color"));
      item.setEnabled(!nodes.isEmpty());
      menu.add(item);
    }
    menu.addSeparator();
    for (var line :
        List.of(
            Map.entry("Blue lines", "#1d4ed8"),
            Map.entry("Grey lines", "#64748b"),
            Map.entry("Red lines", "#b91c1c"))) {
      var item = new JMenuItem(line.getKey());
      item.addActionListener(
          e -> restyle(scene, selection, null, line.getValue(), "Set line color"));
      item.setEnabled(!selection.isEmpty());
      menu.add(item);
    }
    menu.addSeparator();
    var reset = new JMenuItem("Default style");
    reset.addActionListener(e -> diagramActions.style(selection, Style.DEFAULT));
    reset.setEnabled(!selection.isEmpty());
    menu.add(reset);
    return menu;
  }

  /** Sets a fill or line color on each view, keeping its other style values; one undo step. */
  private void restyle(
      DiagramScene scene, List<UUID> views, String fill, String line, String label) {
    var commands = new ArrayList<Command>();
    for (var id : views) {
      var style =
          scene
              .node(id)
              .map(DiagramScene.NodeShape::style)
              .or(() -> scene.edge(id).map(DiagramScene.EdgeShape::style))
              .orElse(Style.DEFAULT);
      commands.add(
          new SetStyle(
              id,
              new Style(
                  fill == null ? style.fillColor() : fill,
                  line == null ? style.lineColor() : line,
                  style.textColor())));
    }
    if (!commands.isEmpty()) diagramActions.run("Cannot set style", label, commands);
  }

  private void addSelectionToDiagram() {
    var canvas = activeCanvas().orElse(null);
    if (canvas == null) return;
    var ids = treePanel.selection().stream().filter(r -> !r.diagram()).map(TreeRef::id).toList();
    if (ids.isEmpty()) return;
    canvas.dropElements(ids, canvas.visibleOrigin());
  }

  // Actions.

  private int shortcut() {
    if (GraphicsEnvironment.isHeadless()) return InputEvent.CTRL_DOWN_MASK;
    return Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx();
  }

  private Action define(String name, int mnemonic, KeyStroke key, Runnable run) {
    var action =
        new AbstractAction(name) {
          @Override
          public void actionPerformed(ActionEvent e) {
            run.run();
          }
        };
    if (mnemonic != 0) action.putValue(Action.MNEMONIC_KEY, mnemonic);
    if (key != null) action.putValue(Action.ACCELERATOR_KEY, key);
    registry.put(name, action);
    return action;
  }

  private void dock(DockedPanel dock, int mnemonic, KeyStroke key) {
    var action = dock.toggleAction();
    action.putValue(Action.MNEMONIC_KEY, mnemonic);
    action.putValue(Action.ACCELERATOR_KEY, key);
    registry.put((String) action.getValue(Action.NAME), action);
  }

  private static KeyStroke key(int code, int modifiers) {
    return KeyStroke.getKeyStroke(code, modifiers);
  }

  private void createActions() {
    int cmd = shortcut();
    int shift = InputEvent.SHIFT_DOWN_MASK;
    define("New model…", KeyEvent.VK_N, key(KeyEvent.VK_N, cmd | shift), actions::newModel);
    define("Open model…", KeyEvent.VK_O, key(KeyEvent.VK_O, cmd), actions::openModel);
    define("New profile model…", KeyEvent.VK_P, null, actions::newProfileModel);
    define("Preview profile folder…", KeyEvent.VK_V, null, actions::previewProfile);
    define("Save", KeyEvent.VK_S, key(KeyEvent.VK_S, cmd), actions::save);
    define("Save a copy…", KeyEvent.VK_A, null, actions::saveCopy);
    define("Import XMI…", KeyEvent.VK_I, null, () -> actions.importXmi(importTarget()));
    define("Export model as XMI…", KeyEvent.VK_M, null, actions::exportXmi);
    define("Reload from disk", KeyEvent.VK_R, key(KeyEvent.VK_R, cmd | shift), actions::reload);
    define("Close model", KeyEvent.VK_C, key(KeyEvent.VK_W, cmd), actions::closeModel);
    define(
        "Exit",
        KeyEvent.VK_X,
        key(KeyEvent.VK_Q, cmd),
        () -> {
          if (prepareExit()) exitHandler.run();
        });
    define("Undo", KeyEvent.VK_U, key(KeyEvent.VK_Z, cmd), actions::undo);
    define("Redo", KeyEvent.VK_R, key(KeyEvent.VK_Z, cmd | shift), actions::redo);
    define("Rename", KeyEvent.VK_N, key(KeyEvent.VK_F2, 0), treePanel::startRename);
    define(
        "Delete…",
        KeyEvent.VK_D,
        key(KeyEvent.VK_DELETE, 0),
        () -> actions.delete(treePanel.selection()));
    define(
        "Duplicate",
        KeyEvent.VK_P,
        key(KeyEvent.VK_D, cmd),
        () -> single().ifPresent(actions::duplicate));
    define("Cut", KeyEvent.VK_T, key(KeyEvent.VK_X, cmd), () -> copy(true));
    define("Copy", KeyEvent.VK_C, key(KeyEvent.VK_C, cmd), () -> copy(false));
    define("Paste", KeyEvent.VK_P, key(KeyEvent.VK_V, cmd), this::paste);
    define(
        "Paste as views",
        KeyEvent.VK_W,
        key(KeyEvent.VK_V, cmd | InputEvent.ALT_DOWN_MASK),
        () -> activeCanvas().ifPresent(this::pasteViews));
    define(
        "Find…",
        KeyEvent.VK_F,
        key(KeyEvent.VK_F, cmd | shift),
        () -> {
          showBottom(search);
          search.start();
        });
    define(
        "Move to…",
        KeyEvent.VK_M,
        key(KeyEvent.VK_M, cmd),
        () -> actions.moveTo(treePanel.selection()));
    define(
        "Move up",
        KeyEvent.VK_U,
        key(KeyEvent.VK_UP, InputEvent.ALT_DOWN_MASK),
        () -> single().ifPresent(r -> actions.reorder(r, true)));
    define(
        "Move down",
        KeyEvent.VK_W,
        key(KeyEvent.VK_DOWN, InputEvent.ALT_DOWN_MASK),
        () -> single().ifPresent(r -> actions.reorder(r, false)));
    define(
        "Find usages",
        KeyEvent.VK_F,
        key(KeyEvent.VK_F7, InputEvent.ALT_DOWN_MASK),
        () -> single().filter(r -> !r.diagram()).ifPresent(r -> showUsages(r.id())));
    define(
        "Validate",
        KeyEvent.VK_V,
        key(KeyEvent.VK_V, cmd | shift),
        () -> {
          actions.validate();
          showProblems(workspace.state());
          showBottom(problems);
        });
    define(
        "Filter tree",
        KeyEvent.VK_F,
        key(KeyEvent.VK_F, cmd),
        () -> {
          primaryDock.show();
          treePanel.filterField().requestFocusInWindow();
        });
    define(
        "Containment tree",
        KeyEvent.VK_T,
        key(KeyEvent.VK_1, InputEvent.ALT_DOWN_MASK),
        () -> {
          primaryDock.show();
          treePanel.tree().requestFocusInWindow();
        });
    define(
        "Properties",
        KeyEvent.VK_P,
        key(KeyEvent.VK_2, InputEvent.ALT_DOWN_MASK),
        this::focusProperties);
    define(
        "Problems",
        KeyEvent.VK_R,
        key(KeyEvent.VK_3, InputEvent.ALT_DOWN_MASK),
        () -> {
          showBottom(problems);
          problems.table().requestFocusInWindow();
        });
    define(
        "Usages",
        KeyEvent.VK_S,
        key(KeyEvent.VK_4, InputEvent.ALT_DOWN_MASK),
        () -> {
          showBottom(usages);
          usages.usageList().requestFocusInWindow();
        });
    define(
        "Documentation",
        KeyEvent.VK_O,
        key(KeyEvent.VK_7, InputEvent.ALT_DOWN_MASK),
        () -> {
          showBottom(documentation);
          documentation.area().requestFocusInWindow();
        });
    define(
        "Search",
        KeyEvent.VK_E,
        key(KeyEvent.VK_8, InputEvent.ALT_DOWN_MASK),
        () -> {
          showBottom(search);
          search.queryField().requestFocusInWindow();
        });
    define(
        "Agents",
        KeyEvent.VK_G,
        key(KeyEvent.VK_5, InputEvent.ALT_DOWN_MASK),
        () -> {
          showBottom(agents);
          agents.clientsTable().requestFocusInWindow();
        });
    define(
        "Agent access…",
        KeyEvent.VK_A,
        null,
        () -> {
          showBottom(agents);
          if (!agentAccess.isEnabled()) agents.toggle();
          agents.clientsTable().requestFocusInWindow();
        });
    define(
        "Git",
        KeyEvent.VK_I,
        key(KeyEvent.VK_9, InputEvent.ALT_DOWN_MASK),
        () -> {
          gitPanel.refresh();
          showBottom(gitPanel);
          gitPanel.table().requestFocusInWindow();
        });
    define(
        "Review changes",
        KeyEvent.VK_W,
        key(KeyEvent.VK_0, InputEvent.ALT_DOWN_MASK),
        () -> {
          review.compare();
          showBottom(review);
          review.table().requestFocusInWindow();
        });
    define(
        "Stage model changes",
        KeyEvent.VK_S,
        null,
        () -> {
          gitActions.stageModelChanges();
          gitPanel.refresh();
        });
    define(
        "Commit…",
        KeyEvent.VK_C,
        null,
        () -> {
          gitActions.commit();
          gitPanel.refresh();
        });
    define("Resolve Git conflicts…", KeyEvent.VK_R, null, this::resolveConflicts);
    define("Open diagram", KeyEvent.VK_O, null, treePanel::openSelected);
    define(
        "Add to diagram",
        KeyEvent.VK_A,
        key(KeyEvent.VK_A, cmd | shift),
        this::addSelectionToDiagram);
    define(
        "Remove from diagram",
        KeyEvent.VK_R,
        null,
        () -> activeCanvas().ifPresent(DiagramCanvas::removeSelection));
    define(
        "Delete from model…",
        KeyEvent.VK_D,
        null,
        () -> activeCanvas().ifPresent(DiagramCanvas::deleteSelection));
    define(
        "Select all in diagram",
        KeyEvent.VK_S,
        null,
        () -> activeCanvas().ifPresent(DiagramCanvas::selectAll));
    for (var alignment : Arrange.Alignment.values())
      define(
          alignName(alignment),
          0,
          null,
          () ->
              activeCanvas()
                  .ifPresent(c -> diagramActions.align(c.scene(), c.selection(), alignment)));
    define(
        "Straighten connector",
        KeyEvent.VK_T,
        null,
        () ->
            activeCanvas()
                .ifPresent(
                    c -> {
                      var commands = new ArrayList<Command>();
                      for (var id : c.selection())
                        c.scene()
                            .edge(id)
                            .filter(e -> !e.bends().isEmpty())
                            .ifPresent(e -> commands.add(new SetRoute(e.id(), List.of())));
                      if (!commands.isEmpty())
                        diagramActions.run(
                            "Cannot change the route", "Straighten connector", commands);
                    }));
    define(
        "Zoom in",
        KeyEvent.VK_I,
        key(KeyEvent.VK_EQUALS, cmd),
        () -> diagrams.active().ifPresent(e -> e.zoomBy(1.25)));
    define(
        "Zoom out",
        KeyEvent.VK_U,
        key(KeyEvent.VK_MINUS, cmd),
        () -> diagrams.active().ifPresent(e -> e.zoomBy(1 / 1.25)));
    define(
        "Actual size",
        KeyEvent.VK_Z,
        key(KeyEvent.VK_0, cmd),
        () -> diagrams.active().ifPresent(e -> e.setZoom(1)));
    define(
        "Export as SVG…",
        KeyEvent.VK_V,
        null,
        () -> activeCanvas().ifPresent(c -> diagramActions.exportSvg(c.scene())));
    define(
        "Export as PNG…",
        KeyEvent.VK_P,
        null,
        () -> activeCanvas().ifPresent(c -> diagramActions.exportPng(c.scene(), c.getFont())));
    define(
        "Close diagram",
        KeyEvent.VK_C,
        key(KeyEvent.VK_F4, cmd),
        () -> diagrams.active().ifPresent(e -> diagrams.close(e.diagramId())));
    define(
        "Diagram editor",
        KeyEvent.VK_D,
        key(KeyEvent.VK_6, InputEvent.ALT_DOWN_MASK),
        () -> activeCanvas().ifPresent(DiagramCanvas::requestFocusInWindow));
    dock(primaryDock, KeyEvent.VK_A, key(KeyEvent.VK_B, cmd));
    dock(secondaryDock, KeyEvent.VK_C, key(KeyEvent.VK_B, cmd | InputEvent.ALT_DOWN_MASK));
    dock(bottomDock, KeyEvent.VK_B, key(KeyEvent.VK_J, cmd));
    snapItem.setMnemonic(KeyEvent.VK_G);
    snapItem.addActionListener(e -> diagrams.setSnapToGrid(snapItem.isSelected()));
    // Ctrl+Plus on keyboards with a separate plus key, and the keypad.
    getInputMap(WHEN_IN_FOCUSED_WINDOW).put(key(KeyEvent.VK_ADD, cmd), "Zoom in");
    getInputMap(WHEN_IN_FOCUSED_WINDOW).put(key(KeyEvent.VK_SUBTRACT, cmd), "Zoom out");
    getActionMap().put("Zoom in", registry.get("Zoom in"));
    getActionMap().put("Zoom out", registry.get("Zoom out"));
    // Ctrl+Y also redoes, as on Windows.
    getInputMap(WHEN_IN_FOCUSED_WINDOW).put(key(KeyEvent.VK_Y, cmd), "Redo");
    getActionMap().put("Redo", registry.get("Redo"));
  }

  /** Resolves the open model's conflicts, or asks for the conflicted model folder. */
  private void resolveConflicts() {
    if (workspace.isOpen()) {
      gitActions.resolveOpenModel();
      return;
    }
    var dir = actions.dialogs().chooseDirectory("Model folder with Git conflicts", "Resolve");
    if (dir == null) return;
    var resolved = gitActions.resolve(dir);
    if (resolved != null && actions.openPath(dir)) setStatus(resolved);
  }

  private void focusProperties() {
    secondaryDock.show();
    var focus = properties;
    var traversal = focus.getFocusTraversalPolicy();
    Component first = traversal == null ? null : traversal.getFirstComponent(focus);
    if (first == null)
      first =
          KeyboardFocusManager.getCurrentKeyboardFocusManager()
              .getDefaultFocusTraversalPolicy()
              .getFirstComponent(focus);
    if (first != null) first.requestFocusInWindow();
  }

  private Optional<TreeRef> single() {
    var selection = treePanel.selection();
    return selection.size() == 1 ? Optional.of(selection.getFirst()) : Optional.empty();
  }

  /** Updates enabled states, undo/redo labels, the dirty indicator and the title. */
  private void refresh() {
    boolean open = workspace.isOpen();
    var session = workspace.current().orElse(null);
    boolean editable = open && session.status() == ModelSession.Status.OPEN;
    var selection = treePanel.selection();
    var state = workspace.state();
    boolean anyNonRoot =
        !selection.isEmpty()
            && selection.stream()
                .noneMatch(r -> state != null && r.id().equals(state.snapshot().modelId()));
    boolean one = selection.size() == 1;
    for (var name :
        List.of(
            "Save",
            "Save a copy…",
            "Export model as XMI…",
            "Reload from disk",
            "Close model",
            "Validate",
            "Filter tree",
            "Find…",
            "Agent access…",
            "Git",
            "Review changes",
            "Stage model changes",
            "Commit…")) registry.get(name).setEnabled(open);
    boolean focusedDiagram = focusedCanvas().isPresent();
    boolean canCopy =
        open
            && (focusedDiagram
                ? !focusedCanvas().get().selectedElements().isEmpty()
                : selection.stream().anyMatch(r -> !r.diagram()) && anyNonRoot);
    registry.get("Copy").setEnabled(canCopy);
    registry.get("Cut").setEnabled(editable && canCopy);
    registry.get("Paste").setEnabled(editable && !clipboard.isEmpty());
    registry.get("Import XMI…").setEnabled(editable);
    registry.get("Undo").setEnabled(editable && session.canUndo());
    registry.get("Redo").setEnabled(editable && session.canRedo());
    registry
        .get("Undo")
        .putValue(
            Action.NAME,
            editable && session.canUndo()
                ? "Undo " + session.nextUndo().orElseThrow().label()
                : "Undo");
    registry
        .get("Redo")
        .putValue(
            Action.NAME,
            editable && session.canRedo()
                ? "Redo " + session.nextRedo().orElseThrow().label()
                : "Redo");
    registry
        .get("Rename")
        .setEnabled(
            editable
                && one
                && state != null
                && Labels.name(state, selection.getFirst().id()) != null);
    registry.get("Delete…").setEnabled(editable && anyNonRoot);
    registry.get("Duplicate").setEnabled(editable && one && anyNonRoot);
    registry.get("Move to…").setEnabled(editable && anyNonRoot);
    boolean ordered =
        editable
            && one
            && !selection.getFirst().diagram()
            && state.snapshot().elements().get(selection.getFirst().id())
                instanceof Element.Ordered;
    registry.get("Move up").setEnabled(ordered);
    registry.get("Move down").setEnabled(ordered);
    registry.get("Find usages").setEnabled(open && one && !selection.getFirst().diagram());
    var canvas = activeCanvas().orElse(null);
    boolean diagramOpen = open && canvas != null;
    var shown = canvas == null ? List.<UUID>of() : canvas.selection();
    registry
        .get("Open diagram")
        .setEnabled(
            open && one && treePanel.model().diagramToOpen(selection.getFirst()).isPresent());
    registry
        .get("Add to diagram")
        .setEnabled(
            editable
                && diagramOpen
                && selection.stream().anyMatch(r -> !r.diagram())
                && anyNonRoot);
    registry.get("Remove from diagram").setEnabled(editable && !shown.isEmpty());
    registry
        .get("Paste as views")
        .setEnabled(editable && diagramOpen && !clipboard.isEmpty() && !clipboard.isCut());
    registry.get("Delete from model…").setEnabled(editable && !shown.isEmpty());
    registry.get("Select all in diagram").setEnabled(diagramOpen);
    for (var alignment : Arrange.Alignment.values())
      registry
          .get(alignName(alignment))
          .setEnabled(
              editable
                  && shown.stream().filter(id -> canvas.scene().node(id).isPresent()).count() > 1);
    registry
        .get("Straighten connector")
        .setEnabled(
            editable
                && shown.stream()
                    .anyMatch(
                        id ->
                            canvas.scene().edge(id).filter(e -> !e.bends().isEmpty()).isPresent()));
    for (var name :
        List.of(
            "Zoom in",
            "Zoom out",
            "Actual size",
            "Export as SVG…",
            "Export as PNG…",
            "Close diagram",
            "Diagram editor")) registry.get(name).setEnabled(diagramOpen);
    elementMenu.setEnabled(editable);
    dirty.setText(!open ? " " : session.isDirty() ? "● Unsaved changes" : "Saved");
    dirty.getAccessibleContext().setAccessibleName(dirty.getText());
    updateTitle();
  }

  private void updateTitle() {
    if (!workspace.isOpen()) {
      titleListener.accept("Architect");
      return;
    }
    var session = workspace.session();
    titleListener.accept(
        (session.isDirty() ? "*" : "")
            + actions.modelName()
            + " — "
            + session.root()
            + " — Architect");
  }

  /**
   * Where an XMI import goes: the package selected in the tree (or the model root when that is
   * selected), else the model root.
   */
  private UUID importTarget() {
    var state = workspace.state();
    var selection = treePanel.selection();
    if (selection.size() == 1 && !selection.getFirst().diagram()) {
      var selected = state.snapshot().element(selection.getFirst().id());
      if (selected.isPresent() && UmlRules.CONTAINERS.contains(selected.get().kind()))
        return selected.get().id();
    }
    return state.snapshot().modelId();
  }

  /** The window menu bar; menus are populated from the shared actions. */
  public JMenuBar menuBar() {
    var bar = new JMenuBar();
    var file = new JMenu("File");
    file.setMnemonic('F');
    file.add(registry.get("New model…"));
    file.add(registry.get("Open model…"));
    file.add(registry.get("New profile model…"));
    file.add(registry.get("Preview profile folder…"));
    recentMenu.setMnemonic('E');
    file.add(recentMenu);
    file.addMenuListener(
        new MenuListener() {
          @Override
          public void menuSelected(MenuEvent e) {
            fillRecent();
          }

          @Override
          public void menuDeselected(MenuEvent e) {}

          @Override
          public void menuCanceled(MenuEvent e) {}
        });
    fillRecent();
    file.addSeparator();
    file.add(registry.get("Save"));
    file.add(registry.get("Save a copy…"));
    file.add(registry.get("Reload from disk"));
    file.addSeparator();
    file.add(registry.get("Import XMI…"));
    file.add(registry.get("Export model as XMI…"));
    file.addSeparator();
    file.add(registry.get("Close model"));
    file.add(registry.get("Exit"));
    bar.add(file);

    var edit = new JMenu("Edit");
    edit.setMnemonic('E');
    for (var name : List.of("Undo", "Redo")) edit.add(registry.get(name));
    edit.addSeparator();
    for (var name : List.of("Cut", "Copy", "Paste", "Paste as views")) edit.add(registry.get(name));
    edit.addSeparator();
    for (var name : List.of("Rename", "Duplicate", "Delete…", "Move to…", "Move up", "Move down"))
      edit.add(registry.get(name));
    edit.addSeparator();
    for (var name : List.of("Find…", "Find usages")) edit.add(registry.get(name));
    bar.add(edit);

    elementMenu.setMnemonic('L');
    elementMenu.addMenuListener(
        new MenuListener() {
          @Override
          public void menuSelected(MenuEvent e) {
            elementMenu.removeAll();
            for (var c : contextMenu().getComponents()) elementMenu.add(c);
          }

          @Override
          public void menuDeselected(MenuEvent e) {}

          @Override
          public void menuCanceled(MenuEvent e) {}
        });
    bar.add(elementMenu);

    var diagram = new JMenu("Diagram");
    diagram.setMnemonic('D');
    for (var name : List.of("Open diagram", "Add to diagram", "Close diagram"))
      diagram.add(registry.get(name));
    diagram.addSeparator();
    for (var name : List.of("Remove from diagram", "Delete from model…", "Select all in diagram"))
      diagram.add(registry.get(name));
    diagram.add(alignMenu());
    diagram.add(registry.get("Straighten connector"));
    diagram.add(snapItem);
    diagram.addSeparator();
    for (var name : List.of("Zoom in", "Zoom out", "Actual size")) diagram.add(registry.get(name));
    diagram.addSeparator();
    for (var name : List.of("Export as SVG…", "Export as PNG…")) diagram.add(registry.get(name));
    bar.add(diagram);

    var model = new JMenu("Model");
    model.setMnemonic('M');
    model.add(registry.get("Validate"));
    model.addSeparator();
    for (var name :
        List.of("Review changes", "Stage model changes", "Commit…", "Resolve Git conflicts…"))
      model.add(registry.get(name));
    model.addSeparator();
    model.add(registry.get("Agent access…"));
    bar.add(model);

    var view = new JMenu("View");
    view.setMnemonic('V');
    for (var name :
        List.of(
            "Filter tree",
            "Containment tree",
            "Diagram editor",
            "Properties",
            "Problems",
            "Usages",
            "Agents",
            "Documentation",
            "Search",
            "Git",
            "Review changes")) view.add(registry.get(name));
    view.addSeparator();
    for (var name : List.of("Primary panel", "Secondary panel", "Bottom panel"))
      view.add(new JCheckBoxMenuItem(registry.get(name)));
    bar.add(view);
    return bar;
  }

  private void fillRecent() {
    recentMenu.removeAll();
    var recent = settings.recentModels();
    for (int i = 0; i < recent.size(); i++) {
      var path = recent.get(i);
      var item = new JMenuItem((i + 1) + "  " + path);
      if (i < 9) item.setMnemonic(KeyEvent.VK_1 + i);
      item.addActionListener(e -> actions.openPath(path));
      recentMenu.add(item);
    }
    recentMenu.setEnabled(!recent.isEmpty());
  }

  /** The context menu for the current selection: creation submenus, edits and navigation. */
  public JPopupMenu contextMenu() {
    var menu = new JPopupMenu();
    var state = workspace.state();
    var selection = treePanel.selection();
    if (state == null || workspace.session().status() != ModelSession.Status.OPEN) {
      menu.add(disabled("No editable model"));
      return menu;
    }
    if (selection.size() == 1 && !selection.getFirst().diagram()) {
      var owner = state.snapshot().elements().get(selection.getFirst().id());
      var create = new JMenu("New");
      create.setMnemonic('N');
      // Outside activities, activity nodes (top-level activity diagram content) are grouped.
      var activityNodes = new JMenu("Activity node");
      for (var kind : ElementKind.values())
        if (kind != ElementKind.MODEL
            && kind != ElementKind.STEREOTYPE_APPLICATION
            && kind != ElementKind.ACTIVITY_PARTITION
            && !kind.isRelationship()
            && UmlRules.canOwn(owner.kind(), kind)) {
          if (owner.kind() != ElementKind.ACTIVITY && UmlRules.ACTIVITY_NODES.contains(kind)) {
            var item = new JMenuItem(Labels.kind(kind) + "…", Labels.icon(kind));
            item.addActionListener(e -> actions.createElement(owner.id(), kind));
            activityNodes.add(item);
            continue;
          }
          if (kind == ElementKind.PSEUDOSTATE) {
            // One item per pseudostate kind; pseudostates are created unnamed.
            for (var pseudostate : PseudostateKind.values()) {
              var item = new JMenuItem(pseudostate.label(), Labels.icon(kind));
              item.addActionListener(e -> actions.createPseudostate(owner.id(), pseudostate));
              create.add(item);
            }
            continue;
          }
          var item = new JMenuItem(Labels.kind(kind) + "…", Labels.icon(kind));
          item.addActionListener(e -> actions.createElement(owner.id(), kind));
          create.add(item);
        }
      if (activityNodes.getItemCount() > 0) create.add(activityNodes);
      if (create.getItemCount() > 0) menu.add(create);
      var relationships = ModelActions.relationshipKinds(owner);
      if (!relationships.isEmpty()) {
        var relate = new JMenu("New relationship");
        relate.setMnemonic('R');
        for (var kind : relationships) {
          var item = new JMenuItem(Labels.kind(kind) + " to…", Labels.icon(kind));
          item.addActionListener(e -> actions.createRelationship(owner.id(), kind));
          relate.add(item);
        }
        menu.add(relate);
      }
      if (UmlRules.INSTANCE_CLASSIFIERS.contains(owner.kind())) {
        var instantiate =
            new JMenuItem(
                "New object of '" + owner.label() + "'…",
                Labels.icon(ElementKind.INSTANCE_SPECIFICATION));
        instantiate.addActionListener(e -> actions.instantiate(owner.id()));
        menu.add(instantiate);
      }
      if (UmlRules.STEREOTYPABLE.contains(owner.kind())) {
        var apply = new JMenuItem("Apply stereotype…", Labels.icon(ElementKind.STEREOTYPE));
        apply.setMnemonic('S');
        apply.setEnabled(!Stereotypes.applicable(state.snapshot(), owner).isEmpty());
        apply.addActionListener(e -> actions.applyStereotype(owner.id()));
        menu.add(apply);
      }
      if (UmlRules.DIAGRAM_OWNERS.contains(owner.kind())) {
        var diagrams = new JMenu("New diagram");
        diagrams.setMnemonic('D');
        for (var kind : DiagramKind.values()) {
          var item = new JMenuItem(Labels.kind(kind) + "…", Labels.icon(kind));
          item.addActionListener(e -> actions.createDiagram(owner.id(), kind));
          diagrams.add(item);
        }
        menu.add(diagrams);
      }
      menu.addSeparator();
    }
    if (selection.size() == 1
        && treePanel.model().diagramToOpen(selection.getFirst()).isPresent()) {
      menu.add(registry.get("Open diagram"));
      menu.addSeparator();
    }
    if (registry.get("Add to diagram").isEnabled()) {
      var canvas = activeCanvas().orElseThrow();
      var item = new JMenuItem(registry.get("Add to diagram"));
      item.setText("Add to diagram '" + canvas.scene().diagram().name() + "'");
      menu.add(item);
      menu.addSeparator();
    }
    for (var name : List.of("Cut", "Copy", "Paste")) menu.add(registry.get(name));
    menu.addSeparator();
    for (var name : List.of("Rename", "Duplicate", "Delete…", "Move to…", "Move up", "Move down"))
      menu.add(registry.get(name));
    menu.addSeparator();
    menu.add(registry.get("Find usages"));
    return menu;
  }

  private static JMenuItem disabled(String text) {
    var item = new JMenuItem(text);
    item.setEnabled(false);
    return item;
  }
}
