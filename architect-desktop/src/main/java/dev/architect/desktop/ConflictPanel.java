package dev.architect.desktop;

import dev.architect.git.*;
import dev.architect.git.Resolution.Side;
import dev.architect.model.json.JsonSyntaxException;
import dev.architect.model.json.JsonValue;
import dev.architect.model.json.StrictJson;
import java.awt.*;
import java.awt.event.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.List;
import javax.swing.*;
import javax.swing.table.AbstractTableModel;

/**
 * The conflict resolver: every conflict of a stopped Git merge, rebase, cherry-pick or revert with
 * the values of base, ours and theirs, the elements it affects and the decision taken. Decisions
 * are made with buttons or keys (O ours, T theirs, B base, V new value); after each decision the
 * merged model is validated and its findings are listed, with those the merge introduced marked.
 * Nothing is written by the panel itself: the surrounding dialog applies, saves a draft or cancels.
 */
public final class ConflictPanel extends JPanel {
  private final GenericConflictSession session;
  private final List<GenericMerge.Conflict> conflicts;
  private final Map<String, Resolution> decisions = new TreeMap<>();
  private final Dialogs dialogs;
  private final Rows rows = new Rows();
  private final JTable table = new JTable(rows);
  private final JTextArea details = area(8);
  private final RowTable<Shown> findingTable =
      new RowTable<>(
          List.of(
              new RowTable.Col<>(
                  "Severity", f -> f.diagnostic().severity().name().toLowerCase(Locale.ROOT)),
              new RowTable.Col<>("Code", f -> f.diagnostic().code()),
              new RowTable.Col<>("Message", f -> f.diagnostic().message()),
              new RowTable.Col<>("Cause", f -> f.introduced() ? "merge" : "")));

  /** A finding of the merged model, and whether the merge introduced it. */
  private record Shown(dev.architect.model.Diagnostic diagnostic, boolean introduced) {
    @Override
    public String toString() {
      return (introduced ? "[merge] " : "") + diagnostic;
    }
  }

  private final JLabel summary = new JLabel();
  private final JButton ours = new JButton("Use ours");
  private final JButton theirs = new JButton("Use theirs");
  private final JButton base = new JButton("Use base");
  private final JButton value = new JButton("Enter value…");
  private GenericMerge.Resolved preview;
  private String problem;

  public ConflictPanel(
      GenericConflictSession session, Map<String, Resolution> draft, Dialogs dialogs) {
    super(new BorderLayout(6, 6));
    this.session = session;
    this.dialogs = dialogs;
    this.conflicts = session.result().decisions();
    for (var e : draft.entrySet())
      if (session.result().conflict(e.getKey()).isPresent())
        decisions.put(e.getKey(), e.getValue());
    var header = area(5);
    var text = new ArrayList<>(session.inputs().explanation());
    text.add(
        conflicts.isEmpty()
            ? "No conflicts: every change merges. Review the validation below and apply."
            : conflicts.size()
                + " conflict(s). Choose a value for each; nothing is written until you apply.");
    header.setText(String.join("\n", text));
    header.getAccessibleContext().setAccessibleName("Revisions");
    add(header, BorderLayout.NORTH);

    table.getAccessibleContext().setAccessibleName("Conflicts");
    table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
    table.setFillsViewportHeight(true);
    table.setPreferredScrollableViewportSize(new Dimension(900, 180));
    table.getSelectionModel().addListSelectionListener(e -> showDetails());
    bind(KeyEvent.VK_O, () -> decide(Side.OURS));
    bind(KeyEvent.VK_T, () -> decide(Side.THEIRS));
    bind(KeyEvent.VK_B, () -> decide(Side.BASE));
    bind(KeyEvent.VK_V, this::enterValue);
    ours.setMnemonic(KeyEvent.VK_O);
    theirs.setMnemonic(KeyEvent.VK_T);
    base.setMnemonic(KeyEvent.VK_B);
    value.setMnemonic(KeyEvent.VK_V);
    ours.addActionListener(e -> decide(Side.OURS));
    theirs.addActionListener(e -> decide(Side.THEIRS));
    base.addActionListener(e -> decide(Side.BASE));
    value.addActionListener(e -> enterValue());
    var buttons = new JPanel(new FlowLayout(FlowLayout.LEADING, 4, 0));
    for (var b : List.of(ours, theirs, base, value)) buttons.add(b);
    var top = new JPanel(new BorderLayout(0, 4));
    top.add(new JScrollPane(table), BorderLayout.CENTER);
    top.add(buttons, BorderLayout.SOUTH);

    details.getAccessibleContext().setAccessibleName("Conflict details");
    findingTable.getAccessibleContext().setAccessibleName("Validation of the result");

    var bottom = new JPanel(new GridLayout(1, 2, 6, 0));
    bottom.add(new JScrollPane(details));
    var validation = new JPanel(new BorderLayout(0, 2));
    validation.add(summary, BorderLayout.NORTH);
    validation.add(new JScrollPane(findingTable), BorderLayout.CENTER);
    bottom.add(validation);
    var split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, top, bottom);
    split.setResizeWeight(0.55);
    add(split, BorderLayout.CENTER);
    if (!conflicts.isEmpty()) table.setRowSelectionInterval(0, 0);
    validateResult();
    showDetails();
  }

  private void bind(int key, Runnable action) {
    var stroke = KeyStroke.getKeyStroke(key, 0);
    table.getInputMap(JComponent.WHEN_FOCUSED).put(stroke, "architect-" + key);
    table
        .getActionMap()
        .put(
            "architect-" + key,
            new AbstractAction() {
              @Override
              public void actionPerformed(ActionEvent e) {
                action.run();
              }
            });
  }

  private static JTextArea area(int rows) {
    var a = new JTextArea(rows, 60);
    a.setEditable(false);
    a.setLineWrap(true);
    a.setWrapStyleWord(true);
    return a;
  }

  public JTable table() {
    return table;
  }

  public GenericConflictSession session() {
    return session;
  }

  /** The decisions made so far, by conflict ID. */
  public Map<String, Resolution> decisions() {
    return Map.copyOf(decisions);
  }

  /** Number of conflicts without a decision. */
  public int undecided() {
    return conflicts.size() - decisions.size();
  }

  /** The validated result once every conflict is decided, else empty. */
  public Optional<GenericMerge.Resolved> preview() {
    return Optional.ofNullable(preview);
  }

  /** Why the current decisions do not produce a model (for example an invalid value), or null. */
  public String problem() {
    return problem;
  }

  public String validationSummary() {
    return summary.getText();
  }

  public List<String> findings() {
    return findingTable.rows().stream().map(Shown::toString).toList();
  }

  public String detailsText() {
    return details.getText();
  }

  /** Decides the selected conflict for one side and moves to the next undecided one. */
  public void decide(Side side) {
    int row = table.getSelectedRow();
    if (row < 0) return;
    record(row, Resolution.of(side));
  }

  /** Decides every conflict still undecided for one side. */
  public void decideRemaining(Side side) {
    for (var c : conflicts) decisions.putIfAbsent(c.key(), Resolution.of(side));
    changed();
  }

  /** Asks for a new JSON value (plain text is taken as a string) for the selected field. */
  public void enterValue() {
    int row = table.getSelectedRow();
    if (row < 0) return;
    var c = conflicts.get(row);
    if (!c.acceptsValue()) {
      dialogs.error(
          "Enter value",
          "This conflict concerns the whole record or an order; choose ours, theirs or base"
              + " instead.");
      return;
    }
    var initial = c.ours() == null ? "" : text(c.ours());
    var answer =
        dialogs.askText(
            "Enter value",
            "New value for " + c.field() + " of " + c.label() + " (JSON, or plain text):",
            initial);
    if (answer == null) return;
    JsonValue parsed;
    try {
      parsed = StrictJson.parse(answer);
    } catch (JsonSyntaxException e) {
      parsed = new JsonValue.JsonString(answer);
    }
    record(row, Resolution.value(parsed));
  }

  private static String text(JsonValue v) {
    if (v instanceof JsonValue.JsonString s) return s.value();
    return new String(StrictJson.write(v), StandardCharsets.UTF_8).strip();
  }

  private void record(int row, Resolution resolution) {
    decisions.put(conflicts.get(row).key(), resolution);
    changed();
    for (int i = 1; i <= conflicts.size(); i++) {
      int next = (row + i) % conflicts.size();
      if (!decisions.containsKey(conflicts.get(next).key())) {
        table.setRowSelectionInterval(next, next);
        return;
      }
    }
    table.setRowSelectionInterval(row, row);
  }

  private void changed() {
    rows.fireTableDataChanged();
    validateResult();
    showDetails();
  }

  private void validateResult() {
    findingTable.setRows(List.of());
    preview = null;
    problem = null;
    if (undecided() > 0) {
      summary.setText(undecided() + " of " + conflicts.size() + " conflict(s) undecided");
      return;
    }
    try {
      preview = session.result().resolve(decisions);
    } catch (GenericMerge.ResolutionException e) {
      problem = e.getMessage();
      summary.setText("Cannot merge: " + problem);
      return;
    }
    var introduced = new HashSet<>(preview.introduced());
    findingTable.setRows(
        preview.findings().stream()
            .map(f -> new Shown(f.diagnostic(), introduced.contains(f)))
            .toList());
    long errors = preview.findings().stream().filter(f -> f.blocking()).count();
    summary.setText(
        errors == 0
            ? "The merged model can be applied ("
                + preview.findings().size()
                + " finding(s), none blocking)"
            : errors
                + " blocking error(s), "
                + preview.introduced().size()
                + " introduced by the merge");
  }

  private void showDetails() {
    int row = table.getSelectedRow();
    boolean field = row >= 0 && conflicts.get(row).acceptsValue();
    for (var b : List.of(ours, theirs, base)) b.setEnabled(row >= 0);
    value.setEnabled(field);
    if (row < 0) {
      details.setText(conflicts.isEmpty() ? "Nothing to decide." : "Select a conflict.");
      return;
    }
    var c = conflicts.get(row);
    var out = new StringBuilder();
    out.append(c.label()).append(c.field() == null ? "" : " — " + c.field()).append('\n');
    out.append(c.kind().explanation()).append("\n\n");
    out.append("Base:   ").append(text(c, Side.BASE)).append('\n');
    out.append("Ours:   ").append(text(c, Side.OURS)).append('\n');
    out.append("Theirs: ").append(text(c, Side.THEIRS)).append("\n\n");
    var decision = decisions.get(c.key());
    out.append("Decision: ").append(decision == null ? "none yet" : describe(decision));
    details.setText(out.toString());
    details.setCaretPosition(0);
  }

  /** One side's value, with known IDs by name. */
  private String text(GenericMerge.Conflict c, Side side) {
    var r = session.result();
    var snapshot =
        switch (side) {
          case BASE -> r.base();
          case OURS -> r.ours();
          case THEIRS -> r.theirs();
        };
    return GenericConflictSession.text(snapshot, c.value(side));
  }

  static String describe(Resolution r) {
    if (r.side() != null)
      return switch (r.side()) {
        case OURS -> "ours";
        case THEIRS -> "theirs";
        case BASE -> "base";
      };
    return "value " + text(r.value());
  }

  private final class Rows extends AbstractTableModel {
    @Override
    public int getRowCount() {
      return conflicts.size();
    }

    @Override
    public int getColumnCount() {
      return 7;
    }

    @Override
    public String getColumnName(int column) {
      return List.of("Item", "Property", "Conflict", "Base", "Ours", "Theirs", "Decision")
          .get(column);
    }

    @Override
    public Object getValueAt(int row, int column) {
      var c = conflicts.get(row);
      return switch (column) {
        case 0 -> c.label();
        case 1 -> c.field() == null ? "(whole record)" : c.field();
        case 2 -> c.kind().name().toLowerCase(Locale.ROOT).replace('_', ' ');
        case 3 -> text(c, Side.BASE);
        case 4 -> text(c, Side.OURS);
        case 5 -> text(c, Side.THEIRS);
        default -> {
          var d = decisions.get(c.key());
          yield d == null ? "—" : describe(d);
        }
      };
    }
  }
}
