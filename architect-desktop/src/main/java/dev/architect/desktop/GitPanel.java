package dev.architect.desktop;

import dev.architect.commands.generic.State;
import dev.architect.git.*;
import dev.architect.git.RepositoryStatus.FileStatus;
import dev.architect.profiles.model.Names;
import java.awt.*;
import java.awt.event.*;
import java.util.*;
import java.util.List;
import java.util.function.Consumer;
import javax.swing.*;
import javax.swing.table.AbstractTableModel;

/**
 * The repository view of the open model: branch and operation in progress (with what base, ours and
 * theirs mean in it), every changed file with the element or diagram it stores, and explicit stage,
 * commit and conflict resolution actions. Files outside the model are listed separately and never
 * staged by these actions. Enter or a double click on a model file shows its element.
 */
public final class GitPanel extends JPanel {
  private record Row(FileStatus file, boolean model) {}

  private final GitActions git;
  private final Consumer<UUID> navigate;
  private final JLabel branch = new JLabel("No model open");
  private final JTextArea operation = new JTextArea(1, 40);
  private final Rows rows = new Rows();
  private final JTable table = new JTable(rows);
  private final JButton refresh = new JButton("Refresh");
  private final JButton stage = new JButton("Stage model changes");
  private final JButton unstage = new JButton("Unstage");
  private final JButton commit = new JButton("Commit…");
  private final JButton resolve = new JButton("Resolve conflicts…");
  private State state;
  private RepositoryStatus status;
  private final WhenShown deferred = new WhenShown(this, this::refresh);

  public GitPanel(GitActions git, Consumer<UUID> navigate) {
    super(new BorderLayout(2, 2));
    this.git = git;
    this.navigate = navigate;
    branch.getAccessibleContext().setAccessibleName("Repository");
    operation.setEditable(false);
    operation.setOpaque(false);
    operation.getAccessibleContext().setAccessibleName("Operation in progress");
    table.getAccessibleContext().setAccessibleName("Changed files");
    table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
    table.setFillsViewportHeight(true);
    table.getColumnModel().getColumn(0).setPreferredWidth(90);
    table.getColumnModel().getColumn(1).setPreferredWidth(60);
    table.getColumnModel().getColumn(2).setPreferredWidth(260);
    table.getColumnModel().getColumn(3).setPreferredWidth(420);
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
    refresh.setMnemonic(KeyEvent.VK_R);
    stage.setMnemonic(KeyEvent.VK_S);
    unstage.setMnemonic(KeyEvent.VK_N);
    commit.setMnemonic(KeyEvent.VK_C);
    resolve.setMnemonic(KeyEvent.VK_L);
    refresh.addActionListener(e -> refresh());
    stage.addActionListener(e -> after(git.stageModelChanges()));
    unstage.addActionListener(e -> after(git.unstageModelChanges()));
    commit.addActionListener(e -> after(git.commit()));
    resolve.addActionListener(e -> git.resolveOpenModel());
    var top = new JPanel(new BorderLayout(4, 0));
    var text = new JPanel(new BorderLayout());
    text.add(branch, BorderLayout.NORTH);
    text.add(operation, BorderLayout.CENTER);
    top.add(text, BorderLayout.CENTER);
    var buttons = new JPanel(new FlowLayout(FlowLayout.TRAILING, 4, 0));
    for (var b : List.of(refresh, stage, unstage, commit, resolve)) buttons.add(b);
    top.add(buttons, BorderLayout.EAST);
    add(top, BorderLayout.NORTH);
    add(new JScrollPane(table), BorderLayout.CENTER);
    update();
  }

  private void after(boolean changed) {
    refresh();
  }

  public JTable table() {
    deferred.flush();
    return table;
  }

  public String branchText() {
    deferred.flush();
    return branch.getText();
  }

  public String operationText() {
    deferred.flush();
    return operation.getText();
  }

  /** The repository status last shown, or null. */
  public RepositoryStatus status() {
    deferred.flush();
    return status;
  }

  public JButton resolveButton() {
    deferred.flush();
    return resolve;
  }

  public JButton commitButton() {
    deferred.flush();
    return commit;
  }

  /** Remembers the model state used to name elements, then reads the repository again. */
  public void show(State newState) {
    state = newState;
    if (state == null) refresh();
    else deferred.request();
  }

  /**
   * Follows an edit: names in the list come from the current state; files did not change. A model
   * that was not shown before (created, recovered) reads the repository.
   */
  public void follow(State newState) {
    boolean opened = state == null && newState != null;
    state = newState;
    if (opened) deferred.request();
    else rows.fireTableDataChanged();
  }

  /** Reads the repository status of the open model. */
  public void refresh() {
    deferred.cancel();
    status = null;
    var repository = git.repository();
    if (state == null) {
      branch.setText("No model open");
      operation.setText("");
    } else if (repository.isEmpty()) {
      branch.setText("The model folder is not in a Git repository (or Git is not installed).");
      operation.setText("");
    } else {
      try {
        status = repository.get().status();
        branch.setText(
            "Branch "
                + status.state().summary()
                + " · "
                + status.modelFiles().size()
                + " model file(s) and "
                + status.otherFiles().size()
                + " other file(s) changed");
        var inputs = status.state().inputs();
        operation.setText(
            inputs == null
                ? status.state().operation() == RepositoryState.Operation.NONE
                    ? ""
                    : status.state().operation().label()
                : String.join("  ·  ", inputs.explanation()));
      } catch (java.io.IOException e) {
        branch.setText("Git status failed: " + e.getMessage());
        operation.setText("");
      }
    }
    update();
  }

  private void update() {
    var list = new ArrayList<Row>();
    if (status != null) {
      for (var f : status.modelFiles()) list.add(new Row(f, true));
      for (var f : status.otherFiles()) list.add(new Row(f, false));
    }
    rows.set(list);
    boolean repo = status != null;
    refresh.setEnabled(state != null);
    stage.setEnabled(repo && !status.unstagedModelFiles().isEmpty());
    unstage.setEnabled(repo && status.modelFiles().stream().anyMatch(FileStatus::staged));
    commit.setEnabled(
        repo
            && (!status.stagedPaths().isEmpty()
                || status.state().operation() == RepositoryState.Operation.MERGE));
    resolve.setEnabled(repo && status.state().inputs() != null && !status.unmerged().isEmpty());
  }

  /** Shows the selected model file's element or diagram in the tree. */
  public void openSelected() {
    int row = table.getSelectedRow();
    if (row < 0 || state == null) return;
    var f = rows.get(table.convertRowIndexToModel(row)).file();
    var target = target(f);
    if (target != null) navigate.accept(target);
  }

  private UUID target(FileStatus f) {
    if (state == null) return null;
    if (f.record() == null)
      return f.modelPath() != null && f.modelPath().startsWith("profiles/")
          ? state.snapshot().modelId()
          : null;
    var ref = f.record();
    var id =
        switch (ref.type()) {
          case ELEMENT, DIAGRAM -> ref.id();
          case NODE, EDGE -> ref.diagramId();
          case MANIFEST -> state.snapshot().modelId();
        };
    return ProblemsPanel.target(state, id);
  }

  private String item(Row r) {
    var f = r.file();
    if (!r.model()) return "(outside the model)";
    if (f.record() == null)
      return f.modelPath() != null && f.modelPath().startsWith("profiles/")
          ? "(profile)"
          : "(model support file)";
    var target = target(f);
    if (target == null) return "(deleted) " + f.record().type().name().toLowerCase(Locale.ROOT);
    var name = Names.describe(state.snapshot(), target);
    if (f.record() == null) return name;
    return switch (f.record().type()) {
      case NODE, EDGE -> "view on " + name;
      default -> name;
    };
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
      return 4;
    }

    @Override
    public String getColumnName(int column) {
      return List.of("Change", "Staged", "Item", "Path").get(column);
    }

    @Override
    public Object getValueAt(int row, int column) {
      var r = list.get(row);
      return switch (column) {
        case 0 -> r.file().description();
        case 1 -> r.file().staged() ? "staged" : "";
        case 2 -> item(r);
        default -> r.file().path();
      };
    }
  }
}
