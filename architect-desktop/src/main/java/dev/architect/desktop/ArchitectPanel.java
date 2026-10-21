package dev.architect.desktop;

import dev.architect.commands.*;
import dev.architect.model.*;
import java.awt.*;
import java.awt.event.*;
import java.util.*;
import java.util.List;
import java.util.function.Consumer;
import javax.swing.*;
import javax.swing.event.*;

/**
 * The main window content: containment tree, property form, problems and usages views, a banner for
 * external changes and recovery, and a status bar. {@link #menuBar()} provides the menus; every
 * command has a keyboard accelerator or mnemonic. The panel holds no model state of its own: it
 * renders the {@link Workspace}'s current state and sends every edit through {@link ModelActions}.
 */
public final class ArchitectPanel extends JPanel {
  private final ModelActions actions;
  private final Workspace workspace;
  private final UserSettings settings;
  private final ModelTreePanel treePanel;
  private final PropertyPanel properties;
  private final ProblemsPanel problems;
  private final UsagesPanel usages;
  private final AgentAccess agentAccess;
  private final AgentPanel agents;
  private final JTabbedPane bottom = new JTabbedPane();
  private final JSplitPane mainSplit;
  private final JSplitPane rightSplit;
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
  private UUID shownSession;
  private boolean refreshingTree;

  public ArchitectPanel(Workspace workspace, UserSettings settings, Dialogs dialogs) {
    super(new BorderLayout());
    this.workspace = workspace;
    this.settings = settings;
    this.actions = new ModelActions(workspace, settings, dialogs, this::setStatus);
    treePanel = new ModelTreePanel(actions, this::setStatus);
    properties = new PropertyPanel(actions, this::navigate);
    problems = new ProblemsPanel(this::navigate);
    usages = new UsagesPanel(this::navigate);
    agentAccess = new AgentAccess(workspace, 0);
    agents = new AgentPanel(agentAccess, workspace, dialogs, this::setStatus);
    actions.setSelector(this::navigate);
    actions.setCommitPendingEdits(
        () -> treePanel.commitPendingEdit() && properties.commitPendingEdits());
    properties.setUsagesListener(this::showUsages);
    treePanel.setPopupMenu(this::contextMenu);

    bottom.addTab("Problems", problems);
    bottom.addTab("Usages", usages);
    bottom.addTab("Agents", agents);
    bottom.setMnemonicAt(0, KeyEvent.VK_P);
    bottom.setMnemonicAt(1, KeyEvent.VK_U);
    bottom.setMnemonicAt(2, KeyEvent.VK_A);
    rightSplit = new JSplitPane(JSplitPane.VERTICAL_SPLIT, properties, bottom);
    rightSplit.setResizeWeight(0.65);
    mainSplit = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, treePanel, rightSplit);
    mainSplit.setResizeWeight(0.35);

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
   * Restores the saved split positions, or proportional defaults; call once the window is shown.
   */
  public void restoreLayout() {
    var main = settings.integer("divider.main");
    var right = settings.integer("divider.right");
    if (main.isPresent()) mainSplit.setDividerLocation(main.getAsInt());
    else mainSplit.setDividerLocation(0.32);
    if (right.isPresent()) rightSplit.setDividerLocation(right.getAsInt());
    else rightSplit.setDividerLocation(0.62);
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

  public AgentPanel agents() {
    return agents;
  }

  public AgentAccess agentAccess() {
    return agentAccess;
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
    settings.setInteger("divider.main", mainSplit.getDividerLocation());
    settings.setInteger("divider.right", rightSplit.getDividerLocation());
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

  public void showUsages(UUID id) {
    usages.show(workspace.state(), id);
    bottom.setSelectedComponent(usages);
  }

  // Workspace events.

  private void workspaceChanged() {
    var state = workspace.state();
    var session = state == null ? null : state.sessionId();
    if (!Objects.equals(session, shownSession)) {
      shownSession = session;
      hideBanner();
      treePanel.reset(state);
      usages.show(null, null);
      problems.show(state, state == null ? List.of() : state.diagnostics());
      properties.show(
          state, treePanel.selection().isEmpty() ? null : treePanel.selection().getFirst());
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
      problems.show(state, state.diagnostics());
      if (usages.subject() != null) usages.show(state, usages.subject());
    }
    if (change.kind() == ModelChange.Kind.RELOAD) hideBanner();
    var lead = treePanel.selection();
    properties.show(state, lead.isEmpty() ? null : lead.getFirst());
    refresh();
  }

  private void showExternalChange(SortedSet<String> paths) {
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
    refresh();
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

  private static KeyStroke key(int code, int modifiers) {
    return KeyStroke.getKeyStroke(code, modifiers);
  }

  private void createActions() {
    int cmd = shortcut();
    int shift = InputEvent.SHIFT_DOWN_MASK;
    define("New model…", KeyEvent.VK_N, key(KeyEvent.VK_N, cmd | shift), actions::newModel);
    define("Open model…", KeyEvent.VK_O, key(KeyEvent.VK_O, cmd), actions::openModel);
    define("Save", KeyEvent.VK_S, key(KeyEvent.VK_S, cmd), actions::save);
    define("Save a copy…", KeyEvent.VK_A, null, actions::saveCopy);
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
          problems.show(workspace.state(), actions.validate());
          bottom.setSelectedComponent(problems);
        });
    define(
        "Filter tree",
        KeyEvent.VK_F,
        key(KeyEvent.VK_F, cmd),
        () -> treePanel.filterField().requestFocusInWindow());
    define(
        "Containment tree",
        KeyEvent.VK_T,
        key(KeyEvent.VK_1, InputEvent.ALT_DOWN_MASK),
        () -> treePanel.tree().requestFocusInWindow());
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
          bottom.setSelectedComponent(problems);
          problems.table().requestFocusInWindow();
        });
    define(
        "Usages",
        KeyEvent.VK_S,
        key(KeyEvent.VK_4, InputEvent.ALT_DOWN_MASK),
        () -> {
          bottom.setSelectedComponent(usages);
          usages.usageList().requestFocusInWindow();
        });
    define(
        "Agents",
        KeyEvent.VK_G,
        key(KeyEvent.VK_5, InputEvent.ALT_DOWN_MASK),
        () -> {
          bottom.setSelectedComponent(agents);
          agents.clientsTable().requestFocusInWindow();
        });
    define(
        "Agent access…",
        KeyEvent.VK_A,
        null,
        () -> {
          bottom.setSelectedComponent(agents);
          if (!agentAccess.isEnabled()) agents.toggle();
          agents.clientsTable().requestFocusInWindow();
        });
    // Ctrl+Y also redoes, as on Windows.
    getInputMap(WHEN_IN_FOCUSED_WINDOW).put(key(KeyEvent.VK_Y, cmd), "Redo");
    getActionMap().put("Redo", registry.get("Redo"));
  }

  private void focusProperties() {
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
            "Reload from disk",
            "Close model",
            "Validate",
            "Filter tree",
            "Agent access…")) registry.get(name).setEnabled(open);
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

  /** The window menu bar; menus are populated from the shared actions. */
  public JMenuBar menuBar() {
    var bar = new JMenuBar();
    var file = new JMenu("File");
    file.setMnemonic('F');
    file.add(registry.get("New model…"));
    file.add(registry.get("Open model…"));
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
    file.add(registry.get("Close model"));
    file.add(registry.get("Exit"));
    bar.add(file);

    var edit = new JMenu("Edit");
    edit.setMnemonic('E');
    for (var name : List.of("Undo", "Redo")) edit.add(registry.get(name));
    edit.addSeparator();
    for (var name : List.of("Rename", "Duplicate", "Delete…", "Move to…", "Move up", "Move down"))
      edit.add(registry.get(name));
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

    var model = new JMenu("Model");
    model.setMnemonic('M');
    model.add(registry.get("Validate"));
    model.addSeparator();
    model.add(registry.get("Agent access…"));
    bar.add(model);

    var view = new JMenu("View");
    view.setMnemonic('V');
    for (var name :
        List.of("Filter tree", "Containment tree", "Properties", "Problems", "Usages", "Agents"))
      view.add(registry.get(name));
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
      for (var kind : ElementKind.values())
        if (kind != ElementKind.MODEL
            && !kind.isRelationship()
            && UmlRules.canOwn(owner.kind(), kind)) {
          var item = new JMenuItem(Labels.kind(kind) + "…", Labels.icon(kind));
          item.addActionListener(e -> actions.createElement(owner.id(), kind));
          create.add(item);
        }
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
