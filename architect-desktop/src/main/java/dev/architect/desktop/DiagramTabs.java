package dev.architect.desktop;

import dev.architect.commands.ModelState;
import java.awt.*;
import java.util.*;
import java.util.List;
import java.util.function.Consumer;
import javax.swing.*;

/**
 * The open diagrams, one tab each. Tabs follow the model: they are retitled when a diagram is
 * renamed and closed when it is deleted (or the model is closed). Without open diagrams a hint is
 * shown instead.
 */
final class DiagramTabs extends JPanel {
  private static final String EMPTY = "empty";
  private static final String TABS = "tabs";

  private final DiagramActions actions;
  private final Consumer<DiagramEditor> onCreate;
  private final JTabbedPane tabs = new JTabbedPane(JTabbedPane.TOP, JTabbedPane.SCROLL_TAB_LAYOUT);
  private final Map<UUID, DiagramEditor> editors = new LinkedHashMap<>();
  private final CardLayout cards = new CardLayout();
  private boolean snap = true;
  private ModelState state;
  private final JLabel hint = new JLabel();
  private final JLabel identity = new JLabel(ApplicationBrand.logo());
  private final JPanel welcome = new JPanel(new FlowLayout(FlowLayout.CENTER, 8, 0));

  /** Buttons shown while no model is open (for example New model and Open model). */
  void setWelcomeActions(List<Action> actions) {
    welcome.removeAll();
    for (var action : actions) welcome.add(new JButton(action));
    showHint();
  }

  /** The guidance shown without open diagrams. */
  String hint() {
    return hint.getText();
  }

  private void showHint() {
    identity.setVisible(state == null);
    welcome.setVisible(state == null);
    hint.setText(
        state == null
            ? "<html><center><b>No model is open.</b><br>Create a model or open an existing model"
                + " directory (File menu, or the recent models list).</center></html>"
            : "<html><center>No diagram is open.<br>Select a diagram in the tree and press Enter,"
                + " or create one from an element's context menu (New diagram).</center></html>");
  }

  /**
   * @param onCreate called for each new editor, for example to attach canvas listeners
   */
  DiagramTabs(DiagramActions actions, Consumer<DiagramEditor> onCreate) {
    this.actions = actions;
    this.onCreate = onCreate;
    setLayout(cards);
    hint.setForeground(Color.GRAY);
    hint.setHorizontalAlignment(SwingConstants.CENTER);
    var empty = new JPanel(new GridBagLayout());
    var c = new GridBagConstraints();
    c.gridx = 0;
    identity.getAccessibleContext().setAccessibleName("Architect");
    c.insets = new Insets(4, 4, 20, 4);
    empty.add(identity, c);
    c.insets = new Insets(4, 4, 4, 4);
    empty.add(hint, c);
    empty.add(welcome, c);
    welcome.setOpaque(false);
    add(empty, EMPTY);
    showHint();
    tabs.getAccessibleContext().setAccessibleName("Open diagrams");
    add(tabs, TABS);
    cards.show(this, EMPTY);
  }

  JTabbedPane tabbedPane() {
    return tabs;
  }

  /** Opens (or selects) the editor of a diagram of the current state. */
  DiagramEditor open(UUID diagramId) {
    var editor = editors.get(diagramId);
    if (editor == null) {
      var diagram = state == null ? null : state.snapshot().diagrams().get(diagramId);
      if (diagram == null) throw new IllegalArgumentException("No diagram " + diagramId);
      editor = new DiagramEditor(diagramId, diagram.kind(), actions);
      editor.canvas().setSnapToGrid(snap);
      // The scene exists before the tab does: adding a tab notifies selection listeners.
      editor.update(state);
      onCreate.accept(editor);
      editors.put(diagramId, editor);
      tabs.addTab(diagram.name(), Labels.icon(diagram.kind()), editor);
      tabs.setTabComponentAt(tabs.indexOfComponent(editor), new TabTitle(editor));
      title(editor);
      cards.show(this, TABS);
    }
    tabs.setSelectedComponent(editor);
    return editor;
  }

  void close(UUID diagramId) {
    var editor = editors.remove(diagramId);
    if (editor == null) return;
    tabs.remove(editor);
    if (editors.isEmpty()) cards.show(this, EMPTY);
  }

  void closeAll() {
    for (var id : List.copyOf(editors.keySet())) close(id);
  }

  Optional<DiagramEditor> active() {
    return Optional.ofNullable((DiagramEditor) tabs.getSelectedComponent());
  }

  List<DiagramEditor> editors() {
    return List.copyOf(editors.values());
  }

  Optional<DiagramEditor> editor(UUID diagramId) {
    return Optional.ofNullable(editors.get(diagramId));
  }

  boolean snapToGrid() {
    return snap;
  }

  void setSnapToGrid(boolean snap) {
    this.snap = snap;
    for (var editor : editors.values()) editor.canvas().setSnapToGrid(snap);
  }

  /** Follows a new model state: deleted diagrams close, the others are redrawn and retitled. */
  void update(ModelState state) {
    this.state = state;
    showHint();
    if (state == null) {
      closeAll();
      return;
    }
    for (var editor : List.copyOf(editors.values())) {
      if (!state.snapshot().diagrams().containsKey(editor.diagramId())) {
        close(editor.diagramId());
        continue;
      }
      editor.update(state);
      title(editor);
    }
  }

  private void title(DiagramEditor editor) {
    var diagram = state.snapshot().diagrams().get(editor.diagramId());
    int index = tabs.indexOfComponent(editor);
    if (diagram == null || index < 0) return;
    tabs.setTitleAt(index, diagram.name());
    tabs.setToolTipTextAt(
        index,
        Labels.kind(diagram.kind())
            + " in "
            + (Labels.path(state, diagram.ownerId()).isEmpty()
                ? "the model"
                : Labels.path(state, diagram.ownerId())
                    + " › "
                    + Labels.ref(state, diagram.ownerId())));
    if (tabs.getTabComponentAt(index) instanceof TabTitle title) title.refresh();
  }

  /** A tab label with a close button; the title text comes from the tab itself. */
  private final class TabTitle extends JPanel {
    private final JLabel label = new JLabel();
    private final DiagramEditor editor;
    private final JButton close = new JButton("×");

    TabTitle(DiagramEditor editor) {
      super(new FlowLayout(FlowLayout.LEFT, 4, 0));
      this.editor = editor;
      setOpaque(false);
      close.setBorder(BorderFactory.createEmptyBorder(0, 2, 0, 2));
      close.setContentAreaFilled(false);
      close.setFocusable(false);
      close.addActionListener(e -> DiagramTabs.this.close(editor.diagramId()));
      add(label);
      add(close);
      refresh();
    }

    void refresh() {
      int index = tabs.indexOfComponent(editor);
      if (index < 0) return;
      label.setText(tabs.getTitleAt(index));
      label.setIcon(tabs.getIconAt(index));
      close.setToolTipText("Close diagram '" + tabs.getTitleAt(index) + "' (Ctrl+F4)");
      close.getAccessibleContext().setAccessibleName("Close diagram " + tabs.getTitleAt(index));
    }
  }
}
