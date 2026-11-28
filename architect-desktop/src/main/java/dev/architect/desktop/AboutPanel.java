package dev.architect.desktop;

import dev.architect.profiles.model.Snapshot;
import dev.architect.project.ProjectManifest.ModelEntry;
import java.awt.*;
import java.awt.datatransfer.StringSelection;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Executor;
import java.util.function.Function;
import java.util.function.Supplier;
import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;

/**
 * Help ▸ About, in tabs: <b>General</b> (product, version, build and platform), <b>Project</b> (the
 * window's project and the statistics of every model in it, open or not), <b>System</b> (memory,
 * processors and performance statistics) and <b>Open source</b> (the shipped packages, whose
 * license and notice text is shown for the one selected). <b>Copy details</b> copies the plain-text
 * report ({@link AboutInfo#text}) for a bug report.
 *
 * <p>Open models are counted from memory, with their unsaved changes. A project's models that are
 * not open are read as saved, on a background thread, and fill in their rows when read.
 */
final class AboutPanel extends JPanel {
  static final List<String> TABS = List.of("General", "Project", "System", "Open source");

  /** A row of the project table; {@code counts} is null while the model is being read. */
  record Row(String name, String profile, String state, AboutInfo.Counts counts, boolean total) {}

  private final AboutInfo.Window window;
  private final List<AboutInfo.Window> others;
  private final JTabbedPane tabs = new JTabbedPane();
  private final ProjectTable projectRows = new ProjectTable();
  private final JTable projectTable = new JTable(projectRows);
  private final JComboBox<ThirdPartyNotices.Package> packages = new JComboBox<>();
  private final JTextArea license = monospaced(18);
  private final ThirdPartyNotices notices;
  private final Supplier<String> details;
  private int pending;

  /**
   * @param saved reads a project model that is not open, as saved; empty when it cannot be read
   * @param background runs the reading of those models
   */
  AboutPanel(
      AboutInfo.Window window,
      List<AboutInfo.Window> others,
      Function<ModelEntry, Optional<Snapshot>> saved,
      ThirdPartyNotices notices,
      Executor background) {
    super(new BorderLayout(0, 8));
    this.window = window;
    this.others = List.copyOf(others);
    this.notices = notices;
    this.details = () -> AboutInfo.text(window, this.others);
    tabs.addTab(TABS.get(0), general());
    tabs.addTab(TABS.get(1), project(saved, background));
    tabs.addTab(TABS.get(2), system());
    tabs.addTab(TABS.get(3), openSource());
    tabs.setMnemonicAt(0, 'G');
    tabs.setMnemonicAt(1, 'P');
    tabs.setMnemonicAt(2, 'Y');
    tabs.setMnemonicAt(3, 'O');
    tabs.setPreferredSize(new Dimension(780, 470));
    add(tabs, BorderLayout.CENTER);

    var copy = new JButton("Copy details");
    copy.setMnemonic('C');
    copy.setToolTipText("Copies version, project, system and statistics as text, for a bug report");
    copy.addActionListener(
        e ->
            Toolkit.getDefaultToolkit()
                .getSystemClipboard()
                .setContents(new StringSelection(details()), null));
    var south = new JPanel(new FlowLayout(FlowLayout.LEADING, 0, 0));
    south.add(copy);
    add(south, BorderLayout.SOUTH);
  }

  // ---- General -------------------------------------------------------------------------------

  private JComponent general() {
    var title = new JLabel(AboutInfo.PRODUCT);
    title.setFont(title.getFont().deriveFont(Font.BOLD, title.getFont().getSize2D() * 2f));
    var subtitle = new JLabel("Version " + AboutInfo.version());
    subtitle.setFont(subtitle.getFont().deriveFont(subtitle.getFont().getSize2D() * 1.2f));
    var head = new JPanel(new GridLayout(0, 1, 0, 2));
    head.add(title);
    head.add(subtitle);
    var panel = page();
    panel.add(head, BorderLayout.NORTH);
    var body = new JPanel(new BorderLayout(0, 12));
    // The version is the subtitle; the form lists the build and the platform.
    var facts =
        AboutInfo.productFacts().stream().filter(f -> !f.label().equals("Version")).toList();
    body.add(facts(facts), BorderLayout.NORTH);
    body.add(
        note(
            "Architect ships "
                + notices.packages().size()
                + " open-source packages; the Open source tab shows each one's license."),
        BorderLayout.CENTER);
    panel.add(body, BorderLayout.CENTER);
    return panel;
  }

  // ---- Project -------------------------------------------------------------------------------

  private JComponent project(Function<ModelEntry, Optional<Snapshot>> saved, Executor background) {
    var panel = page();
    var p = window.project();
    var closed = new ArrayList<ModelEntry>();
    if (p != null) {
      var open = window.models().size();
      panel.add(
          facts(
              List.of(
                  new AboutInfo.Fact("Project", p.name()),
                  new AboutInfo.Fact("Folder", p.root().toString()),
                  new AboutInfo.Fact(
                      "Models",
                      AboutInfo.count(p.models().size())
                          + " in the project, "
                          + AboutInfo.count(open)
                          + " open in this window"))),
          BorderLayout.NORTH);
      var rows = new ArrayList<Row>();
      for (var entry : p.models()) {
        var snapshot = openSnapshot(entry);
        if (snapshot.isPresent()) rows.add(openRow(snapshot.get()));
        else {
          rows.add(new Row(folderName(entry), "", "closed, reading…", null, false));
          closed.add(entry);
        }
      }
      projectRows.set(rows);
    } else if (window.active() != null) {
      var s = window.active();
      panel.add(
          facts(
              List.of(
                  new AboutInfo.Fact("Model", AboutInfo.modelName(s)),
                  new AboutInfo.Fact("Profile", AboutInfo.profile(s)),
                  new AboutInfo.Fact("Project", "none: a standalone model"))),
          BorderLayout.NORTH);
      projectRows.set(window.models().stream().map(this::openRow).toList());
    } else {
      panel.add(note("No project or model is open in this window."), BorderLayout.NORTH);
    }
    if (window.project() != null || window.active() != null) {
      projectTable.getAccessibleContext().setAccessibleName("Model statistics");
      projectTable.setFillsViewportHeight(true);
      projectTable.setRowSelectionAllowed(false);
      projectTable.getTableHeader().setReorderingAllowed(false);
      var renderer = new CountRenderer();
      for (int c = 0; c < projectRows.getColumnCount(); c++)
        projectTable.getColumnModel().getColumn(c).setCellRenderer(renderer);
      var metrics = projectTable.getFontMetrics(projectTable.getTableHeader().getFont());
      for (int c = 0; c < projectRows.getColumnCount(); c++) {
        var header = metrics.stringWidth(projectRows.getColumnName(c)) + 16;
        var width = c == 0 ? 200 : c == 1 ? 130 : c == 2 ? 130 : header;
        var column = projectTable.getColumnModel().getColumn(c);
        column.setMinWidth(Math.min(width, header));
        column.setPreferredWidth(width);
      }
      var table = new JPanel(new BorderLayout(0, 4));
      table.add(new JScrollPane(projectTable), BorderLayout.CENTER);
      table.add(
          note(
              "Open models are counted with their unsaved changes, closed models as saved. Tables"
                  + " include matrices; shapes and lines are views on diagrams."),
          BorderLayout.SOUTH);
      panel.add(table, BorderLayout.CENTER);
    }
    if (!others.isEmpty()) {
      var text = new StringBuilder("Other windows: ");
      for (int i = 0; i < others.size(); i++)
        text.append(i == 0 ? "" : "; ").append(others.get(i).summary());
      panel.add(note(text.toString()), BorderLayout.SOUTH);
    }
    pending = closed.size();
    if (!closed.isEmpty())
      background.execute(
          () -> {
            for (var entry : closed) {
              Optional<Snapshot> read;
              try {
                read = saved.apply(entry);
              } catch (RuntimeException e) {
                read = Optional.empty();
              }
              var result = read;
              SwingUtilities.invokeLater(() -> loaded(entry, result));
            }
          });
    return panel;
  }

  private Optional<Snapshot> openSnapshot(ModelEntry entry) {
    return window.models().stream().filter(s -> s.modelId().equals(entry.id())).findFirst();
  }

  private Row openRow(Snapshot s) {
    boolean active = window.active() != null && window.active().modelId().equals(s.modelId());
    var state = active ? "open, active" : "open";
    if (window.unsaved().contains(s.modelId())) state += ", unsaved";
    return new Row(
        AboutInfo.modelName(s), AboutInfo.profile(s), state, AboutInfo.Counts.of(s), false);
  }

  /** Fills in the row of a closed model once it was read. */
  private void loaded(ModelEntry entry, Optional<Snapshot> read) {
    var index = window.project().models().indexOf(entry);
    if (index < 0) return;
    projectRows.replace(
        index,
        read.map(
                s ->
                    new Row(
                        AboutInfo.modelName(s),
                        AboutInfo.profile(s),
                        "closed",
                        AboutInfo.Counts.of(s),
                        false))
            .orElse(new Row(folderName(entry), "", "closed, could not be read", null, false)));
    pending--;
  }

  private static String folderName(ModelEntry entry) {
    var path = entry.path();
    return path.substring(path.lastIndexOf('/') + 1);
  }

  /** The project table: one row per model and a total row, which sums the models counted. */
  private static final class ProjectTable extends AbstractTableModel {
    static final List<String> COLUMNS =
        List.of(
            "Model",
            "Profile",
            "State",
            "Elements",
            "Connections",
            "Diagrams",
            "Tables",
            "Shapes",
            "Lines");
    private final List<Row> models = new ArrayList<>();
    private Row total;

    void set(List<Row> rows) {
      models.clear();
      models.addAll(rows);
      total();
    }

    void replace(int index, Row row) {
      models.set(index, row);
      total();
    }

    private void total() {
      var sum = AboutInfo.Counts.NONE;
      int counted = 0;
      for (var r : models)
        if (r.counts() != null) {
          sum = sum.plus(r.counts());
          counted++;
        }
      var label =
          counted == models.size()
              ? ""
              : AboutInfo.count(counted) + " of " + models.size() + " counted";
      total = models.size() > 1 ? new Row("Total", "", label, sum, true) : null;
      fireTableDataChanged();
    }

    Row row(int index) {
      return index < models.size() ? models.get(index) : total;
    }

    @Override
    public int getRowCount() {
      return models.size() + (total == null ? 0 : 1);
    }

    @Override
    public int getColumnCount() {
      return COLUMNS.size();
    }

    @Override
    public String getColumnName(int column) {
      return COLUMNS.get(column);
    }

    @Override
    public Object getValueAt(int index, int column) {
      var r = row(index);
      return switch (column) {
        case 0 -> r.name();
        case 1 -> r.profile();
        case 2 -> r.state();
        default -> r.counts() == null ? "…" : r.counts().cells().get(column - 3);
      };
    }
  }

  /** Counts right-aligned, the total row in bold. */
  private final class CountRenderer extends DefaultTableCellRenderer {
    @Override
    public Component getTableCellRendererComponent(
        JTable table, Object value, boolean selected, boolean focus, int row, int column) {
      super.getTableCellRendererComponent(table, value, selected, focus, row, column);
      setHorizontalAlignment(column >= 3 ? RIGHT : LEADING);
      var font = table.getFont();
      setFont(projectRows.row(row).total() ? font.deriveFont(Font.BOLD) : font);
      return this;
    }
  }

  // ---- System --------------------------------------------------------------------------------

  private JComponent system() {
    var panel = page();
    panel.add(facts(AboutInfo.systemFacts(Runtime.getRuntime())), BorderLayout.NORTH);
    var statistics = monospaced(10);
    statistics.setText(AboutInfo.statisticsText());
    // With statistics off it is a sentence; with them on, aligned columns that must not wrap.
    statistics.setLineWrap(!dev.architect.storage.Trace.Stats.ENABLED);
    statistics.setWrapStyleWord(true);
    statistics.setCaretPosition(0);
    statistics.getAccessibleContext().setAccessibleName("Performance statistics");
    var label = new JLabel("Performance statistics");
    label.setLabelFor(statistics);
    var stats = new JPanel(new BorderLayout(0, 4));
    stats.add(label, BorderLayout.NORTH);
    stats.add(new JScrollPane(statistics), BorderLayout.CENTER);
    panel.add(stats, BorderLayout.CENTER);
    return panel;
  }

  // ---- Open source ---------------------------------------------------------------------------

  private JComponent openSource() {
    var panel = page();
    var list = notices.packages();
    if (list.isEmpty()) {
      panel.add(
          note(
              "The license texts of the open-source packages are bundled with the release build"
                  + " (architect.jar); this copy of Architect was started without them."),
          BorderLayout.NORTH);
      return panel;
    }
    for (var p : list) packages.addItem(p);
    packages.setMaximumRowCount(16);
    packages.getAccessibleContext().setAccessibleName("Open-source package");
    var label = new JLabel("Package:");
    label.setDisplayedMnemonic('K');
    label.setLabelFor(packages);
    var row = new JPanel(new BorderLayout(8, 0));
    row.add(label, BorderLayout.WEST);
    row.add(packages, BorderLayout.CENTER);
    var head = new JPanel(new BorderLayout(0, 6));
    head.add(
        note(
            "Architect includes these "
                + list.size()
                + " open-source packages. Select one to read its license and notices, reproduced"
                + " unchanged."),
        BorderLayout.NORTH);
    head.add(row, BorderLayout.CENTER);
    panel.add(head, BorderLayout.NORTH);
    license.getAccessibleContext().setAccessibleName("License and notices");
    panel.add(new JScrollPane(license), BorderLayout.CENTER);
    packages.addActionListener(e -> showLicense());
    showLicense();
    return panel;
  }

  private void showLicense() {
    var p = (ThirdPartyNotices.Package) packages.getSelectedItem();
    if (p == null) return;
    license.setText(notices.text(p));
    license.setCaretPosition(0);
  }

  // ---- helpers -------------------------------------------------------------------------------

  private static JPanel page() {
    var panel = new JPanel(new BorderLayout(0, 12));
    panel.setBorder(BorderFactory.createEmptyBorder(12, 12, 12, 12));
    return panel;
  }

  /** Labels and values in two columns; values are selectable, so they can be copied. */
  private static JComponent facts(List<AboutInfo.Fact> facts) {
    var grid = new JPanel(new GridBagLayout());
    var c = new GridBagConstraints();
    c.anchor = GridBagConstraints.LINE_START;
    c.insets = new Insets(2, 0, 2, 12);
    for (int i = 0; i < facts.size(); i++) {
      var f = facts.get(i);
      c.gridy = i;
      c.gridx = 0;
      c.weightx = 0;
      c.fill = GridBagConstraints.NONE;
      var label = new JLabel(f.label() + ":");
      grid.add(label, c);
      c.gridx = 1;
      c.weightx = 1;
      c.fill = GridBagConstraints.HORIZONTAL;
      var value = new JTextField(f.value());
      value.setEditable(false);
      // Selectable for copying, but read-only: no blinking caret (some looks draw one anyway).
      value.setCaret(
          new javax.swing.text.DefaultCaret() {
            @Override
            public boolean isVisible() {
              return false;
            }
          });
      value.setCaretPosition(0);
      value.setToolTipText(f.value());
      value.setBorder(BorderFactory.createEmptyBorder());
      value.setOpaque(false);
      value.getAccessibleContext().setAccessibleName(f.label());
      label.setLabelFor(value);
      grid.add(value, c);
    }
    return grid;
  }

  private static JComponent note(String text) {
    var area = new JTextArea(text);
    area.setEditable(false);
    area.setFocusable(false);
    area.setLineWrap(true);
    area.setWrapStyleWord(true);
    area.setOpaque(false);
    area.setBorder(BorderFactory.createEmptyBorder());
    area.setFont(UIManager.getFont("Label.font"));
    area.setForeground(UIManager.getColor("Label.foreground"));
    return area;
  }

  private static JTextArea monospaced(int rows) {
    var area = new JTextArea(rows, 80);
    area.setEditable(false);
    area.setLineWrap(false);
    area.setFont(new Font(Font.MONOSPACED, Font.PLAIN, area.getFont().getSize()));
    return area;
  }

  // ---- for tests -----------------------------------------------------------------------------

  JTabbedPane tabs() {
    return tabs;
  }

  /** The project table's rows as text, the cells joined by " | ". */
  List<String> projectRowsText() {
    var lines = new ArrayList<String>();
    for (int r = 0; r < projectRows.getRowCount(); r++) {
      var cells = new ArrayList<String>();
      for (int c = 0; c < projectRows.getColumnCount(); c++)
        cells.add(String.valueOf(projectRows.getValueAt(r, c)));
      lines.add(String.join(" | ", cells));
    }
    return lines;
  }

  /** How many closed models are still being read. */
  int pending() {
    return pending;
  }

  JComboBox<ThirdPartyNotices.Package> packages() {
    return packages;
  }

  String licenseText() {
    return license.getText();
  }

  String details() {
    return details.get();
  }
}
