package dev.architect.desktop;

import dev.architect.commands.generic.State;
import dev.architect.model.Diagnostic;
import dev.architect.profiles.Finding;
import dev.architect.profiles.model.Names;
import java.awt.*;
import java.awt.event.*;
import java.util.*;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import javax.swing.*;
import javax.swing.table.AbstractTableModel;

/**
 * The consolidated validation view: reading (storage) diagnostics of the model files and the value,
 * structural and semantic findings of the profile's rules and the generic checks for the current
 * state, in one table that follows every edit. Severity and category are written out, not only
 * colored, and can be filtered. Enter or a double click navigates to the first affected element or
 * diagram that still exists.
 */
public final class ProblemsPanel extends JPanel {
  /** Where a finding comes from. */
  public enum Category {
    STORAGE("Storage"),
    VALUE("Value"),
    STRUCTURAL("Structural"),
    SEMANTIC("Semantic"),
    /** Errors in the unapplied text of an open text view. */
    TEXT("Text");

    final String label;

    Category(String label) {
      this.label = label;
    }

    @Override
    public String toString() {
      return label;
    }
  }

  private record Row(Diagnostic diagnostic, Category category) {}

  private final Rows rows = new Rows();
  private final JTable table = new JTable(rows);
  private final JLabel summary = new JLabel("Not validated");
  private final JComboBox<String> severity =
      new JComboBox<>(new String[] {"Errors and warnings", "Errors only", "Warnings only"});
  private final JComboBox<String> category =
      new JComboBox<>(
          new String[] {"All categories", "Storage", "Value", "Structural", "Semantic", "Text"});
  private final Consumer<UUID> navigate;
  private final Executor validation;
  private State state;
  private List<Diagnostic> storage = List.of();
  private List<Finding> findings = List.of();
  private final Map<UUID, List<Diagnostic>> text = new LinkedHashMap<>();
  private List<Row> all = List.of();

  /** The state whose findings are being computed in the background, or null. */
  private volatile State pending;

  /**
   * Validation runs on a background thread: a full semantic check takes hundreds of milliseconds on
   * a model of a thousand items and would otherwise block the window on every open and edit.
   */
  public ProblemsPanel(Consumer<UUID> navigate) {
    this(navigate, BACKGROUND);
  }

  private static final Executor BACKGROUND =
      Executors.newSingleThreadExecutor(
          r -> {
            var t = new Thread(r, "architect-validation");
            t.setDaemon(true);
            return t;
          });

  ProblemsPanel(Consumer<UUID> navigate, Executor validation) {
    super(new BorderLayout(2, 2));
    this.navigate = navigate;
    this.validation = validation;
    table.getAccessibleContext().setAccessibleName("Problems");
    table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
    table.setFillsViewportHeight(true);
    table.getColumnModel().getColumn(0).setPreferredWidth(70);
    table.getColumnModel().getColumn(1).setPreferredWidth(90);
    table.getColumnModel().getColumn(2).setPreferredWidth(170);
    table.getColumnModel().getColumn(3).setPreferredWidth(480);
    table.getColumnModel().getColumn(4).setPreferredWidth(200);
    severity.getAccessibleContext().setAccessibleName("Show severity");
    category.getAccessibleContext().setAccessibleName("Show category");
    severity.addActionListener(e -> filter());
    category.addActionListener(e -> filter());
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
    var top = new JPanel(new BorderLayout(4, 0));
    top.add(summary, BorderLayout.CENTER);
    var filters = new JPanel(new FlowLayout(FlowLayout.TRAILING, 4, 0));
    filters.add(severity);
    filters.add(category);
    top.add(filters, BorderLayout.EAST);
    add(top, BorderLayout.NORTH);
    add(new JScrollPane(table), BorderLayout.CENTER);
  }

  public JComboBox<String> severityFilter() {
    return severity;
  }

  public JComboBox<String> categoryFilter() {
    return category;
  }

  /** Number of findings shown with the current filters. */
  public int shownCount() {
    return rows.getRowCount();
  }

  /** The category of a finding shown in row {@code row}. */
  public Category category(int row) {
    return rows.get(table.convertRowIndexToModel(row)).category();
  }

  public JTable table() {
    return table;
  }

  public String summary() {
    return summary.getText();
  }

  /**
   * Shows the findings of {@code newState} together with {@code storage}, the reading diagnostics
   * of the model files; null clears the view.
   */
  public void show(State newState, List<Diagnostic> storage) {
    state = newState;
    this.storage = storage;
    if (newState == null) {
      pending = null;
      findings = List.of();
      text.clear();
      all = List.of();
      filter();
      summary.setText("No model open");
      return;
    }
    var cached = newState.cachedFindings();
    if (cached.isPresent()) {
      pending = null;
      display(newState, cached.get());
      return;
    }
    // Until validation finishes, the previous findings stay listed with the new storage rows.
    pending = newState;
    summary.setText("Checking the model (revision " + newState.revision() + ")…");
    validation.execute(
        () -> {
          if (pending != newState) return;
          try (var t = dev.architect.storage.Trace.Stats.start("validation (background)")) {
            newState.findings();
          } catch (RuntimeException e) {
            SwingUtilities.invokeLater(
                () -> {
                  if (state == newState) summary.setText("Validation failed: " + e.getMessage());
                });
            return;
          }
          SwingUtilities.invokeLater(
              () -> {
                if (state == newState && pending == newState) {
                  pending = null;
                  display(newState, newState.findings());
                }
              });
        });
  }

  /**
   * Waits until every background validation queued so far has run, for tests and benchmarks that
   * count the model loads an action causes (validation resolves references to other models).
   */
  static void awaitBackground() throws InterruptedException {
    var done = new java.util.concurrent.CountDownLatch(1);
    BACKGROUND.execute(done::countDown);
    done.await();
  }

  /** Completes a pending validation on the calling (event dispatch) thread; for tests. */
  void awaitFindings() {
    if (state != null && pending == state) {
      pending = null;
      display(state, state.findings());
    }
  }

  /**
   * Lists the diagnostics of the text being edited in the text view {@code view}, replacing its
   * previous ones; an empty list removes them.
   */
  public void showText(UUID view, List<Diagnostic> diagnostics) {
    var before = text.getOrDefault(view, List.of());
    if (diagnostics.isEmpty()) text.remove(view);
    else text.put(view, List.copyOf(diagnostics));
    if (state != null && !before.equals(diagnostics) && pending != state) display(state, findings);
  }

  private void display(State newState, List<Finding> findings) {
    this.findings = findings;
    var list = new ArrayList<Row>();
    for (var d : storage) list.add(new Row(d, Category.STORAGE));
    for (var l : text.values()) for (var d : l) list.add(new Row(d, Category.TEXT));
    for (var f : findings)
      list.add(
          new Row(
              f.diagnostic(),
              switch (f.category()) {
                case VALUE -> Category.VALUE;
                case STRUCTURAL -> Category.STRUCTURAL;
                case SEMANTIC -> Category.SEMANTIC;
              }));
    all = List.copyOf(list);
    filter();
    long errors = all.stream().filter(r -> r.diagnostic().isError()).count();
    summary.setText(
        all.isEmpty()
            ? "No problems (revision " + newState.revision() + ")"
            : errors
                + " error(s), "
                + (all.size() - errors)
                + " warning(s) (revision "
                + newState.revision()
                + (rows.getRowCount() == all.size()
                    ? ""
                    : "; " + rows.getRowCount() + " shown by the filters")
                + "). Enter opens the affected element.");
  }

  private void filter() {
    var shown = new ArrayList<Row>();
    for (var r : all) {
      if (severity.getSelectedIndex() == 1 && !r.diagnostic().isError()) continue;
      if (severity.getSelectedIndex() == 2 && r.diagnostic().isError()) continue;
      if (category.getSelectedIndex() > 0
          && r.category() != Category.values()[category.getSelectedIndex() - 1]) continue;
      shown.add(r);
    }
    rows.set(shown);
  }

  /** Navigates to the selected finding's element. */
  public void openSelected() {
    int row = table.getSelectedRow();
    if (row < 0 || state == null) return;
    for (var id : rows.get(table.convertRowIndexToModel(row)).diagnostic().ids()) {
      var target = target(state, id);
      if (target != null) {
        navigate.accept(target);
        return;
      }
    }
  }

  /**
   * The tree item for an ID in a finding: the item or diagram itself, the item owning a structured
   * member, or the diagram showing a view; null if none exists.
   */
  static UUID target(State state, UUID id) {
    var snapshot = state.snapshot();
    if (snapshot.contains(id) || snapshot.diagrams().containsKey(id)) return id;
    for (var owner : new TreeSet<>(state.index().memberOwners(id)))
      if (snapshot.contains(owner)) return owner;
    var node = snapshot.nodes().get(id);
    if (node != null && snapshot.diagrams().containsKey(node.diagramId())) return node.diagramId();
    var edge = snapshot.edges().get(id);
    if (edge != null && snapshot.diagrams().containsKey(edge.diagramId())) return edge.diagramId();
    return null;
  }

  private final class Rows extends AbstractTableModel {
    private List<Row> list = List.of();

    void set(List<Row> shown) {
      list = List.copyOf(shown);
      fireTableDataChanged();
    }

    Row get(int row) {
      return list.get(row);
    }

    @Override
    public int getRowCount() {
      return list.size();
    }

    @Override
    public int getColumnCount() {
      return 5;
    }

    @Override
    public String getColumnName(int column) {
      return List.of("Severity", "Category", "Code", "Message", "Element").get(column);
    }

    @Override
    public Object getValueAt(int row, int column) {
      var d = list.get(row).diagnostic();
      return switch (column) {
        case 0 -> d.isError() ? "Error" : "Warning";
        case 1 -> list.get(row).category().label;
        case 2 -> d.code();
        case 3 -> d.message();
        default -> {
          if (state == null) yield "";
          for (var id : d.ids()) {
            var target = target(state, id);
            if (target != null) yield Names.describe(state.snapshot(), target);
          }
          yield d.path() == null ? "" : d.path();
        }
      };
    }
  }
}
