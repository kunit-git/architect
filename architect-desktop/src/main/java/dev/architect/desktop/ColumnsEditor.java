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
 * Edits a table's columns in a dialog: a table of them in display order, with buttons to add a
 * property, a relationship or a custom column, rename, remove and reorder. Nothing changes until
 * OK.
 */
final class ColumnsEditor {
  private final ViewEditor view;
  private final TableSpec spec;
  final List<Column> columns = new ArrayList<>();
  final RowTable<Column> table;

  ColumnsEditor(ViewEditor view, TableSpec spec) {
    this.view = view;
    this.spec = spec;
    columns.addAll(spec.columns());
    table =
        new RowTable<>(
            List.of(
                new RowTable.Col<>("Heading", Column::label),
                new RowTable.Col<>("Kind", ColumnsEditor::kind),
                new RowTable.Col<>("Shows", this::shows)));
    // The rows are the columns' display order, which the buttons change.
    table.setRowSorter(null);
    table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
    table.getAccessibleContext().setAccessibleName("Columns");
    table.setRows(columns);
    table.fit(12);
    table.onDoubleClick(this::rename);
  }

  /** The edited columns, or null when cancelled. */
  List<Column> edit() {
    var panel = new JPanel(new BorderLayout(8, 0));
    panel.add(new JScrollPane(table), BorderLayout.CENTER);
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
    return List.copyOf(columns);
  }

  static String kind(Column c) {
    return switch (c) {
      case Column.Property ignored -> "Property";
      case Column.Related ignored -> "Related";
      case Column.Custom ignored -> "Custom";
    };
  }

  /** What the column's cells hold. */
  String shows(Column c) {
    return switch (c) {
      case Column.Property p -> p.key();
      case Column.Related r ->
          (r.outgoing() ? "→ " : "← ")
              + view.typeLabel(r.relationship())
              + (r.outgoing() ? " targets" : " sources");
      case Column.Custom ignored -> "text you type in";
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
            .chooseRow(
                "Add Property Column",
                "Property:",
                List.of("Property", "Key"),
                offered.stream().map(p -> List.of(p.label(), p.key())).toList());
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
        dialogs.chooseRow(
            "Add Related Column",
            "Relationship:",
            List.of("Relationship", "Profile"),
            relationships.stream().map(r -> List.of(view.typeLabel(r), r.namespace())).toList());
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
    int i = table.selectedIndex();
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
    show(i);
  }

  void remove() {
    int i = table.selectedIndex();
    if (i < 0) return;
    columns.remove(i);
    show(Math.min(i, columns.size() - 1));
  }

  void move(int by) {
    int i = table.selectedIndex();
    int j = i + by;
    if (i < 0 || j < 0 || j >= columns.size()) return;
    var c = columns.remove(i);
    columns.add(j, c);
    show(j);
  }

  private void add(Column c) {
    columns.add(c);
    show(columns.size() - 1);
  }

  /** Shows the edited columns with the one at {@code selected} selected. */
  private void show(int selected) {
    table.setRows(columns);
    table.select(selected);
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
    for (var c : columns) taken.add(c.id());
    var candidate = id;
    for (int n = 2; taken.contains(candidate); n++) candidate = id + n;
    return candidate;
  }
}
