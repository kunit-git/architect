package dev.architect.desktop;

import dev.architect.commands.ModelState;
import dev.architect.model.*;
import java.awt.*;
import java.awt.event.*;
import java.util.*;
import java.util.List;
import java.util.function.Consumer;
import javax.swing.*;
import javax.swing.table.AbstractTableModel;

/**
 * Validation findings of the current model state. Severity is written out, not only colored. Enter
 * or a double click navigates to the first affected element or diagram that still exists.
 */
public final class ProblemsPanel extends JPanel {
  private final Rows rows = new Rows();
  private final JTable table = new JTable(rows);
  private final JLabel summary = new JLabel("Not validated");
  private final Consumer<UUID> navigate;
  private ModelState state;

  public ProblemsPanel(Consumer<UUID> navigate) {
    super(new BorderLayout(2, 2));
    this.navigate = navigate;
    table.getAccessibleContext().setAccessibleName("Problems");
    table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
    table.setFillsViewportHeight(true);
    table.getColumnModel().getColumn(0).setPreferredWidth(70);
    table.getColumnModel().getColumn(1).setPreferredWidth(160);
    table.getColumnModel().getColumn(2).setPreferredWidth(520);
    table.getColumnModel().getColumn(3).setPreferredWidth(200);
    table.addMouseListener(
        new MouseAdapter() {
          @Override
          public void mouseClicked(MouseEvent e) {
            if (e.getClickCount() == 2) openSelected();
          }
        });
    table
        .getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT)
        .put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "architect-open");
    table
        .getActionMap()
        .put(
            "architect-open",
            new AbstractAction() {
              @Override
              public void actionPerformed(ActionEvent e) {
                openSelected();
              }
            });
    add(summary, BorderLayout.NORTH);
    add(new JScrollPane(table), BorderLayout.CENTER);
  }

  public JTable table() {
    return table;
  }

  public String summary() {
    return summary.getText();
  }

  /** Shows findings for {@code newState}; null clears the view. */
  public void show(ModelState newState, List<Diagnostic> diagnostics) {
    state = newState;
    rows.set(newState == null ? List.of() : diagnostics);
    if (newState == null) {
      summary.setText("No model open");
      return;
    }
    long errors = diagnostics.stream().filter(Diagnostic::isError).count();
    summary.setText(
        diagnostics.isEmpty()
            ? "No problems (revision " + newState.revision() + ")"
            : errors
                + " error(s), "
                + (diagnostics.size() - errors)
                + " warning(s) (revision "
                + newState.revision()
                + "). Enter opens the affected element.");
  }

  /** Navigates to the selected finding's element. */
  public void openSelected() {
    int row = table.getSelectedRow();
    if (row < 0 || state == null) return;
    for (var id : rows.get(table.convertRowIndexToModel(row)).ids()) {
      var target = target(state, id);
      if (target != null) {
        navigate.accept(target);
        return;
      }
    }
  }

  /**
   * The tree item for an ID in a finding: the element or diagram itself, the association owning an
   * end, or the diagram showing a view; null if none exists.
   */
  static UUID target(ModelState state, UUID id) {
    var snapshot = state.snapshot();
    if (snapshot.elements().containsKey(id) || snapshot.diagrams().containsKey(id)) return id;
    var association = state.index().associationOfEnd(id);
    if (association.isPresent()) return association.get();
    var node = snapshot.nodes().get(id);
    if (node != null && snapshot.diagrams().containsKey(node.diagramId())) return node.diagramId();
    var edge = snapshot.edges().get(id);
    if (edge != null && snapshot.diagrams().containsKey(edge.diagramId())) return edge.diagramId();
    return null;
  }

  private final class Rows extends AbstractTableModel {
    private List<Diagnostic> list = List.of();

    void set(List<Diagnostic> diagnostics) {
      list = List.copyOf(diagnostics);
      fireTableDataChanged();
    }

    Diagnostic get(int row) {
      return list.get(row);
    }

    @Override
    public int getRowCount() {
      return list.size();
    }

    @Override
    public int getColumnCount() {
      return 4;
    }

    @Override
    public String getColumnName(int column) {
      return List.of("Severity", "Code", "Message", "Element").get(column);
    }

    @Override
    public Object getValueAt(int row, int column) {
      var d = list.get(row);
      return switch (column) {
        case 0 -> d.isError() ? "Error" : "Warning";
        case 1 -> d.code();
        case 2 -> d.message();
        default -> {
          if (state == null) yield "";
          for (var id : d.ids()) {
            var target = target(state, id);
            if (target != null) yield ModelActions.displayName(state, target);
          }
          yield d.path() == null ? "" : d.path();
        }
      };
    }
  }
}
