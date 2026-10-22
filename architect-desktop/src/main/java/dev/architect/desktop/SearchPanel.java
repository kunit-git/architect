package dev.architect.desktop;

import dev.architect.commands.ModelState;
import dev.architect.model.*;
import java.awt.*;
import java.awt.event.*;
import java.util.*;
import java.util.function.*;
import javax.swing.*;

/**
 * Scoped search (Ctrl+Shift+F): text in names and, optionally, documentation, in the whole model or
 * in the subtree of the element selected when the search starts, optionally limited to one kind.
 * Results stay current while the model changes. Enter or a double click navigates to a result.
 */
public final class SearchPanel extends JPanel {
  /** "All kinds", "Diagrams" or one element kind in the kind filter. */
  record KindFilter(String label, ElementKind kind, boolean elements, boolean diagrams) {
    @Override
    public String toString() {
      return label;
    }
  }

  private final JTextField query = new JTextField();
  private final JComboBox<String> scope = new JComboBox<>();
  private final JComboBox<KindFilter> kinds = new JComboBox<>();
  private final JCheckBox documentation = new JCheckBox("Also in documentation", true);
  private final DefaultListModel<Dialogs.Choice> items = new DefaultListModel<>();
  private final JList<Dialogs.Choice> results = new JList<>(items);
  private final JLabel summary = new JLabel("Type text and press Enter");
  private final Consumer<UUID> navigate;
  private final Supplier<UUID> selection;
  private ModelState state;
  private UUID scopeId;
  private boolean searched;

  /**
   * @param selection the element selected in the tree when a search starts (its subtree is offered
   *     as a scope), or null
   */
  public SearchPanel(Consumer<UUID> navigate, Supplier<UUID> selection) {
    super(new BorderLayout(2, 2));
    this.navigate = navigate;
    this.selection = selection;
    query.getAccessibleContext().setAccessibleName("Search text");
    scope.getAccessibleContext().setAccessibleName("Search scope");
    kinds.getAccessibleContext().setAccessibleName("Kind");
    documentation.setMnemonic('D');
    results.getAccessibleContext().setAccessibleName("Search results");
    kinds.addItem(new KindFilter("All kinds", null, true, true));
    kinds.addItem(new KindFilter("Diagrams", null, false, true));
    for (var kind : ElementKind.values())
      if (kind != ElementKind.MODEL)
        kinds.addItem(new KindFilter(Labels.kind(kind), kind, true, false));
    query.addActionListener(e -> run());
    scope.addActionListener(e -> rerun());
    kinds.addActionListener(e -> rerun());
    documentation.addActionListener(e -> rerun());
    results.setCellRenderer(
        new DefaultListCellRenderer() {
          @Override
          public Component getListCellRendererComponent(
              JList<?> l, Object value, int index, boolean selected, boolean focus) {
            var c = (Dialogs.Choice) value;
            super.getListCellRendererComponent(
                l, c.label() + "   —   " + c.detail(), index, selected, focus);
            setIcon(c.icon());
            return this;
          }
        });
    results.addMouseListener(
        new MouseAdapter() {
          @Override
          public void mouseClicked(MouseEvent e) {
            if (e.getClickCount() == 2) openSelected();
          }
        });
    ModelTreePanel.bind(results, KeyEvent.VK_ENTER, 0, "architect-open", this::openSelected);
    ModelTreePanel.bind(
        query,
        KeyEvent.VK_DOWN,
        0,
        "architect-results",
        () -> {
          if (!items.isEmpty()) {
            results.setSelectedIndex(0);
            results.requestFocusInWindow();
          }
        });

    var label = new JLabel("Find:");
    label.setDisplayedMnemonic('N');
    label.setLabelFor(query);
    var row = new JPanel(new BorderLayout(4, 0));
    row.add(label, BorderLayout.WEST);
    row.add(query, BorderLayout.CENTER);
    var options = new JPanel(new FlowLayout(FlowLayout.LEADING, 4, 0));
    var in = new JLabel("in");
    in.setLabelFor(scope);
    options.add(in);
    options.add(scope);
    options.add(kinds);
    options.add(documentation);
    row.add(options, BorderLayout.EAST);
    var top = new JPanel(new BorderLayout(2, 2));
    top.add(row, BorderLayout.NORTH);
    top.add(summary, BorderLayout.SOUTH);
    add(top, BorderLayout.NORTH);
    add(new JScrollPane(results), BorderLayout.CENTER);
    updateScopes();
  }

  public JTextField queryField() {
    return query;
  }

  public JList<Dialogs.Choice> resultList() {
    return results;
  }

  public JComboBox<String> scopeBox() {
    return scope;
  }

  public JComboBox<KindFilter> kindBox() {
    return kinds;
  }

  public JCheckBox documentationBox() {
    return documentation;
  }

  public String summary() {
    return summary.getText();
  }

  /**
   * Prepares a new search: offers the selected element's subtree as a scope (selected when it is
   * not the model root) and focuses the text field.
   */
  public void start() {
    updateScopes();
    query.selectAll();
    query.requestFocusInWindow();
  }

  private void updateScopes() {
    var selected = selection.get();
    var element =
        selected == null || state == null ? null : state.snapshot().elements().get(selected);
    scopeId = element == null || element.ownerId() == null ? null : element.id();
    var model = new DefaultComboBoxModel<String>();
    model.addElement("Whole model");
    if (scopeId != null)
      model.addElement(Labels.kind(element.kind()) + " '" + element.label() + "'");
    scope.setModel(model);
    scope.setSelectedIndex(scopeId == null ? 0 : 1);
  }

  /** Shows results for {@code newState}: re-runs the current search, or clears for no model. */
  public void show(ModelState newState) {
    state = newState;
    if (state == null) {
      items.clear();
      searched = false;
      summary.setText("No model open");
      return;
    }
    if (scopeId != null && !state.snapshot().elements().containsKey(scopeId)) updateScopes();
    rerun();
  }

  private void rerun() {
    if (searched) run();
  }

  /** Runs the search for the current text and options. */
  public void run() {
    items.clear();
    if (state == null) {
      summary.setText("No model open");
      return;
    }
    var text = query.getText().strip();
    if (text.isEmpty()) {
      searched = false;
      summary.setText("Type text and press Enter");
      return;
    }
    searched = true;
    var filter = (KindFilter) kinds.getSelectedItem();
    if (filter == null) filter = kinds.getItemAt(0);
    var kindSet = filter.kind() == null ? Set.<ElementKind>of() : Set.of(filter.kind());
    var scoped = scope.getSelectedIndex() == 1 ? scopeId : null;
    var hits =
        ModelSearch.search(
            state.snapshot(),
            state.index(),
            new ModelSearch.Query(
                text, scoped, kindSet, filter.diagrams(), documentation.isSelected()));
    for (var hit : hits) if (hit.diagram() || filter.elements()) items.addElement(choice(hit));
    summary.setText(
        items.size()
            + " result(s) for '"
            + text
            + "'"
            + (scoped == null ? "" : " in " + Labels.ref(state, scoped))
            + (items.isEmpty() ? "" : ". Enter opens the selected result."));
  }

  private Dialogs.Choice choice(ModelSearch.Hit hit) {
    var snapshot = state.snapshot();
    if (hit.diagram()) {
      var d = snapshot.diagrams().get(hit.id());
      return new Dialogs.Choice(
          d.id(),
          Labels.kind(d.kind()) + " " + d.name(),
          detail(hit, d.ownerId()),
          Labels.icon(d.kind()));
    }
    var e = snapshot.elements().get(hit.id());
    return new Dialogs.Choice(
        e.id(),
        (e.kind().isRelationship() ? "" : Labels.kind(e.kind()) + " ") + Labels.summary(state, e),
        detail(hit, e.ownerId()),
        Labels.icon(e.kind()));
  }

  private String detail(ModelSearch.Hit hit, UUID ownerId) {
    var path = ownerId == null ? "" : Labels.path(state, ownerId);
    var where = path.isEmpty() ? "in the model" : "in " + path;
    return hit.field().equals("documentation")
        ? where + " · documentation: " + hit.excerpt()
        : where;
  }

  private void openSelected() {
    var choice = results.getSelectedValue();
    if (choice != null) navigate.accept(choice.id());
  }
}
