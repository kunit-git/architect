package dev.architect.desktop;

import dev.architect.model.generic.StereotypeId;
import dev.architect.profiles.DiagramType.Column;
import dev.architect.profiles.PropertyDescriptor;
import dev.architect.profiles.views.TableSpec;
import java.awt.BorderLayout;
import java.awt.GridLayout;
import java.util.*;
import javax.swing.*;

/**
 * Edits a table's columns in a dialog: a list in display order with buttons to add a property, a
 * relationship or a custom column, rename, remove and reorder. Nothing changes until OK.
 */
final class ColumnsEditor {
  private final ViewEditor view;
  private final TableSpec spec;
  final DefaultListModel<Column> columns = new DefaultListModel<>();
  final JList<Column> list = new JList<>(columns);

  ColumnsEditor(ViewEditor view, TableSpec spec) {
    this.view = view;
    this.spec = spec;
    for (var c : spec.columns()) columns.addElement(c);
    list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
    list.setVisibleRowCount(12);
    list.setCellRenderer(
        new DefaultListCellRenderer() {
          @Override
          public java.awt.Component getListCellRendererComponent(
              JList<?> l, Object value, int index, boolean selected, boolean focus) {
            return super.getListCellRendererComponent(
                l, describe((Column) value), index, selected, focus);
          }
        });
  }

  /** The edited columns, or null when cancelled. */
  List<Column> edit() {
    var panel = new JPanel(new BorderLayout(8, 0));
    panel.add(new JScrollPane(list), BorderLayout.CENTER);
    var buttons = new JPanel(new GridLayout(0, 1, 0, 4));
    buttons.add(
        ViewEditor.button("Add Property…", "A property of the row element", this::addProperty));
    buttons.add(
        ViewEditor.button("Add Related…", "Elements related to the row element", this::addRelated));
    buttons.add(ViewEditor.button("Add Custom…", "Free text you type in", this::addCustom));
    buttons.add(ViewEditor.button("Rename…", "Change the column's heading", this::rename));
    buttons.add(ViewEditor.button("Remove", "Remove the column and its text", this::remove));
    buttons.add(ViewEditor.button("Move Up", null, () -> move(-1)));
    buttons.add(ViewEditor.button("Move Down", null, () -> move(1)));
    var side = new JPanel(new BorderLayout());
    side.add(buttons, BorderLayout.NORTH);
    panel.add(side, BorderLayout.EAST);
    panel.putClientProperty("columns", this);
    if (view.host.dialogs().showPanel("Table Columns", panel, List.of("OK", "Cancel")) != 0)
      return null;
    return Collections.list(columns.elements());
  }

  String describe(Column c) {
    return switch (c) {
      case Column.Property p -> c.label() + "   property " + p.key();
      case Column.Related r ->
          c.label() + "   " + (r.outgoing() ? "→ " : "← ") + view.typeLabel(r.relationship());
      case Column.Custom ignored -> c.label() + "   custom text";
    };
  }

  /** Properties every row type has, by label. */
  List<PropertyDescriptor> properties() {
    var env = view.env();
    var common = new LinkedHashMap<String, PropertyDescriptor>();
    var first = true;
    for (var type : spec.rowTypes()) {
      var keys = new HashSet<String>();
      for (var p : env.properties(type)) {
        keys.add(p.key());
        if (first) common.put(p.key(), p);
      }
      common.keySet().retainAll(keys);
      first = false;
    }
    return List.copyOf(common.values());
  }

  void addProperty() {
    var offered = properties();
    if (offered.isEmpty()) {
      view.host.setStatus("The row types have no property in common");
      return;
    }
    int i =
        view.host
            .dialogs()
            .choose(
                "Add Property Column",
                "Property:",
                offered.stream().map(p -> p.label() + " (" + p.key() + ")").toList());
    if (i < 0) return;
    var p = offered.get(i);
    add(new Column.Property(uniqueId(p.key()), p.label(), p.key()));
  }

  void addRelated() {
    var relationships = new ArrayList<>(view.relationshipTypes());
    relationships.sort(Comparator.comparing(view::typeLabel));
    if (relationships.isEmpty()) return;
    var dialogs = view.host.dialogs();
    int i =
        dialogs.choose(
            "Add Related Column",
            "Relationship:",
            relationships.stream().map(r -> view.typeLabel(r) + " (" + r + ")").toList());
    if (i < 0) return;
    StereotypeId r = relationships.get(i);
    int direction =
        dialogs.choose(
            "Add Related Column",
            "Show the elements that:",
            List.of(
                "the row element points to (row is the source)",
                "point to the row element (row is the target)"));
    if (direction < 0) return;
    var outgoing = direction == 0;
    var label =
        dialogs.askText(
            "Add Related Column",
            "Heading:",
            outgoing ? view.typeLabel(r) : view.typeLabel(r) + " by");
    if (label == null || label.isBlank()) return;
    add(new Column.Related(uniqueId(label), label.strip(), r, outgoing));
  }

  void addCustom() {
    var label = view.host.dialogs().askText("Add Custom Column", "Heading:", "Notes");
    if (label == null || label.isBlank()) return;
    add(new Column.Custom(uniqueId(label), label.strip()));
  }

  void rename() {
    int i = list.getSelectedIndex();
    if (i < 0) return;
    var c = columns.get(i);
    var label = view.host.dialogs().askText("Rename Column", "Heading:", c.label());
    if (label == null || label.isBlank()) return;
    columns.set(
        i,
        switch (c) {
          case Column.Property p -> new Column.Property(p.id(), label.strip(), p.key());
          case Column.Related r ->
              new Column.Related(r.id(), label.strip(), r.relationship(), r.outgoing());
          case Column.Custom u -> new Column.Custom(u.id(), label.strip());
        });
  }

  void remove() {
    int i = list.getSelectedIndex();
    if (i < 0) return;
    columns.remove(i);
    if (!columns.isEmpty()) list.setSelectedIndex(Math.min(i, columns.size() - 1));
  }

  void move(int by) {
    int i = list.getSelectedIndex();
    int j = i + by;
    if (i < 0 || j < 0 || j >= columns.size()) return;
    var c = columns.remove(i);
    columns.add(j, c);
    list.setSelectedIndex(j);
  }

  private void add(Column c) {
    columns.addElement(c);
    list.setSelectedIndex(columns.size() - 1);
  }

  /** A column ID from {@code label}: a key, unique among the columns. */
  String uniqueId(String label) {
    var base = new StringBuilder();
    for (var word : label.strip().split("[^A-Za-z0-9]+")) {
      if (word.isEmpty()) continue;
      base.append(
          base.isEmpty()
              ? word.substring(0, 1).toLowerCase(Locale.ROOT) + word.substring(1)
              : word.substring(0, 1).toUpperCase(Locale.ROOT) + word.substring(1));
    }
    var id = base.isEmpty() || !Character.isLetter(base.charAt(0)) ? "c" + base : base.toString();
    var taken = new HashSet<String>();
    for (var c : Collections.list(columns.elements())) taken.add(c.id());
    var candidate = id;
    for (int n = 2; taken.contains(candidate); n++) candidate = id + n;
    return candidate;
  }
}
