package dev.architect.desktop;

import dev.architect.commands.generic.Edit;
import dev.architect.model.generic.Diagram;
import dev.architect.model.generic.Item;
import dev.architect.model.generic.StereotypeId;
import dev.architect.profiles.DiagramType;
import dev.architect.profiles.ProfileEnvironment;
import dev.architect.profiles.Stereotype;
import dev.architect.profiles.model.Snapshot;
import dev.architect.profiles.views.ViewQuery;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.util.*;
import java.util.function.Consumer;
import javax.swing.*;

/**
 * The editor tab of a table or matrix: a toolbar that configures what it shows, over a {@link
 * JTable}. It is recomputed from the model on every {@link #refresh}; every change goes through the
 * window's command engine, so it is undone with the rest of the model.
 */
abstract class ViewEditor extends JPanel {
  final ModelHost host;
  final UUID diagramId;

  /** The configuration rows above the table, one {@link #toolbarRow} each. */
  final JPanel toolbar = new JPanel();

  final JLabel summary = new JLabel();
  private Consumer<UUID> selectionListener = id -> {};

  /** The model the view's diagram belongs to: the active one when the view was opened. */
  private final ModelWorkspace model;

  ViewEditor(ModelHost host, UUID diagramId) {
    super(new BorderLayout());
    this.host = host;
    this.diagramId = diagramId;
    this.model = host.workspace().active();
    toolbar.setLayout(new BoxLayout(toolbar, BoxLayout.Y_AXIS));
    add(toolbar, BorderLayout.NORTH);
    var status = new JPanel(new FlowLayout(FlowLayout.LEADING, 6, 2));
    status.add(summary);
    add(status, BorderLayout.SOUTH);
  }

  /** A new row of controls under the previous ones, so none is clipped in a narrow tab. */
  JPanel toolbarRow() {
    var row = new JPanel(new FlowLayout(FlowLayout.LEADING, 4, 2));
    row.setAlignmentX(LEFT_ALIGNMENT);
    toolbar.add(row);
    return row;
  }

  UUID diagramId() {
    return diagramId;
  }

  ModelWorkspace model() {
    return model;
  }

  /** Called with the element the user selects in the view. */
  void onSelection(Consumer<UUID> listener) {
    selectionListener = Objects.requireNonNull(listener);
  }

  void selected(UUID item) {
    if (item != null) selectionListener.accept(item);
  }

  /** Recomputes the view from the current model; false if its diagram is gone. */
  abstract boolean refresh();

  /** The elements selected in the view, for the window's selection-based actions. */
  abstract List<UUID> selectedItems();

  /** Selects the row (or row and column) of {@code item}, if shown. */
  abstract void reveal(UUID item);

  // ------------------------------------------------------------------ model access

  Snapshot snapshot() {
    return model.state().snapshot();
  }

  ProfileEnvironment env() {
    return snapshot().environment();
  }

  Optional<Diagram> diagram() {
    return model.isOpen()
        ? Optional.ofNullable(snapshot().diagrams().get(diagramId))
        : Optional.empty();
  }

  Optional<DiagramType> type() {
    return diagram().flatMap(d -> env().diagramType(d.type()));
  }

  ViewQuery query() {
    var state = model.state();
    return new ViewQuery(state.snapshot(), state.index());
  }

  /** The view's contents as CSV, or empty if it is gone. */
  String csv() {
    var d = diagram().orElse(null);
    var t = type().orElse(null);
    return d == null || t == null ? "" : query().csv(d, t);
  }

  /** Runs edits; shows the rejection in the status bar. True if they were applied. */
  boolean run(String label, List<? extends Edit> edits) {
    var rejected = host.tryExecute(label, edits);
    rejected.ifPresent(host::setStatus);
    return rejected.isEmpty();
  }

  String label(UUID id) {
    return ViewQuery.label(snapshot(), id);
  }

  String typeLabel(StereotypeId id) {
    return env().stereotype(id).map(Stereotype::label).orElse(id.name());
  }

  String typesLabel(Set<StereotypeId> types) {
    if (types.isEmpty()) return "(none)";
    return String.join(", ", types.stream().map(this::typeLabel).sorted().toList());
  }

  String scopeLabel(UUID scope) {
    if (scope == null) return "(owner)";
    return snapshot().item(scope).isPresent() ? label(scope) : "(missing)";
  }

  /**
   * Draws cell borders on every platform: the macOS look and feel paints the grid in the background
   * colour (or not at all), so tables there would show no cell borders. The grid colour is a shade
   * of the table background, so it stays visible in light and dark themes.
   */
  static void gridLines(JTable table) {
    table.setShowGrid(true);
    table.setIntercellSpacing(new java.awt.Dimension(1, 1));
    var bg = table.getBackground();
    if (bg == null) bg = java.awt.Color.WHITE;
    table.setGridColor(luminance(bg) > 0.5 ? shade(bg, -0.18) : shade(bg, 0.25));
  }

  private static java.awt.Color shade(java.awt.Color c, double amount) {
    int target = amount < 0 ? 0 : 255;
    double f = Math.abs(amount);
    return new java.awt.Color(
        (int) Math.round(c.getRed() + (target - c.getRed()) * f),
        (int) Math.round(c.getGreen() + (target - c.getGreen()) * f),
        (int) Math.round(c.getBlue() + (target - c.getBlue()) * f));
  }

  private static double luminance(java.awt.Color c) {
    return (0.299 * c.getRed() + 0.587 * c.getGreen() + 0.114 * c.getBlue()) / 255;
  }

  private static java.awt.Color uiColor(String key, java.awt.Color fallback) {
    var c = UIManager.getColor(key);
    return c == null ? fallback : c;
  }

  private static java.awt.Color mix(java.awt.Color a, java.awt.Color b, double t) {
    return new java.awt.Color(
        (int) Math.round(a.getRed() + (b.getRed() - a.getRed()) * t),
        (int) Math.round(a.getGreen() + (b.getGreen() - a.getGreen()) * t),
        (int) Math.round(a.getBlue() + (b.getBlue() - a.getBlue()) * t));
  }

  /**
   * The background of table and matrix headings: the table background tinted with the look and
   * feel's accent colour, so headings stand out in light and dark themes alike. Read from the look
   * and feel each time, so it follows a theme change.
   */
  static java.awt.Color headerBackground() {
    var bg = uiColor("Table.background", java.awt.Color.WHITE);
    var accent =
        uiColor("Component.accentColor", uiColor("textHighlight", new java.awt.Color(0x2f6fdf)));
    double amount;
    if (luminance(bg) <= 0.5) amount = 0.30;
    // A pale accent (a selection colour, as on macOS) needs more of it to show on white.
    else amount = luminance(accent) > 0.6 ? 0.55 : 0.22;
    return mix(bg, accent, amount);
  }

  /** Headings in the header colour, bold, with the grid's lines between them. */
  static final class HeaderRenderer extends javax.swing.table.DefaultTableCellRenderer {
    HeaderRenderer(int alignment) {
      setHorizontalAlignment(alignment);
      setOpaque(true);
    }

    @Override
    public java.awt.Component getTableCellRendererComponent(
        JTable table, Object value, boolean selected, boolean focus, int row, int column) {
      setText(value == null ? "" : value.toString());
      var font = UIManager.getFont("TableHeader.font");
      if (font == null && table != null) font = table.getFont();
      if (font != null) setFont(font.deriveFont(java.awt.Font.BOLD));
      setForeground(
          uiColor(
              "TableHeader.foreground",
              table == null ? java.awt.Color.BLACK : table.getForeground()));
      setBackground(headerBackground());
      var line = table == null ? java.awt.Color.GRAY : table.getGridColor();
      setBorder(
          BorderFactory.createCompoundBorder(
              BorderFactory.createMatteBorder(0, 0, 1, 1, line),
              BorderFactory.createEmptyBorder(3, 6, 3, 6)));
      return this;
    }
  }

  // ------------------------------------------------------------------ context menus

  private boolean popupGesture;

  /**
   * True when the mouse button last pressed opened a context menu, so a click handler does not also
   * act on it (Control-click on macOS is a left click).
   */
  boolean popupGesture() {
    return popupGesture;
  }

  /**
   * Opens {@code menu(row, column)} on a right-click (or Shift+F10 or the menu key) in {@code
   * table}, after selecting the cell under the mouse unless it is already selected. The column is
   * the model column, or -1 for a {@code rowHeader} table.
   */
  void installPopup(
      JTable table,
      boolean rowHeader,
      java.util.function.BiFunction<Integer, Integer, JPopupMenu> menu) {
    table.addMouseListener(
        new java.awt.event.MouseAdapter() {
          @Override
          public void mousePressed(java.awt.event.MouseEvent e) {
            popupGesture = e.isPopupTrigger();
            popup(e);
          }

          @Override
          public void mouseReleased(java.awt.event.MouseEvent e) {
            popup(e);
          }

          private void popup(java.awt.event.MouseEvent e) {
            if (!e.isPopupTrigger()) return;
            popupGesture = true;
            int r = table.rowAtPoint(e.getPoint());
            int c = table.columnAtPoint(e.getPoint());
            if (r < 0 || c < 0) return;
            if (!table.isCellSelected(r, c)) table.changeSelection(r, c, false, false);
            show(
                menu.apply(r, rowHeader ? -1 : table.convertColumnIndexToModel(c)),
                table,
                e.getX(),
                e.getY());
            e.consume();
          }
        });
    var key = "showContextMenu";
    var keys = table.getInputMap(JComponent.WHEN_FOCUSED);
    keys.put(
        KeyStroke.getKeyStroke(
            java.awt.event.KeyEvent.VK_F10, java.awt.event.InputEvent.SHIFT_DOWN_MASK),
        key);
    keys.put(KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_CONTEXT_MENU, 0), key);
    table
        .getActionMap()
        .put(
            key,
            new AbstractAction() {
              @Override
              public void actionPerformed(java.awt.event.ActionEvent e) {
                int r = table.getSelectionModel().getLeadSelectionIndex();
                int c =
                    Math.max(0, table.getColumnModel().getSelectionModel().getLeadSelectionIndex());
                if (r < 0 || r >= table.getRowCount() || c >= table.getColumnCount()) return;
                var at = table.getCellRect(r, c, false);
                show(
                    menu.apply(r, rowHeader ? -1 : table.convertColumnIndexToModel(c)),
                    table,
                    at.x + at.width / 2,
                    at.y + at.height / 2);
              }
            });
  }

  static void show(JPopupMenu menu, java.awt.Component on, int x, int y) {
    if (menu != null && menu.getComponentCount() > 0) menu.show(on, x, y);
  }

  /** "Find …": selects the element in the containment tree and shows the tree. */
  JMenuItem findItem(UUID id) {
    var item = new JMenuItem("Find “" + label(id) + "”");
    item.setToolTipText("Select it in the containment tree");
    item.addActionListener(e -> host.navigate(id));
    return item;
  }

  /** Adds a Find item for each of {@code ids}, in a submenu when there are many. */
  void addFindItems(JPopupMenu menu, Collection<UUID> ids, String many) {
    if (ids.size() <= 8) {
      for (var id : ids) menu.add(findItem(id));
      return;
    }
    var sub = new JMenu(many + " (" + ids.size() + ")");
    for (var id : ids) sub.add(findItem(id));
    menu.add(sub);
  }

  static JMenuItem copyItem(String label, String text) {
    var item = new JMenuItem(label);
    item.setEnabled(text != null && !text.isEmpty());
    item.addActionListener(
        e ->
            java.awt.Toolkit.getDefaultToolkit()
                .getSystemClipboard()
                .setContents(new java.awt.datatransfer.StringSelection(text), null));
    return item;
  }

  static JMenuItem menuItem(String label, Runnable run) {
    var item = new JMenuItem(label);
    item.addActionListener(e -> run.run());
    return item;
  }

  static JButton button(String text, String tip, Runnable run) {
    var b = new JButton(text);
    b.setToolTipText(tip);
    b.addActionListener(e -> run.run());
    return b;
  }

  // ------------------------------------------------------------------ pickers

  /**
   * Asks for the folder or package whose elements the view shows: any element that owns other
   * elements, labelled with its path. Null when cancelled.
   */
  UUID pickScope(String title) {
    var s = snapshot();
    var state = model.state();
    var choices = new ArrayList<Dialogs.Choice>();
    var stack = new ArrayDeque<Item>();
    stack.push(s.item(s.modelId()).orElseThrow());
    var order = ViewQuery.treeOrder(s);
    while (!stack.isEmpty()) {
      var item = stack.pop();
      var children = new ArrayList<Item>();
      for (var id : state.index().children(item.id())) s.item(id).ifPresent(children::add);
      if (children.isEmpty() || env().isConnection(item.stereotype())) continue;
      choices.add(
          new Dialogs.Choice(item.id(), path(item.id()), typeLabel(item.stereotype()), null));
      children.sort(order.reversed());
      for (var c : children) stack.push(c);
    }
    return host.dialogs().pick(title, choices);
  }

  private String path(UUID id) {
    var names = new ArrayList<String>();
    var seen = new HashSet<UUID>();
    for (var at = snapshot().item(id).orElse(null);
        at != null && seen.add(at.id());
        at = at.ownerId() == null ? null : snapshot().item(at.ownerId()).orElse(null))
      names.addFirst(label(at.id()));
    return String.join(" / ", names);
  }

  /**
   * Asks for element types from {@code offered}, with {@code current} checked. Null when cancelled;
   * an empty choice is refused.
   */
  Set<StereotypeId> pickTypes(
      String title, Collection<StereotypeId> offered, Set<StereotypeId> current) {
    var ids = new ArrayList<>(offered);
    ids.sort(Comparator.comparing(this::typeLabel).thenComparing(StereotypeId::toString));
    var table =
        new RowTable<StereotypeId>(
            List.of(
                new RowTable.Col<>("Type", this::typeLabel),
                new RowTable.Col<>("Profile", StereotypeId::namespace)),
            true);
    table.getAccessibleContext().setAccessibleName(title);
    table.setRows(ids);
    table.check(current::contains);
    table.fit(16).focusWhenShown();
    var first = ids.stream().filter(current::contains).findFirst();
    table.select(first.map(ids::indexOf).orElse(0));
    var panel = new JPanel(new BorderLayout(0, 6));
    panel.add(
        new JLabel("Check the types to include (their specializations are included too):"),
        BorderLayout.NORTH);
    panel.add(new JScrollPane(table), BorderLayout.CENTER);
    panel.putClientProperty("types", table);
    if (host.dialogs().showPanel(title, panel, List.of("OK", "Cancel")) != 0) return null;
    var chosen = new TreeSet<>(table.checkedValues());
    if (chosen.isEmpty()) {
      host.setStatus("Choose at least one element type");
      return null;
    }
    return chosen;
  }

  /** Element types a view may list: every stereotype that is not a relationship. */
  List<StereotypeId> elementTypes() {
    return env().stereotypes().stream()
        .map(Stereotype::id)
        .filter(id -> !env().isConnection(id))
        .toList();
  }

  /** Relationship types: stereotypes with a source and a target role. */
  List<StereotypeId> relationshipTypes() {
    return env().stereotypes().stream()
        .map(Stereotype::id)
        .filter(id -> env().roles(id).size() >= 2)
        .toList();
  }
}
