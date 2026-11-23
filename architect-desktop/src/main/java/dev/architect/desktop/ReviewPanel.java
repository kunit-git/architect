package dev.architect.desktop;

import dev.architect.commands.generic.State;
import dev.architect.git.GenericDiff;
import dev.architect.profiles.model.Snapshot;
import java.awt.*;
import java.awt.event.*;
import java.util.*;
import java.util.List;
import java.util.function.Consumer;
import javax.swing.*;
import javax.swing.table.AbstractTableModel;

/**
 * Semantic review of the open model against a Git revision (HEAD by default): added, deleted and
 * modified items with their changed values, moves, renames and reorders, then presentation changes
 * and the profile version. It compares the current in-memory state, so unsaved edits are included,
 * and follows every edit. Enter or a double click shows the changed element or diagram.
 */
public final class ReviewPanel extends JPanel {
  private final GitActions git;
  private final Consumer<UUID> navigate;
  private final JTextField revision = new JTextField("HEAD", 16);
  private final JButton compare = new JButton("Compare");
  private final JLabel summary = new JLabel("No model open");
  private final Rows rows = new Rows();
  private final JTable table = new JTable(rows);
  private final JTextArea details = new JTextArea(5, 40);
  private State state;
  private String baseRevision;
  private Snapshot base;
  private GenericDiff diff;
  private final WhenShown deferred =
      new WhenShown(
          this,
          () -> {
            if (base == null && state != null) load();
            update();
          });

  public ReviewPanel(GitActions git, Consumer<UUID> navigate) {
    super(new BorderLayout(2, 2));
    this.git = git;
    this.navigate = navigate;
    revision.getAccessibleContext().setAccessibleName("Compare with revision");
    table.getAccessibleContext().setAccessibleName("Changes");
    details.getAccessibleContext().setAccessibleName("Changed properties");
    details.setEditable(false);
    table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
    table.setFillsViewportHeight(true);
    table.getColumnModel().getColumn(0).setPreferredWidth(70);
    table.getColumnModel().getColumn(1).setPreferredWidth(110);
    table.getColumnModel().getColumn(2).setPreferredWidth(300);
    table.getColumnModel().getColumn(3).setPreferredWidth(360);
    table.getSelectionModel().addListSelectionListener(e -> showDetails());
    table.addMouseListener(
        new MouseAdapter() {
          @Override
          public void mouseClicked(MouseEvent e) {
            if (e.getClickCount() == 2) openSelected();
          }
        });
    Keys.bind(table, KeyEvent.VK_ENTER, 0, "architect-open", this::openSelected);
    compare.setMnemonic(KeyEvent.VK_C);
    compare.addActionListener(e -> compare());
    revision.addActionListener(e -> compare());
    var top = new JPanel(new BorderLayout(4, 0));
    top.add(summary, BorderLayout.CENTER);
    var controls = new JPanel(new FlowLayout(FlowLayout.TRAILING, 4, 0));
    var label = new JLabel("Since revision:");
    label.setDisplayedMnemonic(KeyEvent.VK_V);
    label.setLabelFor(revision);
    controls.add(label);
    controls.add(revision);
    controls.add(compare);
    top.add(controls, BorderLayout.EAST);
    add(top, BorderLayout.NORTH);
    var split =
        new JSplitPane(JSplitPane.VERTICAL_SPLIT, new JScrollPane(table), new JScrollPane(details));
    split.setResizeWeight(0.7);
    add(split, BorderLayout.CENTER);
  }

  public JTextField revisionField() {
    return revision;
  }

  public JTable table() {
    deferred.flush();
    return table;
  }

  public String summary() {
    deferred.flush();
    return summary.getText();
  }

  public String detailsText() {
    deferred.flush();
    return details.getText();
  }

  /** The review shown, or null. */
  public GenericDiff diff() {
    deferred.flush();
    return diff;
  }

  /**
   * Follows the current state; the base revision is read again only when it changes. Reading a
   * revision and comparing run only while the panel is shown (or its content is read).
   */
  public void show(State newState) {
    if (newState == null || state == null || !newState.sessionId().equals(state.sessionId())) {
      base = null;
      baseRevision = null;
    }
    state = newState;
    if (state == null) {
      deferred.cancel();
      update();
    } else deferred.request();
  }

  /** Reads the revision in the field again and compares. */
  public void compare() {
    deferred.cancel();
    base = null;
    if (state != null) load();
    update();
  }

  private void load() {
    long start = System.nanoTime();
    var loads = dev.architect.storage.Trace.Loads.mark();
    try {
      read();
    } finally {
      dev.architect.storage.Trace.Stats.record(
          "review › read revision", dev.architect.storage.Trace.ms(start), loads.total());
      dev.architect.storage.Trace.log(
          "review read %s: %.0f ms, model loads %s",
          baseRevision, dev.architect.storage.Trace.ms(start), loads.describe());
    }
  }

  private void read() {
    var text = revision.getText().strip();
    var repository = git.modelRepository();
    baseRevision = text.isEmpty() ? "HEAD" : text;
    if (repository.isEmpty()) {
      summary.setText("The model folder is not in a Git repository (or Git is not installed).");
      return;
    }
    try {
      var load = repository.get().loadGeneric(baseRevision, git.runtime().capabilities());
      if (load.snapshot() == null
          || !load.snapshot().modelId().equals(state.snapshot().modelId())) {
        summary.setText("Revision " + baseRevision + " does not contain this model.");
        return;
      }
      base = load.snapshot();
    } catch (java.io.IOException e) {
      summary.setText(e.getMessage());
    }
  }

  private void update() {
    if (state == null) {
      diff = null;
      summary.setText("No model open");
    } else if (base != null) {
      try (var t = dev.architect.storage.Trace.Stats.start("review › diff")) {
        diff = GenericDiff.between(base, state.snapshot());
      }
      summary.setText("Since " + baseRevision + ": " + diff.summary());
    } else {
      diff = null;
    }
    rows.fireTableDataChanged();
    showDetails();
  }

  private void showDetails() {
    int row = table.getSelectedRow();
    if (diff == null || row < 0) {
      details.setText("");
      return;
    }
    var c = diff.changes().get(row);
    var out = new StringBuilder();
    out.append(kind(c)).append(' ').append(c.recordKind()).append(' ').append(c.label());
    for (var f : c.fields())
      out.append('\n')
          .append(f.path())
          .append(": ")
          .append(f.beforeText())
          .append(" → ")
          .append(f.afterText());
    details.setText(out.toString());
    details.setCaretPosition(0);
  }

  private static String kind(GenericDiff.Change c) {
    return switch (c.kind()) {
      case ADDED -> "Added";
      case DELETED -> "Deleted";
      case MODIFIED -> "Changed";
    };
  }

  /** Shows the selected change's element or diagram in the tree, if it still exists. */
  public void openSelected() {
    int row = table.getSelectedRow();
    if (diff == null || row < 0 || state == null) return;
    var target = diff.changes().get(row).target();
    if (target != null && (target = ProblemsPanel.target(state, target)) != null)
      navigate.accept(target);
  }

  private final class Rows extends AbstractTableModel {
    @Override
    public int getRowCount() {
      return diff == null ? 0 : diff.changes().size();
    }

    @Override
    public int getColumnCount() {
      return 4;
    }

    @Override
    public String getColumnName(int column) {
      return List.of("Change", "Kind", "Item", "Details").get(column);
    }

    @Override
    public Object getValueAt(int row, int column) {
      var c = diff.changes().get(row);
      return switch (column) {
        case 0 -> kind(c);
        case 1 -> c.recordKind();
        case 2 -> c.label();
        default -> {
          var notes = new ArrayList<String>();
          if (c.moved()) notes.add("moved");
          if (c.renamed()) notes.add("renamed");
          if (c.reordered()) notes.add("reordered");
          for (var f : c.fields())
            if (!List.of("ownerId", "properties.name", "order").contains(f.path()))
              notes.add(f.path());
          yield String.join(", ", notes);
        }
      };
    }
  }
}
