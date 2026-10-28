package dev.architect.desktop;

import dev.architect.commands.generic.State;
import dev.architect.model.generic.Item;
import dev.architect.model.generic.StereotypeId;
import dev.architect.model.generic.Value;
import dev.architect.profiles.model.Names;
import java.awt.*;
import java.awt.event.*;
import java.util.*;
import java.util.function.Consumer;
import java.util.function.Supplier;
import javax.swing.*;

/**
 * Scoped search (Ctrl+Shift+F): text in names and, optionally, documentation, in the whole model or
 * in the subtree of the item selected when the search starts, optionally limited to one stereotype
 * of the model's profile (its specializations included) or to diagrams. Results stay current while
 * the model changes. Enter or a double click navigates to a result.
 */
public final class SearchPanel extends JPanel {
  /** "All kinds", "Diagrams" or one stereotype in the kind filter. */
  record KindFilter(String label, StereotypeId stereotype, boolean items, boolean diagrams) {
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
  private State state;
  private String environment;
  private UUID scopeId;
  private boolean searched;

  /**
   * @param selection the item selected in the tree when a search starts (its subtree is offered as
   *     a scope), or null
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
            return super.getListCellRendererComponent(
                l, c.label() + "   —   " + c.detail(), index, selected, focus);
          }
        });
    results.addMouseListener(
        new MouseAdapter() {
          @Override
          public void mouseClicked(MouseEvent e) {
            if (e.getClickCount() == 2) openSelected();
          }
        });
    Keys.bind(results, KeyEvent.VK_ENTER, 0, "architect-open", this::openSelected);
    Keys.bind(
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
    updateKinds();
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
   * Prepares a new search: offers the selected item's subtree as a scope (selected when it is not
   * the model root) and focuses the text field.
   */
  public void start() {
    updateScopes();
    query.selectAll();
    query.requestFocusInWindow();
  }

  /** The kind filter: every concrete stereotype of the profile, by label. */
  private void updateKinds() {
    var model = new DefaultComboBoxModel<KindFilter>();
    model.addElement(new KindFilter("All kinds", null, true, true));
    model.addElement(new KindFilter("Diagrams", null, false, true));
    if (state != null) {
      var env = state.snapshot().environment();
      env.stereotypes().stream()
          .filter(st -> !st.isAbstract() && !st.id().equals(env.rootStereotype()))
          .sorted(Comparator.comparing(st -> st.label()))
          .forEach(st -> model.addElement(new KindFilter(st.label(), st.id(), true, false)));
    }
    kinds.setModel(model);
  }

  private void updateScopes() {
    var selected = selection.get();
    var item =
        selected == null || state == null ? null : state.snapshot().item(selected).orElse(null);
    scopeId = item == null || item.ownerId() == null ? null : item.id();
    var model = new DefaultComboBoxModel<String>();
    model.addElement("Whole model");
    if (scopeId != null)
      model.addElement(
          Names.kind(state.snapshot(), scopeId)
              + " '"
              + Names.name(state.snapshot(), scopeId)
              + "'");
    scope.setModel(model);
    scope.setSelectedIndex(scopeId == null ? 0 : 1);
  }

  /** Shows results for {@code newState}: re-runs the current search, or clears for no model. */
  public void show(State newState) {
    state = newState;
    if (state == null) {
      items.clear();
      searched = false;
      environment = null;
      summary.setText("No model open");
      return;
    }
    if (!state.environment().equals(environment)) {
      environment = state.environment();
      updateKinds();
    }
    if (scopeId != null && !state.snapshot().contains(scopeId)) updateScopes();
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
    var scoped = scope.getSelectedIndex() == 1 ? scopeId : null;
    var s = state.snapshot();
    var env = s.environment();
    var needle = text.toLowerCase(Locale.ROOT);
    var hits = new ArrayList<Dialogs.Choice>();
    if (filter.items())
      for (var item : s.items()) {
        if (item.ownerId() == null) continue;
        if (filter.stereotype() != null && !env.isA(item.stereotype(), filter.stereotype()))
          continue;
        if (scoped != null && !within(item.id(), scoped)) continue;
        var where = match(item, needle);
        if (where != null) hits.add(choice(item.id(), where));
      }
    if (filter.diagrams())
      for (var d : s.diagrams().values()) {
        if (scoped != null && !within(d.ownerId(), scoped)) continue;
        String where = null;
        if (d.name().toLowerCase(Locale.ROOT).contains(needle)) where = "";
        else if (documentation.isSelected()
            && d.documentation().toLowerCase(Locale.ROOT).contains(needle))
          where = excerpt(d.documentation(), needle);
        if (where != null) hits.add(choice(d.id(), where));
      }
    hits.sort(
        Comparator.comparing(Dialogs.Choice::label)
            .thenComparing(Dialogs.Choice::detail)
            .thenComparing(Dialogs.Choice::id));
    for (var h : hits) items.addElement(h);
    summary.setText(
        items.size()
            + " result(s) for '"
            + text
            + "'"
            + (scoped == null ? "" : " in " + Names.qualified(s, scoped))
            + (items.isEmpty() ? "" : ". Enter opens the selected result."));
  }

  /** "" for a name match, an excerpt for a documentation match, or null. */
  private String match(Item item, String needle) {
    var s = state.snapshot();
    if (Names.name(s, item.id()).toLowerCase(Locale.ROOT).contains(needle)) return "";
    if (documentation.isSelected()
        && item.get("documentation").orElse(null) instanceof Value.Text t
        && t.value().toLowerCase(Locale.ROOT).contains(needle)) return excerpt(t.value(), needle);
    return null;
  }

  private static String excerpt(String text, String needle) {
    int at = text.toLowerCase(Locale.ROOT).indexOf(needle);
    int from = Math.max(0, at - 30);
    int to = Math.min(text.length(), at + needle.length() + 30);
    return (from > 0 ? "…" : "")
        + text.substring(from, to).replace('\n', ' ')
        + (to < text.length() ? "…" : "");
  }

  /** True when {@code id} is {@code scope} or owned by it, directly or indirectly. */
  private boolean within(UUID id, UUID scope) {
    var s = state.snapshot();
    var seen = new HashSet<UUID>();
    for (var at = id; at != null && seen.add(at); at = s.item(at).map(Item::ownerId).orElse(null))
      if (at.equals(scope)) return true;
    return false;
  }

  private Dialogs.Choice choice(UUID id, String excerpt) {
    var s = state.snapshot();
    var d = s.diagrams().get(id);
    var owner = d != null ? d.ownerId() : s.item(id).map(Item::ownerId).orElse(null);
    var path = owner == null ? "" : Names.qualified(s, owner);
    var where = path.isEmpty() || owner.equals(s.modelId()) ? "in the model" : "in " + path;
    return new Dialogs.Choice(
        id,
        (d != null ? "Diagram" : Names.kind(s, id)) + " " + Names.name(s, id),
        excerpt.isEmpty() ? where : where + " · documentation: " + excerpt,
        null);
  }

  private void openSelected() {
    var choice = results.getSelectedValue();
    if (choice != null) navigate.accept(choice.id());
  }
}
