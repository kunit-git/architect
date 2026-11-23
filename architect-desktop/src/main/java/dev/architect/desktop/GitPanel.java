package dev.architect.desktop;

import dev.architect.commands.generic.State;
import dev.architect.git.*;
import dev.architect.git.RepositoryStatus.FileStatus;
import dev.architect.profiles.model.Names;
import dev.architect.project.ProjectManifest;
import java.awt.*;
import java.awt.event.*;
import java.nio.file.Path;
import java.util.*;
import java.util.List;
import java.util.function.Consumer;
import javax.swing.*;
import javax.swing.table.AbstractTableModel;

/**
 * The repository view of the window: branch and operation in progress (with what base, ours and
 * theirs mean in it) and every changed file with the element or diagram it stores. In a project the
 * repository is the project's: files are grouped by model (any of the project's models, open or
 * not), the project's own files (project file, profile library) and files outside the project; a
 * model folder with a repository of its own is listed with its changes but cannot be staged here.
 * Outside a project it is the open model's repository, with the files outside the model listed
 * apart.
 *
 * <p>Stage and Unstage act on the selected rows, or on every change of the project (or model) when
 * none is selected; files outside are staged only when selected. Enter or a double click on a model
 * file shows its element, opening its model if needed.
 */
public final class GitPanel extends JPanel {
  enum Kind {
    MODEL,
    PROJECT,
    OUTSIDE,
    SEPARATE
  }

  private record Row(FileStatus file, Kind kind, String group, UUID modelId, String folder) {
    boolean stageable() {
      return kind != Kind.SEPARATE && !file.unmerged() && file.hasUnstagedChange();
    }

    boolean unstageable() {
      return kind != Kind.SEPARATE && file.staged();
    }
  }

  private final GitActions git;
  private final Consumer<UUID> navigate;
  private final JLabel branch = new JLabel("No model open");
  private final JTextArea operation = new JTextArea(1, 40);
  private final Rows rows = new Rows();
  private final JTable table = new JTable(rows);
  private final JButton refresh = new JButton("Refresh");
  private final JButton stage = new JButton("Stage all");
  private final JButton unstage = new JButton("Unstage all");
  private final JButton commit = new JButton("Commit…");
  private final JButton resolve = new JButton("Resolve conflicts…");
  private final JButton initialize = new JButton("Initialize repository");
  private State state;
  private Path scope;
  private RepositoryStatus status;
  private ProjectStatus projectStatus;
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
    table.setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
    table.setFillsViewportHeight(true);
    table.getColumnModel().getColumn(0).setPreferredWidth(90);
    table.getColumnModel().getColumn(1).setPreferredWidth(60);
    table.getColumnModel().getColumn(2).setPreferredWidth(160);
    table.getColumnModel().getColumn(3).setPreferredWidth(240);
    table.getColumnModel().getColumn(4).setPreferredWidth(380);
    table.getSelectionModel().addListSelectionListener(e -> updateButtons());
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
    initialize.setMnemonic(KeyEvent.VK_I);
    stage.setToolTipText("Stage the selected files, or every project or model change");
    unstage.setToolTipText("Unstage the selected files, or every staged project or model file");
    refresh.addActionListener(e -> refresh());
    stage.addActionListener(e -> stage());
    unstage.addActionListener(e -> unstage());
    commit.addActionListener(e -> after(git.commit()));
    resolve.addActionListener(e -> after(git.resolveConflicts()));
    initialize.addActionListener(e -> after(git.initializeRepository() != null));
    var top = new JPanel(new BorderLayout(4, 0));
    var text = new JPanel(new BorderLayout());
    text.add(branch, BorderLayout.NORTH);
    text.add(operation, BorderLayout.CENTER);
    top.add(text, BorderLayout.CENTER);
    var buttons = new JPanel(new FlowLayout(FlowLayout.TRAILING, 4, 0));
    for (var b : List.of(refresh, stage, unstage, commit, resolve, initialize)) buttons.add(b);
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

  /** The repository status last shown outside a project, or null. */
  public RepositoryStatus status() {
    deferred.flush();
    return status;
  }

  /** The project status last shown, or null. */
  public ProjectStatus projectStatus() {
    deferred.flush();
    return projectStatus;
  }

  public JButton resolveButton() {
    deferred.flush();
    return resolve;
  }

  public JButton commitButton() {
    deferred.flush();
    return commit;
  }

  public JButton stageButton() {
    deferred.flush();
    return stage;
  }

  public JButton unstageButton() {
    deferred.flush();
    return unstage;
  }

  public JButton initializeButton() {
    deferred.flush();
    return initialize;
  }

  /** Remembers the model state used to name elements, then reads the repository again. */
  public void show(State newState) {
    state = newState;
    scope = git.scope().orElse(null);
    if (scope == null) refresh();
    else deferred.request();
  }

  /**
   * Follows an edit or another active model: names in the list come from the open models; files did
   * not change. The repository is read again when what it is about changed (a model opened outside
   * a project, a project opened or closed).
   */
  public void follow(State newState) {
    state = newState;
    var next = git.scope().orElse(null);
    if (!Objects.equals(next, scope)) {
      scope = next;
      if (scope == null) refresh();
      else deferred.request();
    } else {
      rows.fireTableDataChanged();
    }
  }

  /** Reads the repository status of the project or the open model. */
  public void refresh() {
    long start = System.nanoTime();
    var loads = dev.architect.storage.Trace.Loads.mark();
    long processes = dev.architect.git.Git.processes();
    deferred.cancel();
    status = null;
    projectStatus = null;
    scope = git.scope().orElse(null);
    var project = git.project();
    var notes = new ArrayList<String>();
    boolean noRepository = false;
    if (scope == null) {
      branch.setText("No model open");
    } else {
      var repository = git.repository();
      if (repository.isEmpty()) {
        noRepository = true;
        branch.setText(
            "The "
                + (project != null ? "project" : "model")
                + " folder is not in a Git repository (or Git is not installed).");
      } else {
        try {
          RepositoryState repoState;
          if (project != null) {
            projectStatus = git.projectStatus(repository.get(), project);
            repoState = projectStatus.state();
            int files = 0;
            int models = 0;
            for (var m : projectStatus.models())
              if (!m.separate()) {
                files += m.files().size();
                models++;
              }
            branch.setText(
                "Branch "
                    + repoState.summary()
                    + " · "
                    + files
                    + " model file(s) in "
                    + models
                    + " model(s), "
                    + projectStatus.projectFiles().size()
                    + " project file(s) and "
                    + projectStatus.outsideFiles().size()
                    + " file(s) outside the project changed");
            for (var m : projectStatus.separateModels())
              notes.add(
                  m.folder()
                      + " has a Git repository of its own: its "
                      + m.files().size()
                      + " change(s) are listed but are committed there, with your Git client.");
          } else {
            status = repository.get().status();
            repoState = status.state();
            branch.setText(
                "Branch "
                    + repoState.summary()
                    + " · "
                    + status.modelFiles().size()
                    + " model file(s) and "
                    + status.otherFiles().size()
                    + " other file(s) changed");
          }
          var inputs = repoState.inputs();
          if (inputs != null) notes.addFirst(String.join("  ·  ", inputs.explanation()));
          else if (repoState.operation() != RepositoryState.Operation.NONE)
            notes.addFirst(repoState.operation().label());
        } catch (java.io.IOException e) {
          branch.setText("Git status failed: " + e.getMessage());
        }
      }
    }
    operation.setText(String.join("\n", notes));
    initialize.setVisible(noRepository);
    update();
    dev.architect.storage.Trace.Stats.record(
        "git view refresh", dev.architect.storage.Trace.ms(start), loads.total());
    dev.architect.storage.Trace.log(
        "git view refresh: %.0f ms, model loads %s, git processes %d",
        dev.architect.storage.Trace.ms(start),
        loads.describe(),
        dev.architect.git.Git.processes() - processes);
  }

  private void update() {
    var list = new ArrayList<Row>();
    if (projectStatus != null) {
      for (var m : projectStatus.models())
        for (var f : m.files())
          list.add(
              new Row(
                  f,
                  m.separate() ? Kind.SEPARATE : Kind.MODEL,
                  m.separate() ? m.name() + " (own repository)" : m.name(),
                  m.modelId(),
                  m.folder()));
      for (var f : projectStatus.projectFiles())
        list.add(new Row(f, Kind.PROJECT, "Project", null, null));
      for (var f : projectStatus.outsideFiles())
        list.add(new Row(f, Kind.OUTSIDE, "Outside the project", null, null));
    } else if (status != null) {
      var name =
          state == null ? "Model" : Names.describe(state.snapshot(), state.snapshot().modelId());
      var id = state == null ? null : state.snapshot().modelId();
      for (var f : status.modelFiles()) list.add(new Row(f, Kind.MODEL, name, id, null));
      for (var f : status.otherFiles())
        list.add(new Row(f, Kind.OUTSIDE, "Outside the model", null, null));
    }
    rows.set(list);
    updateButtons();
  }

  private void updateButtons() {
    boolean repo = status != null || projectStatus != null;
    refresh.setEnabled(scope != null);
    var selected = selectedRows();
    var all = rows.list;
    if (selected.isEmpty()) {
      stage.setText("Stage all");
      unstage.setText("Unstage all");
      var inScope = all.stream().filter(r -> r.kind() == Kind.MODEL || r.kind() == Kind.PROJECT);
      var scoped = inScope.toList();
      stage.setEnabled(repo && scoped.stream().anyMatch(Row::stageable));
      unstage.setEnabled(repo && scoped.stream().anyMatch(Row::unstageable));
    } else {
      stage.setText("Stage selected");
      unstage.setText("Unstage selected");
      stage.setEnabled(repo && selected.stream().anyMatch(Row::stageable));
      unstage.setEnabled(repo && selected.stream().anyMatch(Row::unstageable));
    }
    RepositoryState repoState =
        projectStatus != null ? projectStatus.state() : status != null ? status.state() : null;
    List<String> staged =
        projectStatus != null
            ? projectStatus.stagedPaths()
            : status != null ? status.stagedPaths() : List.of();
    commit.setEnabled(
        repo && (!staged.isEmpty() || repoState.operation() == RepositoryState.Operation.MERGE));
    resolve.setEnabled(
        projectStatus != null
            ? !projectStatus.unmerged().isEmpty()
            : status != null && status.state().inputs() != null && !status.unmerged().isEmpty());
  }

  private List<Row> selectedRows() {
    var out = new ArrayList<Row>();
    for (int row : table.getSelectedRows()) out.add(rows.get(table.convertRowIndexToModel(row)));
    return out;
  }

  /** Stages the selected files, or every change of the project or model. */
  public void stage() {
    var selected = selectedRows();
    if (selected.isEmpty()) git.stageModelChanges();
    else git.stage(selected.stream().filter(Row::stageable).map(r -> r.file().path()).toList());
    refresh();
  }

  /** Unstages the selected files, or every staged file of the project or model. */
  public void unstage() {
    var selected = selectedRows();
    if (selected.isEmpty()) git.unstageModelChanges();
    else git.unstage(selected.stream().filter(Row::unstageable).map(r -> r.file().path()).toList());
    refresh();
  }

  /** Shows the selected model file's element or diagram, opening its model when needed. */
  public void openSelected() {
    int row = table.getSelectedRow();
    if (row < 0) return;
    var r = rows.get(table.convertRowIndexToModel(row));
    if (r.kind() != Kind.MODEL || r.modelId() == null) return;
    var open = git.openState(r.modelId());
    if (open.isEmpty()) {
      if (r.folder() == null || scope == null || !git.openModel(scope.resolve(r.folder()))) return;
      open = git.openState(r.modelId());
      if (open.isEmpty()) return;
    }
    var target = target(r, open.get());
    if (target != null) navigate.accept(target);
  }

  private static UUID target(Row r, State model) {
    var f = r.file();
    if (f.record() == null)
      return f.modelPath() != null && f.modelPath().startsWith("profiles/")
          ? model.snapshot().modelId()
          : null;
    var ref = f.record();
    var id =
        switch (ref.type()) {
          case ELEMENT, DIAGRAM -> ref.id();
          case NODE, EDGE -> ref.diagramId();
          case MANIFEST -> model.snapshot().modelId();
        };
    return ProblemsPanel.target(model, id);
  }

  private String item(Row r) {
    var f = r.file();
    switch (r.kind()) {
      case OUTSIDE -> {
        return "";
      }
      case PROJECT -> {
        var path = projectStatus == null ? null : projectStatus.projectPath(f);
        if (ProjectManifest.FILE.equals(path)) return "(project file)";
        if (path != null && path.startsWith("profiles/")) return "(profile library)";
        if (path != null && path.startsWith("models/")) return "(folder not listed in the project)";
        return "(project support file)";
      }
      default -> {}
    }
    if (f.record() == null)
      return f.modelPath() != null && f.modelPath().startsWith("profiles/")
          ? "(profile)"
          : "(model support file)";
    var open = r.kind() == Kind.MODEL && r.modelId() != null ? git.openState(r.modelId()) : null;
    if (open == null || open.isEmpty())
      return switch (f.record().type()) {
        case ELEMENT -> "element";
        case DIAGRAM -> "diagram";
        case NODE, EDGE -> "view";
        case MANIFEST -> "(model manifest)";
      };
    var target = target(r, open.get());
    if (target == null) return "(deleted) " + f.record().type().name().toLowerCase(Locale.ROOT);
    var name = Names.describe(open.get().snapshot(), target);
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
      return 5;
    }

    @Override
    public String getColumnName(int column) {
      return List.of("Change", "Staged", "Model", "Item", "Path").get(column);
    }

    @Override
    public Object getValueAt(int row, int column) {
      var r = list.get(row);
      return switch (column) {
        case 0 -> r.file().description();
        case 1 -> r.file().staged() ? "staged" : "";
        case 2 -> r.group();
        case 3 -> item(r);
        default -> r.kind() == Kind.SEPARATE ? r.folder() + "/" + r.file().path() : r.file().path();
      };
    }
  }
}
