package dev.architect.desktop;

import dev.architect.commands.CommandException;
import dev.architect.commands.generic.*;
import dev.architect.model.generic.Item;
import dev.architect.model.generic.Value;
import dev.architect.model.generic.Value.*;
import dev.architect.model.generic.ValuePath;
import dev.architect.profiles.*;
import dev.architect.profiles.model.Snapshot;
import java.awt.*;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.*;
import java.util.function.Consumer;
import javax.swing.*;
import javax.swing.border.TitledBorder;

/**
 * The property form of one item, generated from its stereotype's descriptors by {@link Forms}
 * (docs/profile-definition.md): text, number and boolean fields, enumeration choices, reference
 * pickers that offer only valid targets, collections whose members can be added, removed and
 * reordered, nested structures, and read-only derived and owner-derived values. A file-defined
 * stereotype gets a complete form without UI code. Each change is a {@link SetValue} of the whole
 * property, checked by the transaction's validation; a rejected value shows its findings and
 * changes nothing.
 */
final class ProfileModelForm extends JPanel {
  private final ProfileModelWorkspace workspace;
  private final Dialogs dialogs;
  private final Consumer<Exception> failures;
  private final JPanel fields = new JPanel(new GridBagLayout());
  private final JLabel header = new JLabel(" ");
  private final JLabel problem = new JLabel(" ");
  private UUID item;
  private final UserSettings settings;
  private final JToggleButton advancedToggle = new JToggleButton();
  private final JPanel advancedFields = new JPanel(new GridBagLayout());
  private boolean advancedExpanded;

  /** Component of each field by value path, for tests and keyboard focus. */
  private final Map<String, JComponent> editors = new LinkedHashMap<>();

  ProfileModelForm(
      ProfileModelWorkspace workspace,
      Dialogs dialogs,
      Consumer<Exception> failures,
      UserSettings settings) {
    super(new BorderLayout(0, 4));
    this.workspace = workspace;
    this.dialogs = dialogs;
    this.failures = failures;
    this.settings = settings;
    advancedExpanded = settings.integer("properties.advanced.expanded").orElse(0) != 0;
    advancedToggle.setHorizontalAlignment(SwingConstants.LEFT);
    advancedToggle.setToolTipText(
        "Show or hide less common properties and calculated summaries. Your choice is remembered.");
    advancedToggle.getAccessibleContext().setAccessibleName("Advanced properties");
    advancedToggle.addActionListener(
        e -> {
          advancedExpanded = advancedToggle.isSelected();
          settings.setInteger("properties.advanced.expanded", advancedExpanded ? 1 : 0);
          updateAdvanced();
        });
    setBorder(BorderFactory.createEmptyBorder(6, 6, 6, 6));
    header.setFont(header.getFont().deriveFont(Font.BOLD));
    problem.setForeground(new Color(0xB91C1C));
    add(header, BorderLayout.NORTH);
    var scroll = new JScrollPane(wrap(fields));
    scroll.setBorder(BorderFactory.createEmptyBorder());
    add(scroll, BorderLayout.CENTER);
    add(problem, BorderLayout.SOUTH);
    getAccessibleContext().setAccessibleName("Properties");
  }

  private static JPanel wrap(JComponent c) {
    var p = new JPanel(new BorderLayout());
    p.add(c, BorderLayout.NORTH);
    return p;
  }

  UUID item() {
    return item;
  }

  /**
   * The editor component of the field at {@code path} ({@code name}, {@code endpoints[0].port}).
   */
  Optional<JComponent> editor(String path) {
    return Optional.ofNullable(editors.get(path));
  }

  void show(UUID id) {
    item = id;
    rebuild();
  }

  /** Re-renders from the current state; called after every model change. */
  void rebuild() {
    fields.removeAll();
    advancedFields.removeAll();
    editors.clear();
    problem.setText(" ");
    var state = workspace.state();
    var current = state == null || item == null ? null : state.snapshot().item(item).orElse(null);
    if (current == null) {
      header.setText(" ");
      item = null;
      fields.revalidate();
      fields.repaint();
      return;
    }
    var s = state.snapshot();
    var env = s.environment();
    header.setText(
        env.stereotype(current.stereotype())
                .map(Stereotype::label)
                .orElse(current.stereotype().name())
            + " · "
            + ProfileModelTree.label(s, current.id()));
    var forms = new Forms(env, s);
    int row = 0;
    int advancedRow = 0;
    for (var field : forms.form(current)) {
      if (guidance(s, current, field).advanced())
        advancedRow = add(advancedFields, advancedRow, s, current, field);
      else row = add(fields, row, s, current, field);
    }
    if (advancedRow > 0) {
      var section = new JPanel(new BorderLayout(0, 4));
      section.add(advancedToggle, BorderLayout.NORTH);
      section.add(advancedFields, BorderLayout.CENTER);
      var constraints = new GridBagConstraints();
      constraints.gridx = 0;
      constraints.gridy = row++;
      constraints.gridwidth = 2;
      constraints.weightx = 1;
      constraints.fill = GridBagConstraints.HORIZONTAL;
      constraints.insets = new Insets(8, 0, 0, 0);
      fields.add(section, constraints);
      updateAdvanced();
    }
    var filler = new GridBagConstraints();
    filler.gridy = row;
    filler.weighty = 1;
    fields.add(Box.createGlue(), filler);
    fields.revalidate();
    fields.repaint();
  }

  private void updateAdvanced() {
    advancedToggle.setSelected(advancedExpanded);
    advancedToggle.setText((advancedExpanded ? "▾ " : "▸ ") + "Advanced");
    advancedFields.setVisible(advancedExpanded);
    fields.revalidate();
    fields.repaint();
  }

  private static PropertyDescriptor descriptor(Snapshot s, Item current, Forms.Field field) {
    var p = s.environment().property(current.stereotype(), field.path().key()).orElseThrow();
    for (var segment : field.path().segments().subList(1, field.path().segments().size()))
      if (segment instanceof String key)
        p = ((ValueType.Structure) p.type()).field(key).orElseThrow();
    return p;
  }

  private static FormPresentation.Guidance guidance(Snapshot s, Item current, Forms.Field field) {
    return s.environment()
        .formPresentation(current.stereotype(), descriptor(s, current, field), field.path().key());
  }

  private static String tooltip(Snapshot s, Item current, Forms.Field field) {
    var description = guidance(s, current, field).description();
    var p = descriptor(s, current, field);
    boolean readOnly =
        p.derived()
            || field instanceof Forms.Scalar scalar && !scalar.editable()
            || field instanceof Forms.Picker picker && !picker.editable();
    if (readOnly)
      description +=
          " Calculated from the model; edit the source elements or relationships to change it.";
    // Escape profile text before wrapping it for Swing's multiline tooltips.
    return "<html><body style='width: 300px'>"
        + description.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        + "</body></html>";
  }

  private int add(JPanel panel, int row, Snapshot s, Item current, Forms.Field field) {
    var label = new GridBagConstraints();
    label.gridx = 0;
    label.gridy = row;
    label.anchor = GridBagConstraints.NORTHWEST;
    label.insets = new Insets(3, 0, 3, 6);
    var value = new GridBagConstraints();
    value.gridx = 1;
    value.gridy = row;
    value.weightx = 1;
    value.fill = GridBagConstraints.HORIZONTAL;
    value.insets = new Insets(2, 0, 2, 0);
    switch (field) {
      case Forms.Collection c -> {
        var whole = new GridBagConstraints();
        whole.gridx = 0;
        whole.gridy = row;
        whole.gridwidth = 2;
        whole.weightx = 1;
        whole.fill = GridBagConstraints.HORIZONTAL;
        whole.insets = new Insets(4, 0, 4, 0);
        panel.add(collection(s, current, c), whole);
      }
      case Forms.Group g -> {
        var whole = new GridBagConstraints();
        whole.gridx = 0;
        whole.gridy = row;
        whole.gridwidth = 2;
        whole.weightx = 1;
        whole.fill = GridBagConstraints.HORIZONTAL;
        panel.add(group(s, current, g), whole);
      }
      default -> {
        var l = new JLabel(field.label() + ":");
        var editor = editor(s, current, field);
        l.setLabelFor(editor);
        var help = tooltip(s, current, field);
        l.setToolTipText(help);
        editor.setToolTipText(help);
        editor
            .getAccessibleContext()
            .setAccessibleDescription(guidance(s, current, field).description());
        editor.getAccessibleContext().setAccessibleName(field.label());
        editors.put(field.path().toString(), editor);
        panel.add(l, label);
        panel.add(editor, value);
      }
    }
    return row + 1;
  }

  private JComponent group(Snapshot s, Item current, Forms.Group g) {
    var panel = new JPanel(new GridBagLayout());
    panel.setBorder(new TitledBorder(g.label()));
    panel.setToolTipText(tooltip(s, current, g));
    int row = 0;
    for (var f : g.fields()) row = add(panel, row, s, current, f);
    return panel;
  }

  private JComponent collection(Snapshot s, Item current, Forms.Collection c) {
    var panel = new JPanel(new GridBagLayout());
    panel.setBorder(new TitledBorder(c.label()));
    panel.setToolTipText(tooltip(s, current, c));
    int row = 0;
    var members = c.members();
    for (int i = 0; i < members.size(); i++) {
      var member = members.get(i);
      var memberPanel = new JPanel(new GridBagLayout());
      int r = 0;
      if (member instanceof Forms.Group g)
        for (var f : g.fields()) r = add(memberPanel, r, s, current, f);
      else r = add(memberPanel, r, s, current, member);
      var buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 2, 0));
      int index = i;
      if (c.ordered()) {
        buttons.add(
            button(
                "↑",
                c.label() + " " + (i + 1) + " up",
                index > 0,
                () -> move(c, index, index - 1)));
        buttons.add(
            button(
                "↓",
                c.label() + " " + (i + 1) + " down",
                index < members.size() - 1,
                () -> move(c, index, index + 1)));
      }
      buttons.add(
          button("Remove", "Remove " + c.label() + " " + (i + 1), true, () -> remove(member)));
      var gc = new GridBagConstraints();
      gc.gridx = 0;
      gc.gridy = r;
      gc.gridwidth = 2;
      gc.anchor = GridBagConstraints.EAST;
      memberPanel.add(buttons, gc);
      memberPanel.setBorder(
          BorderFactory.createMatteBorder(i == 0 ? 0 : 1, 0, 0, 0, Color.LIGHT_GRAY));
      var mc = new GridBagConstraints();
      mc.gridx = 0;
      mc.gridy = row++;
      mc.weightx = 1;
      mc.fill = GridBagConstraints.HORIZONTAL;
      panel.add(memberPanel, mc);
    }
    var add = button("Add", "Add " + c.label(), c.canAdd(), () -> add(c));
    editors.put(c.path() + "+", add);
    var ac = new GridBagConstraints();
    ac.gridx = 0;
    ac.gridy = row;
    ac.anchor = GridBagConstraints.WEST;
    panel.add(add, ac);
    return panel;
  }

  private static JButton button(String text, String accessible, boolean enabled, Runnable action) {
    var b = new JButton(text);
    b.setEnabled(enabled);
    b.getAccessibleContext().setAccessibleName(accessible);
    b.setToolTipText(accessible);
    b.addActionListener(e -> action.run());
    return b;
  }

  private JComponent editor(Snapshot s, Item current, Forms.Field field) {
    return switch (field) {
      case Forms.Scalar sc -> scalar(sc);
      case Forms.Choice ch -> {
        var box = new JComboBox<String>();
        box.addItem("");
        for (var l : ch.literals()) box.addItem(l);
        box.setSelectedItem(ch.value() instanceof Literal l ? l.name() : "");
        box.addActionListener(
            e -> {
              var chosen = (String) box.getSelectedItem();
              var next = chosen == null || chosen.isEmpty() ? null : new Literal(chosen);
              if (!Objects.equals(next, ch.value())) set(ch.path(), next);
            });
        yield box;
      }
      case Forms.Picker p -> {
        var box = new JComboBox<Choice>();
        box.addItem(new Choice(null, "(none)"));
        var candidates = new ArrayList<>(p.candidates());
        var current_ = p.value() instanceof Ref r ? r.target() : null;
        if (current_ != null && !candidates.contains(current_)) candidates.add(current_);
        Choice selected = box.getItemAt(0);
        for (var id : candidates) {
          var c = new Choice(id, ProfileModelTree.label(s, id));
          box.addItem(c);
          if (id.equals(current_)) selected = c;
        }
        // Elements of the project's other models that fit the reference (docs/projects.md).
        for (var f : foreignTargets(p.path())) {
          if (candidates.contains(f.id())) continue;
          box.addItem(new Choice(f.id(), f.label()));
        }
        box.setSelectedItem(selected);
        box.setEnabled(p.editable());
        box.addActionListener(
            e -> {
              var chosen = (Choice) box.getSelectedItem();
              var next = chosen == null || chosen.id() == null ? null : new Ref(chosen.id());
              if (!Objects.equals(next, p.value())) set(p.path(), next);
            });
        yield box;
      }
      default -> throw new IllegalArgumentException(field.toString());
    };
  }

  /** An element of another model of the project a reference may point at. */
  record ForeignTarget(UUID id, String label, String detail) {}

  /**
   * The items of the project's other models that the reference at {@code path} of the current item
   * accepts: a stereotype this model's profile knows and the reference allows.
   */
  java.util.List<ForeignTarget> foreignTargets(ValuePath path) {
    var current = current();
    var state = workspace.state();
    if (current == null || state == null) return java.util.List.of();
    var env = state.snapshot().environment();
    var descriptor = env.property(current.stereotype(), path.key()).orElse(null);
    if (descriptor == null) return java.util.List.of();
    for (var segment : path.segments().subList(1, path.segments().size()))
      if (segment instanceof String key && descriptor.type() instanceof ValueType.Structure st)
        descriptor = st.field(key).orElse(null);
    if (descriptor == null || !(descriptor.type() instanceof ValueType.Reference reference))
      return java.util.List.of();
    var out = new ArrayList<ForeignTarget>();
    for (var f : state.foreign().all()) {
      var stereotype = f.item().stereotype();
      if (env.stereotype(stereotype).isEmpty() || !env.isAnyOf(stereotype, reference.targets()))
        continue;
      var name =
          f.item().get("name").orElse(null) instanceof Text t && !t.value().isBlank()
              ? t.value()
              : stereotype.name();
      out.add(
          new ForeignTarget(
              f.item().id(),
              name + " — " + f.modelName() + " ↗",
              stereotype.name() + " in " + f.modelName()));
    }
    return out;
  }

  /** A reference picker entry. */
  record Choice(UUID id, String label) {
    @Override
    public String toString() {
      return label;
    }
  }

  private JComponent scalar(Forms.Scalar sc) {
    if (sc.type() == ValueType.Primitive.BOOLEAN) {
      var check = new JCheckBox();
      check.setSelected(sc.value() instanceof Bool b && b.value());
      check.setEnabled(sc.editable());
      check.addActionListener(e -> set(sc.path(), new Bool(check.isSelected())));
      return check;
    }
    var text = sc.value() == null ? "" : display(sc.value());
    var field = new JTextField(text, 16);
    field.setEditable(sc.editable());
    Runnable commit =
        () -> {
          var entered = field.getText();
          if (entered.equals(text)) return;
          Value next;
          try {
            next = parse(sc.type(), entered);
          } catch (NumberFormatException e) {
            problem.setText(sc.label() + ": not a " + sc.type().jsonName());
            return;
          }
          set(sc.path(), next);
        };
    field.addActionListener(e -> commit.run());
    field.addFocusListener(
        new java.awt.event.FocusAdapter() {
          @Override
          public void focusLost(java.awt.event.FocusEvent e) {
            if (field.isDisplayable()) commit.run();
          }
        });
    return field;
  }

  private static String display(Value v) {
    return switch (v) {
      case Text t -> t.value();
      case Int i -> i.value().toString();
      case Decimal d -> d.value().toPlainString();
      default -> v.toString();
    };
  }

  /** Text to a typed value; empty text removes an optional value. */
  static Value parse(ValueType.Primitive type, String text) {
    if (text.isEmpty() && type != ValueType.Primitive.TEXT) return null;
    return switch (type) {
      case TEXT -> new Text(text);
      case INTEGER -> new Int(new BigInteger(text.strip()));
      case DECIMAL -> new Decimal(new BigDecimal(text.strip()));
      case BOOLEAN -> new Bool(Boolean.parseBoolean(text.strip()));
    };
  }

  // ------------------------------------------------------------------ edits

  void set(ValuePath path, Value value) {
    execute(new SetValue(item, path, value));
  }

  private void add(Forms.Collection c) {
    var current = current();
    if (current == null) return;
    var snapshot = workspace.state().snapshot();
    var env = snapshot.environment();
    var descriptor = env.property(current.stereotype(), c.path().key()).orElseThrow();
    for (var segment : c.path().segments().subList(1, c.path().segments().size()))
      if (segment instanceof String key)
        descriptor = ((ValueType.Structure) descriptor.type()).field(key).orElseThrow();
    if (descriptor.type() instanceof ValueType.Reference reference) {
      var candidates =
          snapshot.items().stream()
              .filter(i -> env.isAnyOf(i.stereotype(), reference.targets()))
              .map(
                  i ->
                      new Dialogs.Choice(
                          i.id(),
                          ProfileModelTree.label(snapshot, i.id()),
                          i.stereotype().name(),
                          null))
              .toList();
      var all = new ArrayList<>(candidates);
      for (var f : foreignTargets(c.path()))
        all.add(new Dialogs.Choice(f.id(), f.label(), f.detail(), null));
      var selected = dialogs.pick("Add " + c.label(), all);
      if (selected == null) return;
      var members =
          new ArrayList<Value>(
              Values.get(current, c.path())
                  .filter(Many.class::isInstance)
                  .map(v -> ((Many) v).values())
                  .orElse(java.util.List.of()));
      members.add(new Ref(selected));
      whole(c.path(), Values.set(current, c.path(), new Many(members)));
      return;
    }
    var forms = new Forms(env, snapshot);
    var edited = forms.add(current, c.path(), UUID::randomUUID).item();
    whole(c.path(), edited);
  }

  private void remove(Forms.Field member) {
    var current = current();
    if (current == null) return;
    var forms = new Forms(workspace.state().snapshot().environment(), workspace.state().snapshot());
    whole(member.path(), forms.remove(current, member.path()).item());
  }

  private void move(Forms.Collection c, int from, int to) {
    var current = current();
    if (current == null) return;
    var forms = new Forms(workspace.state().snapshot().environment(), workspace.state().snapshot());
    whole(c.path(), forms.move(current, c.path().index(from), to).item());
  }

  /**
   * Sets the whole top-level property that contains {@code path} to its value in {@code edited}.
   */
  private void whole(ValuePath path, Item edited) {
    var key = ValuePath.of(path.key());
    execute(new SetValue(item, key, edited.values().get(path.key())));
  }

  private Item current() {
    var state = workspace.state();
    return state == null || item == null ? null : state.snapshot().item(item).orElse(null);
  }

  private void execute(Edit edit) {
    try {
      workspace.execute(edit);
    } catch (CommandException e) {
      problem.setText(
          e.problems().stream()
              .map(d -> d.code() + ": " + d.message())
              .reduce((a, b) -> a + "; " + b)
              .orElse(e.getMessage()));
      failures.accept(e);
      SwingUtilities.invokeLater(this::rebuildKeepingProblem);
    }
  }

  private void rebuildKeepingProblem() {
    var text = problem.getText();
    rebuild();
    problem.setText(text);
  }

  String problemText() {
    return problem.getText();
  }
}
