package dev.architect.desktop;

import java.awt.Component;
import java.awt.Dimension;
import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;

/**
 * The "#" column of a table: row numbers in the scroll pane's row header, so they stay in view when
 * the table scrolls sideways and are not one of the table's own columns. It shares the table's row
 * selection, so a selected row's number is highlighted; clicking a number selects the whole row
 * (Ctrl and Shift add to the selection, as in the table).
 */
final class RowNumbers extends JTable {
  private final JTable main;

  RowNumbers(JTable main) {
    this.main = main;
    var numbers = new Numbers();
    setModel(numbers);
    main.getModel()
        .addTableModelListener(
            e -> {
              numbers.fireTableDataChanged();
              revalidate();
            });
    setSelectionModel(main.getSelectionModel());
    setFocusable(false);
    setRowHeight(main.getRowHeight());
    main.addPropertyChangeListener("rowHeight", e -> setRowHeight(main.getRowHeight()));
    ViewEditor.gridLines(this);
    getTableHeader().setReorderingAllowed(false);
    getTableHeader().setResizingAllowed(false);
    getTableHeader().setDefaultRenderer(new ViewEditor.HeaderRenderer(SwingConstants.CENTER));
    setDefaultRenderer(Object.class, new NumberRenderer());
    getAccessibleContext().setAccessibleName("Row numbers");
  }

  /** Puts the numbers, and a "#" heading above them, beside the table in {@code scroll}. */
  void install(JScrollPane scroll) {
    scroll.setRowHeaderView(this);
    scroll.setCorner(ScrollPaneConstants.UPPER_LEFT_CORNER, getTableHeader());
  }

  /** Selects whole rows of the table instead of cells of the numbers. */
  @Override
  public void changeSelection(int row, int column, boolean toggle, boolean extend) {
    if (main.isEditing()) main.getCellEditor().stopCellEditing();
    main.changeSelection(row, 0, toggle, extend);
    int n = main.getColumnCount();
    if (n > 0) main.setColumnSelectionInterval(0, n - 1);
    main.requestFocusInWindow();
  }

  @Override
  public Dimension getPreferredScrollableViewportSize() {
    var fm = getFontMetrics(getFont());
    int width = fm.stringWidth(String.valueOf(Math.max(99, main.getRowCount()))) + 16;
    var header =
        getTableHeader()
            .getDefaultRenderer()
            .getTableCellRendererComponent(this, "#", false, false, -1, 0)
            .getPreferredSize()
            .width;
    return new Dimension(
        Math.max(width, header), super.getPreferredScrollableViewportSize().height);
  }

  @Override
  public Dimension getPreferredSize() {
    return new Dimension(
        getPreferredScrollableViewportSize().width, super.getPreferredSize().height);
  }

  private final class Numbers extends AbstractTableModel {
    @Override
    public int getRowCount() {
      return main.getRowCount();
    }

    @Override
    public int getColumnCount() {
      return 1;
    }

    @Override
    public String getColumnName(int column) {
      return "#";
    }

    @Override
    public Object getValueAt(int row, int column) {
      return row + 1;
    }

    @Override
    public boolean isCellEditable(int row, int column) {
      return false;
    }
  }

  /** A number in the header colour, or in the selection colour when its row is selected. */
  private static final class NumberRenderer extends DefaultTableCellRenderer {
    NumberRenderer() {
      setHorizontalAlignment(SwingConstants.RIGHT);
    }

    @Override
    public Component getTableCellRendererComponent(
        JTable table, Object value, boolean selected, boolean focus, int row, int column) {
      super.getTableCellRendererComponent(table, value, selected, false, row, column);
      if (!selected) {
        setBackground(ViewEditor.headerBackground());
        setForeground(table.getForeground());
      }
      setBorder(BorderFactory.createEmptyBorder(0, 4, 0, 6));
      return this;
    }
  }
}
