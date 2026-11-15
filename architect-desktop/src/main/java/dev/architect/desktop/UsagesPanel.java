package dev.architect.desktop;

import dev.architect.commands.generic.State;
import dev.architect.profiles.Connections;
import dev.architect.profiles.model.Names;
import java.awt.*;
import java.awt.event.*;
import java.util.*;
import java.util.List;
import java.util.function.Consumer;
import javax.swing.*;

/**
 * Where an item is used: items that reference it (types, targets, tagged values and other reference
 * properties, with the property's path), connections it is an end of (owner-derived ends included),
 * and the diagrams that show it; in a project, also the items and diagrams of other models that
 * reference or show it (as saved, marked ↗). Enter or a double click navigates to the usage.
 */
public final class UsagesPanel extends JPanel {
  private final DefaultListModel<Dialogs.Choice> items = new DefaultListModel<>();
  private final JList<Dialogs.Choice> list = new JList<>(items);
  private final JLabel title = new JLabel("Select an item and choose Find usages");
  private final Consumer<UUID> navigate;
  private UUID subject;
  private List<Dialogs.Choice> elsewhere = List.of();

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
            return super.getListCellRendererComponent(
                l, c.label() + "   —   " + c.detail(), index, selected, focus);
          }
        });
    list.addMouseListener(
        new MouseAdapter() {
          @Override
          public void mouseClicked(MouseEvent e) {
            if (e.getClickCount() == 2) openSelected();
          }
        });
    Keys.bind(list, KeyEvent.VK_ENTER, 0, "architect-open", this::openSelected);
    add(title, BorderLayout.NORTH);
    add(new JScrollPane(list), BorderLayout.CENTER);
  }

  public JList<Dialogs.Choice> usageList() {
    return list;
  }

  public String title() {
    return title.getText();
  }

  /** The item whose usages are shown, or null. */
  public UUID subject() {
    return subject;
  }

  /**
   * Lists the usages of {@code id} in {@code state}; refreshes when called again after edits,
   * keeping the usages from other models found for the same item.
   */
  public void show(State state, UUID id) {
    show(state, id, Objects.equals(id, subject) ? elsewhere : List.of());
  }

  /** Lists the usages of {@code id} in {@code state}, then {@code fromOtherModels}. */
  public void show(State state, UUID id, List<Dialogs.Choice> fromOtherModels) {
    items.clear();
    subject = id;
    elsewhere = List.copyOf(fromOtherModels);
    if (state == null || id == null) {
      title.setText("Select an item and choose Find usages");
      return;
    }
    var s = state.snapshot();
    if (!s.contains(id)) {
      title.setText("The item no longer exists");
      return;
    }
    for (var u : usages(state, id)) items.addElement(u);
    for (var u : elsewhere) items.addElement(u);
    title.setText(
        items.size()
            + " usage(s) of "
            + Names.kind(s, id).toLowerCase(Locale.ROOT)
            + " '"
            + Names.name(s, id)
            + "'"
            + (elsewhere.isEmpty() ? "" : ", " + elsewhere.size() + " in other models"));
  }

  /** References by source, then connections, then diagrams showing the item; each by label. */
  static List<Dialogs.Choice> usages(State state, UUID id) {
    var s = state.snapshot();
    var env = s.environment();
    var references = new ArrayList<Dialogs.Choice>();
    var connections = new ArrayList<Dialogs.Choice>();
    var listed = new HashSet<UUID>();
    for (var usage : state.index().incoming(id)) {
      if (!s.contains(usage.source())) continue;
      var property =
          s.item(usage.source())
              .flatMap(i -> env.property(i.stereotype(), usage.path().key()))
              .map(p -> p.label())
              .orElse(usage.path().toString());
      var source = s.item(usage.source()).orElseThrow();
      if (env.isConnection(source.stereotype())) {
        listed.add(source.id());
        connections.add(connection(state, source.id(), id));
        continue;
      }
      references.add(
          new Dialogs.Choice(
              usage.source(),
              Names.kind(s, usage.source()) + " " + Names.qualified(s, usage.source()),
              "refers to it as " + property.toLowerCase(Locale.ROOT),
              null));
    }
    for (var end : state.index().ends(id))
      if (listed.add(end.connection()) && s.contains(end.connection()))
        connections.add(connection(state, end.connection(), id));
    var diagrams = new TreeMap<UUID, Integer>();
    for (var viewId : state.index().views(id)) {
      var node = s.nodes().get(viewId);
      var edge = s.edges().get(viewId);
      var diagramId = node != null ? node.diagramId() : edge != null ? edge.diagramId() : null;
      if (diagramId != null && s.diagrams().containsKey(diagramId))
        diagrams.merge(diagramId, 1, Integer::sum);
    }
    var shown = new ArrayList<Dialogs.Choice>();
    diagrams.forEach(
        (diagramId, count) ->
            shown.add(
                new Dialogs.Choice(
                    diagramId,
                    "Diagram " + Names.qualified(s, diagramId),
                    "shows it" + (count > 1 ? " " + count + " times" : ""),
                    null)));
    Comparator<Dialogs.Choice> order =
        Comparator.comparing(Dialogs.Choice::label)
            .thenComparing(Dialogs.Choice::detail)
            .thenComparing(Dialogs.Choice::id);
    references.sort(order);
    connections.sort(order);
    shown.sort(order);
    var all = new ArrayList<>(references);
    all.addAll(connections);
    all.addAll(shown);
    return all;
  }

  /** A connection the item takes part in, with the roles it plays. */
  private static Dialogs.Choice connection(State state, UUID connection, UUID id) {
    var s = state.snapshot();
    var item = s.item(connection).orElseThrow();
    var roles = new TreeSet<String>();
    for (var e : Connections.ends(s.environment(), item))
      if (id.equals(e.target())) roles.add(e.role());
    var name = Names.name(s, connection);
    var kind = Names.kind(s, connection);
    return new Dialogs.Choice(
        connection,
        kind + (name.equals(kind) ? "" : " " + name),
        roles.isEmpty() ? "refers to it" : "has it as " + String.join(" and ", roles),
        null);
  }

  private void openSelected() {
    var choice = list.getSelectedValue();
    if (choice != null) navigate.accept(choice.id());
  }
}
