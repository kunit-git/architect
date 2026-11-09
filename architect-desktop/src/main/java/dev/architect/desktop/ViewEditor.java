package dev.architect.desktop;

import dev.architect.commands.generic.Edit;
import dev.architect.model.generic.Diagram;
import dev.architect.model.generic.Item;
import dev.architect.model.generic.StereotypeId;
import dev.architect.profiles.DiagramType;
import dev.architect.profiles.ProfileEnvironment;
import dev.architect.profiles.Stereotype;
import dev.architect.profiles.model.Snapshot;
import dev.architect.profiles.views.ViewQuery;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.util.*;
import java.util.function.Consumer;
import javax.swing.*;

/**
 * The editor tab of a table or matrix: a toolbar that configures what it shows, over a {@link
 * JTable}. It is recomputed from the model on every {@link #refresh}; every change goes through the
 * window's command engine, so it is undone with the rest of the model.
 */
abstract class ViewEditor extends JPanel {
  final ModelHost host;
  final UUID diagramId;

  /** The configuration rows above the table, one {@link #toolbarRow} each. */
  final JPanel toolbar = new JPanel();

  final JLabel summary = new JLabel();
  private Consumer<UUID> selectionListener = id -> {};

  ViewEditor(ModelHost host, UUID diagramId) {
    super(new BorderLayout());
    this.host = host;
    this.diagramId = diagramId;
    toolbar.setLayout(new BoxLayout(toolbar, BoxLayout.Y_AXIS));
    add(toolbar, BorderLayout.NORTH);
    var status = new JPanel(new FlowLayout(FlowLayout.LEADING, 6, 2));
    status.add(summary);
    add(status, BorderLayout.SOUTH);
  }

  /** A new row of controls under the previous ones, so none is clipped in a narrow tab. */
  JPanel toolbarRow() {
    var row = new JPanel(new FlowLayout(FlowLayout.LEADING, 4, 2));
    row.setAlignmentX(LEFT_ALIGNMENT);
    toolbar.add(row);
    return row;
  }

  UUID diagramId() {
    return diagramId;
  }

  /** Called with the element the user selects in the view. */
  void onSelection(Consumer<UUID> listener) {
    selectionListener = Objects.requireNonNull(listener);
  }

  void selected(UUID item) {
    if (item != null) selectionListener.accept(item);
  }

  /** Recomputes the view from the current model; false if its diagram is gone. */
  abstract boolean refresh();

  /** The elements selected in the view, for the window's selection-based actions. */
  abstract List<UUID> selectedItems();

  /** Selects the row (or row and column) of {@code item}, if shown. */
  abstract void reveal(UUID item);

  // ------------------------------------------------------------------ model access

  Snapshot snapshot() {
    return host.workspace().state().snapshot();
  }

  ProfileEnvironment env() {
    return snapshot().environment();
  }

  Optional<Diagram> diagram() {
    return host.workspace().isOpen()
        ? Optional.ofNullable(snapshot().diagrams().get(diagramId))
        : Optional.empty();
  }

  Optional<DiagramType> type() {
    return diagram().flatMap(d -> env().diagramType(d.type()));
  }

  ViewQuery query() {
    var state = host.workspace().state();
    return new ViewQuery(state.snapshot(), state.index());
  }

  /** The view's contents as CSV, or empty if it is gone. */
  String csv() {
    var d = diagram().orElse(null);
    var t = type().orElse(null);
    return d == null || t == null ? "" : query().csv(d, t);
  }

  /** Runs edits; shows the rejection in the status bar. True if they were applied. */
  boolean run(String label, List<? extends Edit> edits) {
    var rejected = host.tryExecute(label, edits);
    rejected.ifPresent(host::setStatus);
    return rejected.isEmpty();
  }

  String label(UUID id) {
    return ViewQuery.label(snapshot(), id);
  }

  String typeLabel(StereotypeId id) {
    return env().stereotype(id).map(Stereotype::label).orElse(id.name());
  }

  String typesLabel(Set<StereotypeId> types) {
    if (types.isEmpty()) return "(none)";
    return String.join(", ", types.stream().map(this::typeLabel).sorted().toList());
  }

  String scopeLabel(UUID scope) {
    if (scope == null) return "(owner)";
    return snapshot().item(scope).isPresent() ? label(scope) : "(missing)";
  }

  /**
   * Draws cell borders on every platform: the macOS look and feel paints the grid in the background
   * colour (or not at all), so tables there would show no cell borders. The grid colour is a shade
   * of the table background, so it stays visible in light and dark themes.
   */
  static void gridLines(JTable table) {
    table.setShowGrid(true);
    table.setIntercellSpacing(new java.awt.Dimension(1, 1));
    var bg = table.getBackground();
    if (bg == null) bg = java.awt.Color.WHITE;
    var luminance = (0.299 * bg.getRed() + 0.587 * bg.getGreen() + 0.114 * bg.getBlue()) / 255;
    table.setGridColor(luminance > 0.5 ? shade(bg, -0.18) : shade(bg, 0.25));
  }

  private static java.awt.Color shade(java.awt.Color c, double amount) {
    int target = amount < 0 ? 0 : 255;
    double f = Math.abs(amount);
    return new java.awt.Color(
        (int) Math.round(c.getRed() + (target - c.getRed()) * f),
        (int) Math.round(c.getGreen() + (target - c.getGreen()) * f),
        (int) Math.round(c.getBlue() + (target - c.getBlue()) * f));
  }

  static JButton button(String text, String tip, Runnable run) {
    var b = new JButton(text);
    b.setToolTipText(tip);
    b.addActionListener(e -> run.run());
    return b;
  }

  // ------------------------------------------------------------------ pickers

  /**
   * Asks for the folder or package whose elements the view shows: any element that owns other
   * elements, labelled with its path. Null when cancelled.
   */
  UUID pickScope(String title) {
    var s = snapshot();
    var state = host.workspace().state();
    var choices = new ArrayList<Dialogs.Choice>();
    var stack = new ArrayDeque<Item>();
    stack.push(s.item(s.modelId()).orElseThrow());
    var order = ViewQuery.treeOrder(s);
    while (!stack.isEmpty()) {
      var item = stack.pop();
      var children = new ArrayList<Item>();
      for (var id : state.index().children(item.id())) s.item(id).ifPresent(children::add);
      if (children.isEmpty() || env().isConnection(item.stereotype())) continue;
      choices.add(
          new Dialogs.Choice(item.id(), path(item.id()), typeLabel(item.stereotype()), null));
      children.sort(order.reversed());
      for (var c : children) stack.push(c);
    }
    return host.dialogs().pick(title, choices);
  }

  private String path(UUID id) {
    var names = new ArrayList<String>();
    var seen = new HashSet<UUID>();
    for (var at = snapshot().item(id).orElse(null);
        at != null && seen.add(at.id());
        at = at.ownerId() == null ? null : snapshot().item(at.ownerId()).orElse(null))
      names.addFirst(label(at.id()));
    return String.join(" / ", names);
  }

  /**
   * Asks for element types from {@code offered}, with {@code current} checked. Null when cancelled;
   * an empty choice is refused.
   */
  Set<StereotypeId> pickTypes(
      String title, Collection<StereotypeId> offered, Set<StereotypeId> current) {
    var ids = new ArrayList<>(offered);
    ids.sort(Comparator.comparing(this::typeLabel).thenComparing(StereotypeId::toString));
    var list = new JList<>(ids.toArray(StereotypeId[]::new));
    list.setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
    list.setVisibleRowCount(16);
    list.setCellRenderer(
        new DefaultListCellRenderer() {
          @Override
          public java.awt.Component getListCellRendererComponent(
              JList<?> l, Object value, int index, boolean selected, boolean focus) {
            var id = (StereotypeId) value;
            return super.getListCellRendererComponent(
                l, typeLabel(id) + "   " + id.namespace(), index, selected, focus);
          }
        });
    var indices = new ArrayList<Integer>();
    for (int i = 0; i < ids.size(); i++) if (current.contains(ids.get(i))) indices.add(i);
    list.setSelectedIndices(indices.stream().mapToInt(Integer::intValue).toArray());
    if (!indices.isEmpty()) list.ensureIndexIsVisible(indices.getFirst());
    var panel = new JPanel(new BorderLayout(0, 6));
    panel.add(
        new JLabel("Elements of these types (and their specializations):"), BorderLayout.NORTH);
    panel.add(new JScrollPane(list), BorderLayout.CENTER);
    panel.putClientProperty("list", list);
    if (host.dialogs().showPanel(title, panel, List.of("OK", "Cancel")) != 0) return null;
    var chosen = new TreeSet<>(list.getSelectedValuesList());
    if (chosen.isEmpty()) {
      host.setStatus("Choose at least one element type");
      return null;
    }
    return chosen;
  }

  /** Element types a view may list: every stereotype that is not a relationship. */
  List<StereotypeId> elementTypes() {
    return env().stereotypes().stream()
        .map(Stereotype::id)
        .filter(id -> !env().isConnection(id))
        .toList();
  }

  /** Relationship types: stereotypes with a source and a target role. */
  List<StereotypeId> relationshipTypes() {
    return env().stereotypes().stream()
        .map(Stereotype::id)
        .filter(id -> env().roles(id).size() >= 2)
        .toList();
  }
}
