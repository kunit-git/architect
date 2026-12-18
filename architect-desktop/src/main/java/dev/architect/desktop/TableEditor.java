package dev.architect.desktop;

import dev.architect.commands.generic.SetCustomCell;
import dev.architect.commands.generic.SetValue;
import dev.architect.commands.generic.SetViewSpec;
import dev.architect.model.generic.Item;
import dev.architect.model.generic.Value;
import dev.architect.model.generic.ValuePath;
import dev.architect.profiles.DiagramType.Column;
import dev.architect.profiles.PropertyDescriptor;
import dev.architect.profiles.ValueType;
import dev.architect.profiles.views.TableSpec;
import dev.architect.profiles.views.ViewSpecs;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.*;
import javax.swing.*;
import javax.swing.table.AbstractTableModel;

/**
 * A table: one row per element of the chosen types under the scope, one column per {@link Column}.
 * Single-valued text, number, boolean and enumeration properties are edited in place; custom
 * columns hold text kept with the table; related elements and other values are read-only and a
 * double-click on them opens the first one.
 */
final class TableEditor extends ViewEditor {
  final JTable table;
  final RowNumbers numbers;
  private final Rows rows = new Rows();
  private final JButton scope =
      button("", "The package whose elements are rows", this::chooseScope);
  private final JCheckBox nested = new JCheckBox("Include nested");
  private final JButton types = button("", "The element types listed", this::chooseTypes);
  private final JCheckBox subtypes = new JCheckBox("Include subtypes");
  private TableSpec spec;
  private boolean updating;

  TableEditor(ModelHost host, UUID diagramId) {
    super(host, diagramId);
    table = new JTable(rows);
    table.setAutoCreateRowSorter(false);
    table.setFillsViewportHeight(true);
    // Columns keep their widths (the user's, or fitted to content) and scroll horizontally when
    // they do not fit; the last column takes up any space left over.
    table.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);
    // A click marks one cell; a click on a row number (or a tree selection) marks the whole row.
    table.setCellSelectionEnabled(true);
    table.setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
    table.putClientProperty("terminateEditOnFocusLost", Boolean.TRUE);
    table.getTableHeader().setReorderingAllowed(false);
    table.getTableHeader().setDefaultRenderer(new HeaderRenderer(SwingConstants.LEADING));
    gridLines(table);
    numbers = new RowNumbers(table);
    table
        .getSelectionModel()
        .addListSelectionListener(
            e -> {
              if (!e.getValueIsAdjusting() && !updating) {
                int r = table.getSelectedRow();
                if (r >= 0) selected(rows.items.get(r).id());
              }
            });
    table.addMouseListener(
        new MouseAdapter() {
          @Override
          public void mouseClicked(MouseEvent e) {
            if (e.getClickCount() != 2 || !SwingUtilities.isLeftMouseButton(e)) return;
            int r = table.rowAtPoint(e.getPoint());
            int c = table.columnAtPoint(e.getPoint());
            if (r >= 0 && c >= 0 && !rows.isCellEditable(r, c)) open(r, c);
          }
        });
    installPopup(table, false, this::cellMenu);
    installPopup(numbers, true, this::cellMenu);
    // The "#" heading selects the whole table (then Ctrl+C or its menu copies it).
    var corner = numbers.getTableHeader();
    corner.setToolTipText("Select the whole table");
    corner.addMouseListener(
        new MouseAdapter() {
          @Override
          public void mousePressed(MouseEvent e) {
            if (e.isPopupTrigger()) cornerMenu(e);
            else if (SwingUtilities.isLeftMouseButton(e)) selectAll();
          }

          @Override
          public void mouseReleased(MouseEvent e) {
            if (e.isPopupTrigger()) cornerMenu(e);
          }

          private void cornerMenu(MouseEvent e) {
            selectAll();
            show(tableMenu(), corner, e.getX(), e.getY());
          }
        });
    nested.setToolTipText("Also list elements in nested packages");
    nested.addActionListener(
        e -> {
          if (!updating && spec != null)
            change("Include nested elements", spec.withScope(spec.scope(), nested.isSelected()));
        });
    subtypes.setToolTipText(
        "Also list elements whose type specializes a row type (e.g. activities in a class table)");
    subtypes.addActionListener(
        e -> {
          if (!updating && spec != null)
            change("Include subtypes", spec.withSubtypes(subtypes.isSelected()));
        });
    var toolbar = toolbarRow();
    toolbar.add(new JLabel("Scope:"));
    toolbar.add(scope);
    toolbar.add(nested);
    toolbar.add(new JLabel("Types:"));
    toolbar.add(types);
    toolbar.add(subtypes);
    toolbar.add(button("Columns…", "Add, remove and order the columns", this::editColumns));
    var scroll = new JScrollPane(table);
    numbers.install(scroll);
    scroll
        .getViewport()
        .addComponentListener(
            new java.awt.event.ComponentAdapter() {
              @Override
              public void componentResized(java.awt.event.ComponentEvent e) {
                fillViewport();
              }
            });
    add(scroll);
    refresh();
  }

  @Override
  boolean refresh() {
    var d = diagram().orElse(null);
    var type = type().orElse(null);
    if (d == null || type == null) return false;
    updating = true;
    try {
      var selected = selectedItems();
      spec = ViewSpecs.table(d, type);
      var owner = spec.scopeOr(d.ownerId());
      scope.setText(scopeLabel(owner));
      nested.setSelected(spec.recursive());
      types.setText(typesLabel(spec.rowTypes()));
      subtypes.setSelected(spec.subtypes());
      var q = query();
      rows.reset(q, spec, q.rows(owner, spec.recursive(), spec.rowTypes(), spec.subtypes()));
      summary.setText(rows.items.size() + (rows.items.size() == 1 ? " row" : " rows"));
      for (var id : selected) reveal(id);
    } finally {
      updating = false;
    }
    return true;
  }

  @Override
  List<UUID> selectedItems() {
    var ids = new ArrayList<UUID>();
    for (int r : table.getSelectedRows())
      if (r < rows.items.size()) ids.add(rows.items.get(r).id());
    return ids;
  }

  @Override
  void reveal(UUID item) {
    for (int r = 0; r < rows.items.size(); r++)
      if (rows.items.get(r).id().equals(item)) {
        table.addRowSelectionInterval(r, r);
        if (table.getColumnCount() > 0)
          table.setColumnSelectionInterval(0, table.getColumnCount() - 1);
        table.scrollRectToVisible(table.getCellRect(r, 0, true));
      }
  }

  TableSpec spec() {
    return spec;
  }

  // ------------------------------------------------------------------ configuration

  void change(String label, TableSpec next) {
    if (!run(label, List.of(SetViewSpec.of(diagramId, next)))) refresh();
  }

  void chooseScope() {
    var chosen = pickScope("Table Scope");
    if (chosen != null) change("Change table scope", spec.withScope(chosen, spec.recursive()));
  }

  void chooseTypes() {
    var chosen = pickTypes("Row Types", elementTypes(), spec.rowTypes());
    if (chosen != null) change("Change row types", spec.withRowTypes(chosen));
  }

  void editColumns() {
    var next = new ColumnsEditor(this, spec).edit();
    if (next != null && !next.equals(spec.columns()))
      change("Change columns", spec.withColumns(next));
  }

  private void open(int row, int column) {
    var item = rows.items.get(row);
    var c = spec.columns().get(column);
    switch (c) {
      case Column.Related r ->
          query().related(item, r.relationship(), r.outgoing()).stream()
              .findFirst()
              .ifPresent(i -> host.navigate(i.id()));
      case Column.Property p -> {
        if (env().value(snapshot(), item, p.key()).orElse(null) instanceof Value.Ref ref)
          host.navigate(ref.target());
        else host.navigate(item.id());
      }
      case Column.Custom ignored -> host.navigate(item.id());
    }
  }

  // ------------------------------------------------------------------ context menu

  /**
   * The context menu of a cell, or of a row number when {@code column} is -1: Find for the row
   * element and for the elements the cell shows, editing for cells edited in place, and copying.
   */
  /** Selects every cell, so Ctrl+C copies the whole table. */
  void selectAll() {
    if (table.isEditing()) table.getCellEditor().stopCellEditing();
    table.selectAll();
    table.requestFocusInWindow();
  }

  /** The whole table as tab-separated text, its headings first, for pasting into a spreadsheet. */
  String tableText() {
    var lines = new ArrayList<String>();
    lines.add(String.join("\t", spec.columns().stream().map(Column::label).toList()));
    for (var line : rows.texts) lines.add(String.join("\t", line));
    return String.join("\n", lines);
  }

  /** The context menu of the "#" heading. */
  JPopupMenu tableMenu() {
    var menu = new JPopupMenu();
    menu.add(menuItem("Select All", this::selectAll));
    menu.add(copyItem("Copy Table", tableText()));
    return menu;
  }

  JPopupMenu cellMenu(int row, int column) {
    var menu = new JPopupMenu();
    if (row < 0 || row >= rows.items.size()) return menu;
    var item = rows.items.get(row);
    if (column < 0) {
      menu.add(findItem(item.id()));
      menu.addSeparator();
      menu.add(copyItem("Copy Row", String.join("\t", rows.texts.get(row))));
      return menu;
    }
    var c = spec.columns().get(column);
    var shown = new LinkedHashSet<UUID>();
    switch (c) {
      case Column.Related r ->
          query().related(item, r.relationship(), r.outgoing()).forEach(i -> shown.add(i.id()));
      case Column.Property p ->
          env().value(snapshot(), item, p.key()).ifPresent(v -> references(v, shown));
      case Column.Custom ignored -> {}
    }
    shown.remove(item.id());
    shown.removeIf(id -> snapshot().item(id).isEmpty() && !snapshot().diagrams().containsKey(id));
    addFindItems(menu, shown, c.label());
    menu.add(findItem(item.id()));
    if (rows.isCellEditable(row, column)) {
      menu.addSeparator();
      menu.add(menuItem("Edit Cell", () -> edit(row, column)));
      if (c instanceof Column.Custom)
        menu.add(menuItem("Clear Cell", () -> rows.setValueAt("", row, column)))
            .setEnabled(!rows.getValueAt(row, column).toString().isEmpty());
    }
    menu.addSeparator();
    menu.add(copyItem("Copy", rows.getValueAt(row, column).toString()));
    return menu;
  }

  private static void references(Value value, Set<UUID> into) {
    switch (value) {
      case Value.Ref ref -> into.add(ref.target());
      case Value.Many many -> many.values().forEach(v -> references(v, into));
      default -> {}
    }
  }

  private void edit(int row, int column) {
    int view = table.convertColumnIndexToView(column);
    table.changeSelection(row, view, false, false);
    if (table.editCellAt(row, view) && table.getEditorComponent() != null)
      table.getEditorComponent().requestFocusInWindow();
  }

  // ------------------------------------------------------------------ model

  /** The editable property of a cell, or null if it is not edited in place. */
  PropertyDescriptor editable(Item item, Column column) {
    if (!(column instanceof Column.Property p)) return null;
    var d = env().property(item.stereotype(), p.key()).orElse(null);
    if (d == null || d.derived() || d.many()) return null;
    if (d.type() instanceof ValueType.Primitive || d.type() instanceof ValueType.Enumeration)
      return d;
    return null;
  }

  // ------------------------------------------------------------------ column widths

  private static final int MIN_FIT = 60;
  private static final int MAX_FIT = 400;
  private static final int FIT_ROWS = 200;

  /** The last column's own width, before it was widened to fill the viewport; -1 when unknown. */
  private int lastNatural = -1;

  private boolean filling;

  /** Sizes each column to its header and (the first rows of) its contents, then fills. */
  private void fitColumns() {
    var model = table.getColumnModel();
    filling = true;
    try {
      for (int c = 0; c < model.getColumnCount(); c++) {
        var column = model.getColumn(c);
        var header =
            column.getHeaderRenderer() != null
                ? column.getHeaderRenderer()
                : table.getTableHeader().getDefaultRenderer();
        int width =
            header
                .getTableCellRendererComponent(table, column.getHeaderValue(), false, false, -1, c)
                .getPreferredSize()
                .width;
        for (int r = 0; r < Math.min(table.getRowCount(), FIT_ROWS); r++)
          width =
              Math.max(
                  width,
                  table
                      .prepareRenderer(table.getCellRenderer(r, c), r, c)
                      .getPreferredSize()
                      .width);
        column.setPreferredWidth(
            Math.clamp(width + table.getIntercellSpacing().width + 8, MIN_FIT, MAX_FIT));
      }
    } finally {
      filling = false;
    }
    lastNatural = -1;
    fillViewport();
  }

  /**
   * Widens the last column so the columns span the viewport, or shrinks it back to its own width
   * when the viewport gets smaller; a table wider than the viewport scrolls instead.
   */
  private void fillViewport() {
    var model = table.getColumnModel();
    int count = model.getColumnCount();
    if (count == 0 || !(table.getParent() instanceof JViewport viewport)) return;
    var last = model.getColumn(count - 1);
    if (lastNatural < 0) lastNatural = last.getPreferredWidth();
    int others = 0;
    for (int c = 0; c < count - 1; c++) others += model.getColumn(c).getPreferredWidth();
    int width = Math.max(lastNatural, viewport.getWidth() - others);
    if (width == last.getPreferredWidth()) return;
    filling = true;
    try {
      last.setPreferredWidth(width);
      last.setWidth(width);
    } finally {
      filling = false;
    }
  }

  final class Rows extends AbstractTableModel {
    final List<Item> items = new ArrayList<>();
    private final List<List<String>> texts = new ArrayList<>();
    private TableSpec spec;

    void reset(dev.architect.profiles.views.ViewQuery q, TableSpec spec, List<Item> rows) {
      var structure = this.spec == null || !this.spec.columns().equals(spec.columns());
      this.spec = spec;
      items.clear();
      items.addAll(rows);
      texts.clear();
      for (var item : rows) {
        var line = new ArrayList<String>();
        for (var c : spec.columns()) line.add(q.text(spec, item, c));
        texts.add(line);
      }
      if (structure) {
        fireTableStructureChanged();
        installEditors();
        fitColumns();
      } else fireTableDataChanged();
    }

    private void installEditors() {
      // A user resize (JTable copies it into the preferred width): the last column keeps the
      // width the user gave it; any other column changes how much space is left to fill.
      for (int c = 0; c < getColumnCount(); c++) {
        var column = table.getColumnModel().getColumn(c);
        column.addPropertyChangeListener(
            e -> {
              if (filling || !"preferredWidth".equals(e.getPropertyName())) return;
              var model = table.getColumnModel();
              if (model.getColumnCount() > 0
                  && model.getColumn(model.getColumnCount() - 1) == column)
                lastNatural = column.getPreferredWidth();
              SwingUtilities.invokeLater(TableEditor.this::fillViewport);
            });
      }
      for (int c = 0; c < getColumnCount(); c++) {
        var column = table.getColumnModel().getColumn(c);
        column.setCellEditor(new CellEditor(c));
      }
    }

    @Override
    public int getRowCount() {
      return items.size();
    }

    @Override
    public int getColumnCount() {
      return spec == null ? 0 : spec.columns().size();
    }

    @Override
    public String getColumnName(int column) {
      return spec.columns().get(column).label();
    }

    @Override
    public Object getValueAt(int row, int column) {
      return texts.get(row).get(column);
    }

    @Override
    public boolean isCellEditable(int row, int column) {
      var c = spec.columns().get(column);
      return c instanceof Column.Custom || editable(items.get(row), c) != null;
    }

    @Override
    public void setValueAt(Object value, int row, int column) {
      var item = items.get(row);
      var c = spec.columns().get(column);
      var text = value == null ? "" : value.toString();
      if (text.equals(getValueAt(row, column))) return;
      if (c instanceof Column.Custom) {
        run("Edit cell", List.of(new SetCustomCell(diagramId, item.id(), c.id(), text)));
        return;
      }
      var d = editable(item, c);
      if (d == null) return;
      Value next;
      try {
        next =
            d.type() instanceof ValueType.Primitive p
                ? ProfileModelForm.parse(p, text)
                : text.isEmpty() ? null : new Value.Literal(text);
      } catch (NumberFormatException e) {
        host.setStatus(c.label() + ": not a " + ((ValueType.Primitive) d.type()).jsonName());
        return;
      }
      run("Set " + d.label(), List.of(new SetValue(item.id(), ValuePath.of(d.key()), next)));
    }
  }

  /** Text, check box or literal choice, by the cell's property type. */
  private final class CellEditor extends AbstractCellEditor
      implements javax.swing.table.TableCellEditor {
    private final int column;
    private JComponent editor;

    CellEditor(int column) {
      this.column = column;
    }

    @Override
    public Object getCellEditorValue() {
      return switch (editor) {
        case JCheckBox b -> String.valueOf(b.isSelected());
        case JComboBox<?> box ->
            box.getSelectedItem() == null ? "" : box.getSelectedItem().toString();
        case JTextField f -> f.getText();
        default -> "";
      };
    }

    @Override
    public java.awt.Component getTableCellEditorComponent(
        JTable t, Object value, boolean selected, int row, int col) {
      var item = rows.items.get(row);
      var d = editable(item, spec.columns().get(column));
      var text = value == null ? "" : value.toString();
      if (d != null && d.type() == ValueType.Primitive.BOOLEAN) {
        var box = new JCheckBox();
        box.setSelected(Boolean.parseBoolean(text));
        box.addActionListener(e -> stopCellEditing());
        editor = box;
      } else if (d != null && d.type() instanceof ValueType.Enumeration en) {
        var options = new ArrayList<String>();
        if (d.lower() == 0) options.add("");
        options.addAll(en.literals());
        var box = new JComboBox<>(options.toArray(String[]::new));
        // Aqua and FlatLaf draw a compact combo box that fits the row with this property.
        box.putClientProperty("JComboBox.isTableCellEditor", Boolean.TRUE);
        box.setSelectedItem(text);
        box.addActionListener(e -> stopCellEditing());
        editor = box;
      } else {
        var field = new JTextField(text);
        // The look and feel's own border (Aqua's focus ring, padding) is taller than a row and
        // cuts off the text; a plain line, as JTable's default editor uses, fits the cell.
        var border = UIManager.getBorder("Table.focusCellHighlightBorder");
        field.setBorder(
            border != null ? border : BorderFactory.createLineBorder(java.awt.Color.GRAY));
        field.addActionListener(e -> stopCellEditing());
        editor = field;
      }
      return editor;
    }
  }
}
