package dev.architect.desktop;

import dev.architect.commands.generic.CreateConnection;
import dev.architect.commands.generic.DeleteItems;
import dev.architect.commands.generic.SetViewSpec;
import dev.architect.model.generic.StereotypeId;
import dev.architect.profiles.views.MatrixSpec;
import dev.architect.profiles.views.ViewQuery;
import dev.architect.profiles.views.ViewSpecs;
import java.awt.*;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.AffineTransform;
import java.util.*;
import java.util.List;
import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.TableCellRenderer;

/**
 * A matrix: row elements down the side, column elements across the top, and a mark where a shown
 * relationship goes from the row element to the column element. Clicking an empty cell (or Space)
 * creates the relationship; clicking a marked one deletes its relationships after confirmation.
 */
final class MatrixEditor extends ViewEditor {
  static final String MARK = "✓";
  final JTable table;
  private final Cells cells = new Cells();
  private final JButton rowScope = button("", "The package of the row elements", () -> scope(true));
  private final JButton rowTypes = button("", "The row element types", () -> types(true));
  private final JCheckBox rowNested = new JCheckBox("nested");
  private final JButton columnScope =
      button("", "The package of the column elements", () -> scope(false));
  private final JButton columnTypes = button("", "The column element types", () -> types(false));
  private final JCheckBox columnNested = new JCheckBox("nested");
  private final JButton relationships =
      button(
          "", "The relationships shown; a new cell creates the first", this::chooseRelationships);
  private MatrixSpec spec;
  private boolean updating;

  MatrixEditor(ModelHost host, UUID diagramId) {
    super(host, diagramId);
    table = new JTable(cells);
    table.setCellSelectionEnabled(true);
    table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
    table.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);
    table.getTableHeader().setReorderingAllowed(false);
    table.getTableHeader().setDefaultRenderer(new HeaderRenderer(SwingConstants.LEADING));
    gridLines(table);
    table.setRowHeight(Math.max(table.getRowHeight(), 22));
    var centered = new DefaultTableCellRenderer();
    centered.setHorizontalAlignment(SwingConstants.CENTER);
    table.setDefaultRenderer(Object.class, centered);
    table.addMouseListener(
        new MouseAdapter() {
          @Override
          public void mouseClicked(MouseEvent e) {
            int r = table.rowAtPoint(e.getPoint());
            int c = table.columnAtPoint(e.getPoint());
            // Only a plain left click toggles: never the click that opened the context menu.
            if (r < 0 || c < 0 || !SwingUtilities.isLeftMouseButton(e) || popupGesture()) return;
            if (c == 0) selected(cells.grid.rows().get(r).id());
            else if (e.getClickCount() == 1) toggle(r, c - 1);
          }
        });
    installPopup(table, false, this::cellMenu);
    table
        .getTableHeader()
        .addMouseListener(
            new MouseAdapter() {
              @Override
              public void mousePressed(MouseEvent e) {
                popup(e);
              }

              @Override
              public void mouseReleased(MouseEvent e) {
                popup(e);
              }

              private void popup(MouseEvent e) {
                if (!e.isPopupTrigger()) return;
                int c = table.columnAtPoint(e.getPoint());
                if (c > 0) show(headerMenu(c), table.getTableHeader(), e.getX(), e.getY());
              }
            });
    table
        .getInputMap(JComponent.WHEN_FOCUSED)
        .put(KeyStroke.getKeyStroke(KeyEvent.VK_SPACE, 0), "toggleRelationship");
    table
        .getActionMap()
        .put(
            "toggleRelationship",
            new AbstractAction() {
              @Override
              public void actionPerformed(java.awt.event.ActionEvent e) {
                int r = table.getSelectedRow();
                int c = table.getSelectedColumn();
                if (r >= 0 && c > 0) toggle(r, c - 1);
              }
            });
    rowNested.addActionListener(e -> nested(true));
    columnNested.addActionListener(e -> nested(false));
    var toolbar = toolbarRow();
    toolbar.add(new JLabel("Rows:"));
    toolbar.add(rowTypes);
    toolbar.add(new JLabel("in"));
    toolbar.add(rowScope);
    toolbar.add(rowNested);
    toolbar = toolbarRow();
    toolbar.add(new JLabel("Columns:"));
    toolbar.add(columnTypes);
    toolbar.add(new JLabel("in"));
    toolbar.add(columnScope);
    toolbar.add(columnNested);
    toolbar = toolbarRow();
    toolbar.add(new JLabel("Relationship:"));
    toolbar.add(relationships);
    add(new JScrollPane(table));
    refresh();
  }

  @Override
  boolean refresh() {
    var d = diagram().orElse(null);
    var type = type().orElse(null);
    if (d == null || type == null) return false;
    updating = true;
    try {
      spec = ViewSpecs.matrix(d, type);
      rowScope.setText(scopeLabel(spec.rows().scopeOr(d.ownerId())));
      rowTypes.setText(typesLabel(spec.rows().types()));
      rowNested.setSelected(spec.rows().recursive());
      columnScope.setText(scopeLabel(spec.columns().scopeOr(d.ownerId())));
      columnTypes.setText(typesLabel(spec.columns().types()));
      columnNested.setSelected(spec.columns().recursive());
      relationships.setText(
          spec.relationships().isEmpty()
              ? "(none)"
              : String.join(", ", spec.relationships().stream().map(this::typeLabel).toList()));
      var grid = query().matrix(spec, d.ownerId());
      cells.reset(grid);
      int marked = 0;
      for (var r : grid.rows())
        for (var c : grid.columns()) if (!grid.at(r.id(), c.id()).isEmpty()) marked++;
      summary.setText(
          grid.rows().size()
              + " × "
              + grid.columns().size()
              + ", "
              + marked
              + (marked == 1 ? " relationship" : " relationships"));
    } finally {
      updating = false;
    }
    return true;
  }

  @Override
  List<UUID> selectedItems() {
    int r = table.getSelectedRow();
    int c = table.getSelectedColumn();
    if (r < 0 || r >= cells.grid.rows().size()) return List.of();
    if (c <= 0) return List.of(cells.grid.rows().get(r).id());
    var at = cells.grid.at(cells.grid.rows().get(r).id(), cells.grid.columns().get(c - 1).id());
    return at.isEmpty() ? List.of(cells.grid.rows().get(r).id()) : at;
  }

  @Override
  void reveal(UUID item) {
    for (int r = 0; r < cells.grid.rows().size(); r++)
      if (cells.grid.rows().get(r).id().equals(item)) {
        table.changeSelection(r, 0, false, false);
        return;
      }
  }

  MatrixSpec spec() {
    return spec;
  }

  ViewQuery.Grid grid() {
    return cells.grid;
  }

  // ------------------------------------------------------------------ context menu

  /**
   * The context menu of a cell: Find for its relationships and for the row and column elements, and
   * creating or deleting the relationship. In column 0 (the row labels): Find for the row element.
   */
  JPopupMenu cellMenu(int row, int column) {
    var menu = new JPopupMenu();
    var grid = cells.grid;
    if (row < 0 || row >= grid.rows().size()) return menu;
    var from = grid.rows().get(row);
    if (column <= 0) {
      menu.add(findItem(from.id()));
      return menu;
    }
    var to = grid.columns().get(column - 1);
    var existing = grid.at(from.id(), to.id());
    addFindItems(menu, existing, "Relationships");
    menu.add(findItem(from.id()));
    menu.add(findItem(to.id()));
    menu.addSeparator();
    if (existing.isEmpty()) {
      var relationship = query().creatable(spec.relationships(), from, to).orElse(null);
      var create =
          menuItem(
              relationship == null ? "Create Relationship" : "Create " + typeLabel(relationship),
              () -> toggle(row, column - 1));
      create.setEnabled(relationship != null);
      menu.add(create);
    } else
      menu.add(
          menuItem(
              existing.size() == 1 ? "Delete Relationship" : "Delete Relationships",
              () -> toggle(row, column - 1)));
    return menu;
  }

  /** The context menu of a column heading: Find for the column element. */
  JPopupMenu headerMenu(int column) {
    var menu = new JPopupMenu();
    if (column > 0 && column <= cells.grid.columns().size())
      menu.add(findItem(cells.grid.columns().get(column - 1).id()));
    return menu;
  }

  // ------------------------------------------------------------------ editing

  /** Creates the relationship of an empty cell, or deletes those of a marked one. */
  void toggle(int row, int column) {
    var grid = cells.grid;
    var from = grid.rows().get(row);
    var to = grid.columns().get(column);
    var existing = grid.at(from.id(), to.id());
    if (existing.isEmpty()) {
      var relationship = query().creatable(spec.relationships(), from, to).orElse(null);
      if (relationship == null) {
        host.setStatus(
            "No "
                + String.join(" or ", spec.relationships().stream().map(this::typeLabel).toList())
                + " can go from "
                + label(from.id())
                + " to "
                + label(to.id()));
        return;
      }
      if (run(
          "Create " + typeLabel(relationship),
          List.of(CreateConnection.between(env(), relationship, from.id(), to.id()))))
        host.setStatus(
            "Created "
                + typeLabel(relationship)
                + " from "
                + label(from.id())
                + " to "
                + label(to.id()));
      return;
    }
    var what =
        existing.size() == 1
            ? "the " + relationshipLabel(existing.getFirst())
            : existing.size() + " relationships";
    if (!host.dialogs()
        .confirm(
            "Delete Relationship",
            "Delete " + what + " from " + label(from.id()) + " to " + label(to.id()) + "?")) return;
    run("Delete relationship", List.of(new DeleteItems(Set.copyOf(existing))));
  }

  private String relationshipLabel(UUID id) {
    return snapshot().item(id).map(i -> typeLabel(i.stereotype())).orElse("relationship");
  }

  private void change(String label, MatrixSpec next) {
    if (!run(label, List.of(SetViewSpec.of(diagramId, next)))) refresh();
  }

  void scope(boolean rows) {
    var chosen = pickScope(rows ? "Row Scope" : "Column Scope");
    if (chosen == null) return;
    var axis = rows ? spec.rows() : spec.columns();
    var next = axis.withScope(chosen, axis.recursive());
    change("Change matrix scope", rows ? spec.withRows(next) : spec.withColumns(next));
  }

  void types(boolean rows) {
    var axis = rows ? spec.rows() : spec.columns();
    var chosen = pickTypes(rows ? "Row Types" : "Column Types", elementTypes(), axis.types());
    if (chosen == null) return;
    var next = axis.withTypes(chosen);
    change("Change matrix types", rows ? spec.withRows(next) : spec.withColumns(next));
  }

  private void nested(boolean rows) {
    if (updating || spec == null) return;
    var axis = rows ? spec.rows() : spec.columns();
    var next = axis.withScope(axis.scope(), (rows ? rowNested : columnNested).isSelected());
    change("Include nested elements", rows ? spec.withRows(next) : spec.withColumns(next));
  }

  void chooseRelationships() {
    var chosen =
        pickTypes("Relationships", relationshipTypes(), new TreeSet<>(spec.relationships()));
    if (chosen == null) return;
    // Keep the current order, so the relationship a new cell creates stays the same.
    var ordered = new ArrayList<StereotypeId>();
    for (var r : spec.relationships()) if (chosen.contains(r)) ordered.add(r);
    for (var r : chosen) if (!ordered.contains(r)) ordered.add(r);
    change("Change matrix relationships", spec.withRelationships(ordered));
  }

  // ------------------------------------------------------------------ table model

  final class Cells extends AbstractTableModel {
    ViewQuery.Grid grid = new ViewQuery.Grid(List.of(), List.of(), Map.of());

    void reset(ViewQuery.Grid next) {
      var structure = !next.columns().equals(grid.columns());
      grid = next;
      if (structure) {
        fireTableStructureChanged();
        var header = new VerticalHeader();
        for (int c = 0; c < getColumnCount(); c++) {
          var column = table.getColumnModel().getColumn(c);
          if (c == 0) {
            column.setPreferredWidth(200);
            column.setCellRenderer(new DefaultTableCellRenderer());
          } else {
            column.setHeaderRenderer(header);
            column.setPreferredWidth(28);
          }
        }
      } else fireTableDataChanged();
    }

    @Override
    public int getRowCount() {
      return grid.rows().size();
    }

    @Override
    public int getColumnCount() {
      return grid.columns().size() + 1;
    }

    @Override
    public String getColumnName(int column) {
      return column == 0 ? "" : label(grid.columns().get(column - 1).id());
    }

    @Override
    public Object getValueAt(int row, int column) {
      var r = grid.rows().get(row);
      if (column == 0) return label(r.id());
      var n = grid.at(r.id(), grid.columns().get(column - 1).id()).size();
      return n == 0 ? "" : n == 1 ? MARK : MARK + n;
    }
  }

  /** Column headings written bottom to top, so many narrow columns fit. */
  private static final class VerticalHeader extends JComponent implements TableCellRenderer {
    private String text = "";

    VerticalHeader() {
      setBorder(UIManager.getBorder("TableHeader.cellBorder"));
      setFont(UIManager.getFont("TableHeader.font"));
      setOpaque(true);
    }

    @Override
    public Color getBackground() {
      return headerBackground();
    }

    @Override
    public Component getTableCellRendererComponent(
        JTable table, Object value, boolean selected, boolean focus, int row, int column) {
      text = value == null ? "" : value.toString();
      setToolTipText(text);
      return this;
    }

    @Override
    public Dimension getPreferredSize() {
      var fm = getFontMetrics(getFont());
      return new Dimension(fm.getHeight() + 6, Math.min(160, fm.stringWidth(text) + 12));
    }

    @Override
    protected void paintComponent(Graphics g) {
      var g2 = (Graphics2D) g.create();
      g2.setColor(getBackground());
      g2.fillRect(0, 0, getWidth(), getHeight());
      g2.setRenderingHint(
          RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
      g2.setColor(UIManager.getColor("TableHeader.foreground"));
      var fm = g2.getFontMetrics(getFont());
      g2.setFont(getFont());
      var at = new AffineTransform();
      at.translate((getWidth() + fm.getAscent() - fm.getDescent()) / 2.0, getHeight() - 6);
      at.rotate(-Math.PI / 2);
      g2.transform(at);
      g2.drawString(text, 0, 0);
      g2.dispose();
    }
  }
}
