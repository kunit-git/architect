package dev.architect.desktop;

import java.awt.Component;
import java.awt.Dimension;
import java.awt.KeyboardFocusManager;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.*;
import java.util.function.Function;
import java.util.function.Predicate;
import javax.swing.*;
import javax.swing.table.AbstractTableModel;

/**
 * A read-only table of values of {@code T}, one column per {@link Col}, for dialogs that list
 * records rather than single words. Rows sort by clicking a heading unless sorting is turned off;
 * every method speaks in model order, so callers never convert indices. A checked table leads with
 * a check box column, toggled by clicking it or pressing Space on the selected rows. Enter is left
 * to the dialog's default button.
 */
final class RowTable<T> extends JTable {
  /** A column: its heading and the value it shows for a row. */
  record Col<T>(String heading, Function<? super T, ?> value) {}

  private final List<Col<T>> cols;
  private final boolean checks;
  private final List<T> rows = new ArrayList<>();
  private final BitSet checked = new BitSet();
  private final Model model = new Model();

  RowTable(List<Col<T>> cols, boolean checks) {
    this.cols = List.copyOf(cols);
    this.checks = checks;
    setModel(model);
    setAutoCreateRowSorter(true);
    setFillsViewportHeight(true);
    setShowGrid(false);
    setIntercellSpacing(new Dimension(0, 0));
    getTableHeader().setReorderingAllowed(false);
    getInputMap(WHEN_ANCESTOR_OF_FOCUSED_COMPONENT)
        .put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "none");
    // Tab and Shift+Tab leave the table instead of moving between cells.
    setFocusTraversalKeys(KeyboardFocusManager.FORWARD_TRAVERSAL_KEYS, null);
    setFocusTraversalKeys(KeyboardFocusManager.BACKWARD_TRAVERSAL_KEYS, null);
    ToolTipManager.sharedInstance().registerComponent(this);
    // A row selected before the table is in a scroll pane comes into view once it is shown.
    addHierarchyListener(
        e -> {
          if ((e.getChangeFlags() & java.awt.event.HierarchyEvent.SHOWING_CHANGED) != 0
              && isShowing()
              && getSelectedRow() >= 0)
            SwingUtilities.invokeLater(
                () -> scrollRectToVisible(getCellRect(getSelectedRow(), 0, true)));
        });
    if (checks) {
      Keys.bind(this, KeyEvent.VK_SPACE, 0, "architect-toggle", this::toggleSelected);
      var column = getColumnModel().getColumn(0);
      int width =
          getTableHeader()
                  .getDefaultRenderer()
                  .getTableCellRendererComponent(this, "", false, false, -1, 0)
                  .getPreferredSize()
                  .width
              + 28;
      column.setMinWidth(width);
      column.setMaxWidth(width);
    }
  }

  RowTable(List<Col<T>> cols) {
    this(cols, false);
  }

  /** Replaces the rows; checks are cleared. */
  void setRows(Collection<? extends T> values) {
    rows.clear();
    rows.addAll(values);
    checked.clear();
    model.fireTableDataChanged();
  }

  List<T> rows() {
    return Collections.unmodifiableList(rows);
  }

  /** The selected row in model order, or -1. */
  int selectedIndex() {
    int view = getSelectedRow();
    return view < 0 ? -1 : convertRowIndexToModel(view);
  }

  /** The selected value, or null. */
  T selected() {
    int i = selectedIndex();
    return i < 0 ? null : rows.get(i);
  }

  /** Selects the row at {@code index} in model order and scrolls it into view. */
  void select(int index) {
    if (index < 0 || index >= rows.size()) {
      clearSelection();
      return;
    }
    int view = convertRowIndexToView(index);
    setRowSelectionInterval(view, view);
    scrollRectToVisible(getCellRect(view, 0, true));
  }

  /** Checks exactly the rows that match. */
  void check(Predicate<? super T> which) {
    checked.clear();
    for (int i = 0; i < rows.size(); i++) if (which.test(rows.get(i))) checked.set(i);
    model.fireTableDataChanged();
  }

  boolean isChecked(int index) {
    return checked.get(index);
  }

  void setChecked(int index, boolean on) {
    checked.set(index, on);
    model.fireTableRowsUpdated(index, index);
  }

  /** The checked values, in model order. */
  List<T> checkedValues() {
    var out = new ArrayList<T>();
    for (int i = checked.nextSetBit(0); i >= 0; i = checked.nextSetBit(i + 1)) out.add(rows.get(i));
    return out;
  }

  /** Runs {@code action} when a row is double-clicked. */
  void onDoubleClick(Runnable action) {
    addMouseListener(
        new MouseAdapter() {
          @Override
          public void mouseClicked(MouseEvent e) {
            if (e.getClickCount() == 2 && rowAtPoint(e.getPoint()) >= 0) action.run();
          }
        });
  }

  /** A cell too narrow for its text shows the text in full as its tooltip. */
  @Override
  public String getToolTipText(MouseEvent e) {
    int row = rowAtPoint(e.getPoint());
    int column = columnAtPoint(e.getPoint());
    if (row < 0 || column < 0 || getColumnClass(column) == Boolean.class) return null;
    var cell = prepareRenderer(getCellRenderer(row, column), row, column);
    if (cell.getPreferredSize().width <= getCellRect(row, column, false).width) return null;
    return String.valueOf(getValueAt(row, column));
  }

  /** Takes the keyboard focus when its dialog opens, instead of the dialog's first button. */
  RowTable<T> focusWhenShown() {
    addHierarchyListener(
        e -> {
          if ((e.getChangeFlags() & java.awt.event.HierarchyEvent.SHOWING_CHANGED) != 0
              && isShowing()) {
            var window = SwingUtilities.getWindowAncestor(this);
            if (window == null) return;
            window.addWindowFocusListener(
                new java.awt.event.WindowAdapter() {
                  @Override
                  public void windowGainedFocus(java.awt.event.WindowEvent w) {
                    window.removeWindowFocusListener(this);
                    SwingUtilities.invokeLater(() -> requestFocusInWindow());
                  }
                });
          }
        });
    return this;
  }

  /**
   * Widens each column to its heading and contents and asks the scroll pane for room for them and
   * {@code visibleRows} rows. The last column takes what is left when the dialog grows.
   */
  RowTable<T> fit(int visibleRows) {
    int total = 0;
    for (int c = checks ? 1 : 0; c < getColumnCount(); c++) {
      var header =
          getTableHeader()
              .getDefaultRenderer()
              .getTableCellRendererComponent(this, getColumnName(c), false, false, -1, c);
      int width = header.getPreferredSize().width;
      for (int r = 0; r < Math.min(getRowCount(), 500); r++) {
        Component cell = prepareRenderer(getCellRenderer(r, c), r, c);
        width = Math.max(width, cell.getPreferredSize().width);
      }
      width = Math.min(width + 16, 480);
      getColumnModel().getColumn(c).setPreferredWidth(width);
      total += width;
    }
    if (checks) total += getColumnModel().getColumn(0).getMaxWidth();
    setPreferredScrollableViewportSize(new Dimension(total, visibleRows * getRowHeight()));
    return this;
  }

  private void toggleSelected() {
    var selection = getSelectedRows();
    if (selection.length == 0) return;
    // Like a group of check boxes: if any is clear, check them all; else clear them all.
    boolean on = false;
    for (int view : selection) on |= !checked.get(convertRowIndexToModel(view));
    for (int view : selection) checked.set(convertRowIndexToModel(view), on);
    model.fireTableDataChanged();
    for (int view : selection) addRowSelectionInterval(view, view);
  }

  private final class Model extends AbstractTableModel {
    @Override
    public int getRowCount() {
      return rows.size();
    }

    @Override
    public int getColumnCount() {
      return cols.size() + (checks ? 1 : 0);
    }

    @Override
    public String getColumnName(int column) {
      return checks && column == 0 ? "" : cols.get(column - (checks ? 1 : 0)).heading();
    }

    @Override
    public Class<?> getColumnClass(int column) {
      return checks && column == 0 ? Boolean.class : Object.class;
    }

    @Override
    public boolean isCellEditable(int row, int column) {
      return checks && column == 0;
    }

    @Override
    public Object getValueAt(int row, int column) {
      if (checks && column == 0) return checked.get(row);
      var value = cols.get(column - (checks ? 1 : 0)).value().apply(rows.get(row));
      return value == null ? "" : value;
    }

    @Override
    public void setValueAt(Object value, int row, int column) {
      if (checks && column == 0) {
        checked.set(row, Boolean.TRUE.equals(value));
        fireTableCellUpdated(row, column);
      }
    }
  }
}
