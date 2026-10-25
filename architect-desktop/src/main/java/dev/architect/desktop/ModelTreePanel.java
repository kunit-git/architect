package dev.architect.desktop;

import dev.architect.commands.ModelState;
import dev.architect.model.*;
import java.awt.*;
import java.awt.datatransfer.*;
import java.awt.event.*;
import java.util.*;
import java.util.List;
import java.util.function.*;
import javax.swing.*;
import javax.swing.event.*;
import javax.swing.tree.*;

/**
 * The containment tree with a filter field. The tree is lazy (children are resolved when a node is
 * expanded) and uses fixed-height rows so large models stay responsive. It supports inline rename
 * (F2), a context menu (Shift+F10, the context-menu key or right click), keyboard navigation and
 * type-ahead, and drag-and-drop moves that are refused with an explanation when the containment
 * rules forbid them. Typing in the filter field lists matching elements and diagrams; Enter or a
 * double click selects the match in the tree and Escape returns to the tree.
 */
public final class ModelTreePanel extends JPanel {
  static final int MAX_RESULTS = 200;
  private static final String TREE = "tree";
  private static final String RESULTS = "results";

  private final ModelTreeModel model;
  private final ModelActions actions;
  private final Consumer<String> status;
  private final JTree tree;
  private final JTextField filter = new JTextField();
  private final DefaultListModel<Dialogs.Choice> results = new DefaultListModel<>();
  private final JList<Dialogs.Choice> resultList = new JList<>(results);
  private final JLabel resultInfo = new JLabel(" ");
  private final CardLayout cards = new CardLayout();
  private final JPanel center = new JPanel(cards);
  private Supplier<JPopupMenu> popup = JPopupMenu::new;
  private Consumer<TreeRef> openHandler = ref -> {};
  private boolean renameAccepted;

  public ModelTreePanel(ModelActions actions, Consumer<String> status) {
    super(new BorderLayout(2, 2));
    this.actions = actions;
    this.status = status;
    // The same margin as the property form, so the primary and secondary panels match.
    setBorder(BorderFactory.createEmptyBorder(6, 6, 6, 6));
    model = new ModelTreeModel((id, name) -> renameAccepted = actions.rename(id, name));
    tree = new ContainmentTree(model);
    tree.setRootVisible(true);
    tree.setShowsRootHandles(true);
    tree.setLargeModel(true);
    tree.setRowHeight(Math.max(18, tree.getFontMetrics(tree.getFont()).getHeight() + 4));
    tree.setCellRenderer(new Renderer());
    tree.setEditable(true);
    tree.setCellEditor(
        new DefaultTreeCellEditor(tree, (DefaultTreeCellRenderer) tree.getCellRenderer()));
    tree.setInvokesStopCellEditing(true);
    tree.setToggleClickCount(0);
    tree.getSelectionModel().setSelectionMode(TreeSelectionModel.DISCONTIGUOUS_TREE_SELECTION);
    tree.getAccessibleContext().setAccessibleName("Model containment");
    tree.getAccessibleContext()
        .setAccessibleDescription(
            "Packages, elements and diagrams by owner. Enter opens a diagram, F2 renames, Delete"
                + " deletes, Shift+F10 opens the context menu.");
    ToolTipManager.sharedInstance().registerComponent(tree);
    // Drag gestures need a display; headless tests exercise moves through ModelActions.
    if (!GraphicsEnvironment.isHeadless()) tree.setDragEnabled(true);
    tree.setDropMode(DropMode.ON);
    tree.setTransferHandler(new MoveHandler());
    installPopup();

    filter.getAccessibleContext().setAccessibleName("Filter elements by name");
    filter.setToolTipText("Filter by name (Ctrl+F). Enter selects the first match, Escape clears.");
    filter
        .getDocument()
        .addDocumentListener(
            new DocumentListener() {
              @Override
              public void insertUpdate(DocumentEvent e) {
                updateResults();
              }

              @Override
              public void removeUpdate(DocumentEvent e) {
                updateResults();
              }

              @Override
              public void changedUpdate(DocumentEvent e) {
                updateResults();
              }
            });
    filter.addActionListener(
        e -> {
          if (!results.isEmpty()) choose(results.firstElement());
        });
    bind(filter, KeyEvent.VK_ESCAPE, 0, "architect-clear-filter", this::clearFilter);
    bind(
        filter,
        KeyEvent.VK_DOWN,
        0,
        "architect-to-results",
        () -> {
          if (!results.isEmpty()) {
            resultList.setSelectedIndex(0);
            resultList.requestFocusInWindow();
          }
        });
    resultList.getAccessibleContext().setAccessibleName("Filter results");
    resultList.setCellRenderer(new ChoiceRenderer());
    resultList.addMouseListener(
        new MouseAdapter() {
          @Override
          public void mouseClicked(MouseEvent e) {
            if (e.getClickCount() == 2 && resultList.getSelectedValue() != null)
              choose(resultList.getSelectedValue());
          }
        });
    bind(
        resultList,
        KeyEvent.VK_ENTER,
        0,
        "architect-choose",
        () -> {
          if (resultList.getSelectedValue() != null) choose(resultList.getSelectedValue());
        });
    bind(resultList, KeyEvent.VK_ESCAPE, 0, "architect-clear-filter", this::clearFilter);

    var top = new JPanel(new BorderLayout(4, 0));
    var label = new JLabel("Filter:");
    label.setDisplayedMnemonic('i');
    label.setLabelFor(filter);
    top.add(label, BorderLayout.WEST);
    top.add(filter, BorderLayout.CENTER);
    add(top, BorderLayout.NORTH);
    center.add(new JScrollPane(tree), TREE);
    var resultPanel = new JPanel(new BorderLayout());
    resultPanel.add(new JScrollPane(resultList), BorderLayout.CENTER);
    resultPanel.add(resultInfo, BorderLayout.SOUTH);
    center.add(resultPanel, RESULTS);
    add(center, BorderLayout.CENTER);
    reset(null);
  }

  public JTree tree() {
    return tree;
  }

  /** Finishes an inline rename before saving or closing, propagating command rejection. */
  public boolean commitPendingEdit() {
    if (!tree.isEditing()) return true;
    renameAccepted = false;
    return tree.stopEditing() && renameAccepted;
  }

  public JTextField filterField() {
    return filter;
  }

  public JList<Dialogs.Choice> resultList() {
    return resultList;
  }

  public ModelTreeModel model() {
    return model;
  }

  /** Receives a diagram the user opens with Enter or a double-click. */
  public void setOpenHandler(Consumer<TreeRef> handler) {
    openHandler = Objects.requireNonNull(handler);
  }

  /** Opens the selected diagram, if exactly one diagram is selected. */
  public boolean openSelected() {
    var selected = selection();
    if (selected.size() != 1) return false;
    var diagram = model.diagramToOpen(selected.getFirst());
    if (diagram.isEmpty()) return false;
    openHandler.accept(diagram.get());
    return true;
  }

  /** Supplies the context menu for the current selection. */
  public void setPopupMenu(Supplier<JPopupMenu> popup) {
    this.popup = Objects.requireNonNull(popup);
  }

  /** Shows a newly opened model (or nothing) with the root expanded and selected. */
  public void reset(ModelState state) {
    if (tree.isEditing()) tree.cancelEditing();
    model.reset(state);
    tree.setModel(null);
    tree.setModel(model);
    if (state != null) {
      tree.expandRow(0);
      tree.setSelectionRow(0);
    }
    clearFilter();
  }

  /** Applies a change of the same model, keeping expanded nodes and the selection. */
  public void update(ModelState state, ModelDelta delta) {
    if (tree.isEditing()) tree.cancelEditing();
    var expanded = new ArrayList<TreeRef>();
    var root = model.getRoot();
    if (root != null) {
      var paths = tree.getExpandedDescendants(new TreePath(root));
      if (paths != null)
        while (paths.hasMoreElements())
          expanded.add((TreeRef) paths.nextElement().getLastPathComponent());
    }
    var selected = selection();
    var lead = tree.getLeadSelectionPath();
    model.update(state, delta);
    for (var ref : expanded) {
      var path = model.pathTo(ref);
      if (path != null) tree.expandPath(path);
    }
    var paths = new ArrayList<TreePath>();
    for (var ref : selected) {
      var path = model.pathTo(ref);
      if (path != null) paths.add(path);
    }
    if (paths.isEmpty() && lead != null) {
      // The selection was deleted: select its nearest surviving ancestor.
      for (var p = lead.getParentPath(); p != null && paths.isEmpty(); p = p.getParentPath()) {
        var path = model.pathTo((TreeRef) p.getLastPathComponent());
        if (path != null) paths.add(path);
      }
    }
    tree.setSelectionPaths(paths.toArray(TreePath[]::new));
    if (!filter.getText().isEmpty()) updateResults();
    tree.repaint();
  }

  /** The selected nodes in tree order. */
  public List<TreeRef> selection() {
    var paths = tree.getSelectionPaths();
    if (paths == null) return List.of();
    return Arrays.stream(paths)
        .sorted(Comparator.comparingInt(tree::getRowForPath))
        .map(p -> (TreeRef) p.getLastPathComponent())
        .toList();
  }

  /** Selects an element or diagram, expanding its owners and scrolling it into view. */
  public boolean select(UUID id) {
    var ref = model.refOf(id);
    var path = ref == null ? null : model.pathTo(ref);
    if (path == null) return false;
    if (path.getParentPath() != null) tree.expandPath(path.getParentPath());
    tree.setSelectionPath(path);
    tree.scrollPathToVisible(path);
    return true;
  }

  /** Starts inline rename of the selected node if it has a name. */
  public void startRename() {
    var path = tree.getSelectionPath();
    if (path != null && tree.isPathEditable(path)) {
      tree.scrollPathToVisible(path);
      tree.startEditingAtPath(path);
    }
  }

  // Filter.

  private void updateResults() {
    results.clear();
    var state = model.state();
    var text = filter.getText().strip();
    if (state == null || text.isEmpty()) {
      cards.show(center, TREE);
      return;
    }
    var matches = state.index().search(text);
    var choices = new ArrayList<Dialogs.Choice>();
    var seen = new HashSet<UUID>();
    for (var match : matches) {
      var ref = model.refOf(match);
      if (ref == null || !seen.add(ref.id())) continue;
      var id = ref.id();
      var e = state.snapshot().elements().get(id);
      if (e != null) {
        choices.add(
            new Dialogs.Choice(
                id,
                Labels.summary(state, e),
                Labels.kind(e.kind())
                    + (e.ownerId() == null ? "" : " · " + Labels.path(state, e.ownerId())),
                Labels.icon(e.kind())));
        continue;
      }
      var d = state.snapshot().diagrams().get(id);
      if (d != null)
        choices.add(
            new Dialogs.Choice(
                id,
                d.name(),
                Labels.kind(d.kind()) + " · " + Labels.path(state, d.ownerId()),
                Labels.icon(d.kind())));
    }
    choices.sort(
        Comparator.comparing((Dialogs.Choice c) -> c.label().toLowerCase(Locale.ROOT))
            .thenComparing(Dialogs.Choice::detail)
            .thenComparing(Dialogs.Choice::id));
    choices.stream().limit(MAX_RESULTS).forEach(results::addElement);
    resultInfo.setText(
        choices.isEmpty()
            ? "No matches"
            : choices.size() > MAX_RESULTS
                ? "Showing " + MAX_RESULTS + " of " + choices.size() + " matches; refine the filter"
                : choices.size() + " match(es)");
    cards.show(center, RESULTS);
  }

  private void choose(Dialogs.Choice choice) {
    clearFilter();
    select(choice.id());
    tree.requestFocusInWindow();
  }

  /** Clears the filter and shows the tree again. */
  public void clearFilter() {
    if (!filter.getText().isEmpty()) filter.setText("");
    results.clear();
    cards.show(center, TREE);
  }

  // Context menu.

  private void installPopup() {
    tree.addMouseListener(
        new MouseAdapter() {
          @Override
          public void mousePressed(MouseEvent e) {
            maybeShow(e);
          }

          @Override
          public void mouseReleased(MouseEvent e) {
            maybeShow(e);
          }

          @Override
          public void mouseClicked(MouseEvent e) {
            if (e.getClickCount() != 2 || !SwingUtilities.isLeftMouseButton(e)) return;
            var path = tree.getPathForLocation(e.getX(), e.getY());
            if (path != null)
              model.diagramToOpen((TreeRef) path.getLastPathComponent()).ifPresent(openHandler);
          }

          private void maybeShow(MouseEvent e) {
            if (!e.isPopupTrigger()) return;
            var path = tree.getPathForLocation(e.getX(), e.getY());
            if (path != null && !tree.isPathSelected(path)) tree.setSelectionPath(path);
            popup.get().show(tree, e.getX(), e.getY());
          }
        });
    Runnable keyboardPopup =
        () -> {
          var path = tree.getLeadSelectionPath();
          var bounds = path == null ? null : tree.getPathBounds(path);
          int x = bounds == null ? 0 : bounds.x + 8;
          int y = bounds == null ? 0 : bounds.y + bounds.height;
          popup.get().show(tree, x, y);
        };
    bind(tree, KeyEvent.VK_F10, InputEvent.SHIFT_DOWN_MASK, "architect-popup", keyboardPopup);
    bind(tree, KeyEvent.VK_CONTEXT_MENU, 0, "architect-popup", keyboardPopup);
    bind(tree, KeyEvent.VK_ENTER, 0, "architect-open", this::openSelected);
  }

  static void bind(JComponent c, int key, int modifiers, String name, Runnable action) {
    c.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke(key, modifiers), name);
    c.getActionMap()
        .put(
            name,
            new AbstractAction() {
              @Override
              public void actionPerformed(ActionEvent e) {
                action.run();
              }
            });
  }

  // Rendering and inline editing.

  private final class ContainmentTree extends JTree {
    ContainmentTree(TreeModel model) {
      super(model);
    }

    /** The raw name: the inline editor's initial text and the type-ahead key. */
    @Override
    public String convertValueToText(
        Object value, boolean selected, boolean expanded, boolean leaf, int row, boolean focus) {
      var state = model.state();
      if (!(value instanceof TreeRef ref) || state == null || !model.exists(ref)) return "";
      var name = Labels.name(state, ref.id());
      return name != null ? name : Labels.summary(state, state.snapshot().elements().get(ref.id()));
    }

    @Override
    public boolean isPathEditable(TreePath path) {
      var state = model.state();
      return state != null
          && path.getLastPathComponent() instanceof TreeRef ref
          && model.exists(ref)
          && Labels.name(state, ref.id()) != null;
    }

    @Override
    public String getToolTipText(MouseEvent event) {
      var path = getPathForLocation(event.getX(), event.getY());
      var state = model.state();
      if (path == null || state == null) return null;
      var ref = (TreeRef) path.getLastPathComponent();
      if (!model.exists(ref)) return null;
      return describe(state, ref);
    }
  }

  static String describe(ModelState state, TreeRef ref) {
    if (ref.diagram()) {
      var d = state.snapshot().diagrams().get(ref.id());
      return Labels.kind(d.kind()) + " " + d.name();
    }
    var e = state.snapshot().elements().get(ref.id());
    return Labels.kind(e.kind()) + " " + Labels.summary(state, e);
  }

  private final class Renderer extends DefaultTreeCellRenderer {
    @Override
    public Component getTreeCellRendererComponent(
        JTree t,
        Object value,
        boolean sel,
        boolean expanded,
        boolean leaf,
        int row,
        boolean focus) {
      super.getTreeCellRendererComponent(t, value, sel, expanded, leaf, row, focus);
      var state = model.state();
      if (value instanceof TreeRef ref && state != null && model.exists(ref)) {
        if (ref.diagram()) {
          var d = state.snapshot().diagrams().get(ref.id());
          setText(d.name());
          setIcon(Labels.icon(d.kind()));
        } else {
          var e = state.snapshot().elements().get(ref.id());
          setText(Labels.summary(state, e));
          setIcon(Labels.icon(e.kind()));
        }
        getAccessibleContext().setAccessibleName(describe(state, ref));
      }
      return this;
    }
  }

  private static final class ChoiceRenderer extends DefaultListCellRenderer {
    @Override
    public Component getListCellRendererComponent(
        JList<?> list, Object value, int index, boolean selected, boolean focus) {
      var choice = (Dialogs.Choice) value;
      super.getListCellRendererComponent(
          list, choice.label() + "   —   " + choice.detail(), index, selected, focus);
      setIcon(choice.icon());
      return this;
    }
  }

  // Drag and drop.

  /** A JVM-local flavor: the selection is handed over as an object, never serialized. */
  static final DataFlavor REFS = localFlavor();

  private static DataFlavor localFlavor() {
    try {
      return new DataFlavor(
          DataFlavor.javaJVMLocalObjectMimeType + ";class=" + TreeRefs.class.getName(),
          "Architect tree selection",
          TreeRefs.class.getClassLoader());
    } catch (ClassNotFoundException e) {
      throw new IllegalStateException(e);
    }
  }

  /** The dragged selection; local to this JVM. */
  record TreeRefs(List<TreeRef> refs) implements Transferable {
    @Override
    public DataFlavor[] getTransferDataFlavors() {
      return new DataFlavor[] {REFS};
    }

    @Override
    public boolean isDataFlavorSupported(DataFlavor flavor) {
      return REFS.equals(flavor);
    }

    @Override
    public Object getTransferData(DataFlavor flavor) throws UnsupportedFlavorException {
      if (!isDataFlavorSupported(flavor)) throw new UnsupportedFlavorException(flavor);
      return this;
    }
  }

  private final class MoveHandler extends TransferHandler {
    @Override
    public int getSourceActions(JComponent c) {
      return MOVE;
    }

    @Override
    protected Transferable createTransferable(JComponent c) {
      var refs = selection();
      return refs.isEmpty() ? null : new TreeRefs(refs);
    }

    @Override
    public boolean canImport(TransferSupport support) {
      if (!support.isDrop() || !support.isDataFlavorSupported(REFS)) return false;
      var location = (JTree.DropLocation) support.getDropLocation();
      if (location.getPath() == null || model.state() == null) return false;
      var target = (TreeRef) location.getPath().getLastPathComponent();
      var reason = MoveCheck.explain(model.state(), dragged(support), target.id());
      reason.ifPresent(r -> status.accept("Cannot drop here: " + r));
      if (reason.isEmpty())
        status.accept("Move into '" + Labels.name(model.state(), target.id()) + "'");
      return reason.isEmpty();
    }

    @Override
    public boolean importData(TransferSupport support) {
      if (!canImport(support)) return false;
      var target =
          (TreeRef)
              ((JTree.DropLocation) support.getDropLocation()).getPath().getLastPathComponent();
      return actions.move(dragged(support), target.id());
    }

    private List<TreeRef> dragged(TransferSupport support) {
      try {
        return ((TreeRefs) support.getTransferable().getTransferData(REFS)).refs();
      } catch (UnsupportedFlavorException | java.io.IOException | IllegalStateException e) {
        return List.of();
      }
    }
  }
}
