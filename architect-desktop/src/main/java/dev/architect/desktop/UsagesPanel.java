package dev.architect.desktop;

import dev.architect.commands.ModelState;
import dev.architect.model.*;
import java.awt.*;
import java.awt.event.*;
import java.util.*;
import java.util.List;
import java.util.function.Consumer;
import javax.swing.*;

/**
 * Where an element is used: elements that reference it (types, relationship ends, generalizations,
 * connector ends), for an interface the classes, components and ports that provide or require it
 * (derived, including inherited and port interfaces), and the diagrams that show it. Enter or a
 * double click navigates to the usage.
 */
public final class UsagesPanel extends JPanel {
  private final DefaultListModel<Dialogs.Choice> items = new DefaultListModel<>();
  private final JList<Dialogs.Choice> list = new JList<>(items);
  private final JLabel title = new JLabel("Select an element and choose Find usages");
  private final Consumer<UUID> navigate;
  private UUID subject;

  public UsagesPanel(Consumer<UUID> navigate) {
    super(new BorderLayout(2, 2));
    this.navigate = navigate;
    list.getAccessibleContext().setAccessibleName("Usages");
    list.setCellRenderer(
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
    list.addMouseListener(
        new MouseAdapter() {
          @Override
          public void mouseClicked(MouseEvent e) {
            if (e.getClickCount() == 2) openSelected();
          }
        });
    ModelTreePanel.bind(list, KeyEvent.VK_ENTER, 0, "architect-open", this::openSelected);
    add(title, BorderLayout.NORTH);
    add(new JScrollPane(list), BorderLayout.CENTER);
  }

  public JList<Dialogs.Choice> usageList() {
    return list;
  }

  public String title() {
    return title.getText();
  }

  /** The element whose usages are shown, or null. */
  public UUID subject() {
    return subject;
  }

  /** Lists the usages of {@code id} in {@code state}; refreshes when called again after edits. */
  public void show(ModelState state, UUID id) {
    items.clear();
    subject = id;
    if (state == null || id == null) {
      title.setText("Select an element and choose Find usages");
      return;
    }
    var element = state.snapshot().elements().get(id);
    if (element == null) {
      title.setText("The element no longer exists");
      return;
    }
    for (var u : usages(state, id)) items.addElement(u);
    title.setText(
        items.size()
            + " usage(s) of "
            + Labels.kind(element.kind()).toLowerCase(Locale.ROOT)
            + " '"
            + element.label()
            + "'");
  }

  /** Incoming references by source, then diagrams showing the element, each sorted by label. */
  static List<Dialogs.Choice> usages(ModelState state, UUID id) {
    var snapshot = state.snapshot();
    var references = new ArrayList<Dialogs.Choice>();
    for (var usage : state.index().incoming(id)) {
      var source = snapshot.elements().get(usage.sourceId());
      if (source == null) continue;
      references.add(
          new Dialogs.Choice(
              source.id(),
              // Relationship summaries already name their kind.
              (source.kind().isRelationship() ? "" : Labels.kind(source.kind()) + " ")
                  + Labels.summary(state, source),
              "refers to it as " + Labels.property(usage.field()).toLowerCase(Locale.ROOT),
              Labels.icon(source.kind())));
    }
    var roles = new ArrayList<Dialogs.Choice>();
    if (snapshot.elements().get(id) instanceof UmlInterface) {
      var lookup = ComponentRules.lookup(snapshot, state.index());
      for (var e : snapshot.elements().values()) {
        if (!(e instanceof UmlClass || e instanceof UmlComponent || e instanceof UmlPort)) continue;
        var interfaces = ComponentRules.interfaces(lookup, e.id());
        var verbs = new ArrayList<String>();
        if (interfaces.provided().contains(id)) verbs.add("provides it");
        if (interfaces.required().contains(id)) verbs.add("requires it");
        if (!verbs.isEmpty())
          roles.add(
              new Dialogs.Choice(
                  e.id(),
                  Labels.kind(e.kind()) + " " + Labels.summary(state, e),
                  String.join(" and ", verbs),
                  Labels.icon(e.kind())));
      }
    }
    var diagrams = new TreeMap<UUID, Integer>();
    for (var viewId : state.index().views(id)) {
      var node = snapshot.nodes().get(viewId);
      var edge = snapshot.edges().get(viewId);
      var diagramId = node != null ? node.diagramId() : edge != null ? edge.diagramId() : null;
      if (diagramId != null && snapshot.diagrams().containsKey(diagramId))
        diagrams.merge(diagramId, 1, Integer::sum);
    }
    var shown = new ArrayList<Dialogs.Choice>();
    diagrams.forEach(
        (diagramId, count) -> {
          var d = snapshot.diagrams().get(diagramId);
          shown.add(
              new Dialogs.Choice(
                  diagramId,
                  Labels.kind(d.kind()) + " " + d.name(),
                  "shows it" + (count > 1 ? " " + count + " times" : ""),
                  Labels.icon(d.kind())));
        });
    Comparator<Dialogs.Choice> order =
        Comparator.comparing(Dialogs.Choice::label)
            .thenComparing(Dialogs.Choice::detail)
            .thenComparing(Dialogs.Choice::id);
    references.sort(order);
    roles.sort(order);
    shown.sort(order);
    var all = new ArrayList<>(references);
    all.addAll(roles);
    all.addAll(shown);
    return all;
  }

  private void openSelected() {
    var choice = list.getSelectedValue();
    if (choice != null) navigate.accept(choice.id());
  }
}
