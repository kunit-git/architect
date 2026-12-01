package dev.architect.desktop;

import dev.architect.commands.CommandException;
import dev.architect.commands.generic.*;
import dev.architect.model.generic.Item;
import dev.architect.model.generic.Value;
import dev.architect.model.generic.Value.*;
import dev.architect.model.generic.ValuePath;
import dev.architect.profiles.*;
import dev.architect.profiles.model.ForeignModels;
import dev.architect.profiles.model.Names;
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

  /** True while an element of another model is shown: nothing can be edited. */
  private boolean readOnly;

  private Consumer<UUID> openForeign;
  private final UserSettings settings;
  private final Section advanced;
  private final Section calculated;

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
    advanced =
        new Section(
            "Advanced",
            "Advanced properties",
            "properties.advanced.expanded",
            "Show or hide less common properties. Your choice is remembered.");
    calculated =
        new Section(
            "Calculated",
            "Calculated properties",
            "properties.calculated.expanded",
            "Show or hide values calculated from the model (provided and required interfaces,"
                + " qualified names, keywords…): read-only, edited through the elements they come"
                + " from. Your choice is remembered.");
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

  /** What opens the model of an element of another model, at that element. */
  void onOpenForeign(Consumer<UUID> open) {
    openForeign = open;
  }

  /** True when the item shown belongs to another model of the project and is read-only. */
  boolean readOnly() {
    return readOnly;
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
    advanced.fields.removeAll();
    calculated.fields.removeAll();
    editors.clear();
    problem.setText(" ");
    readOnly = false;
    var state = workspace.state();
    var current = state == null || item == null ? null : state.snapshot().item(item).orElse(null);
    if (current == null && state != null && item != null) {
      var foreign = state.foreign().find(item).orElse(null);
      if (foreign != null) {
        showForeign(state, foreign);
        return;
      }
    }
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
    layout(s, current, 0);
  }

  /**
   * Shows an element of another model of the project, shown on this model's diagrams, read-only
   * with that model's profile and names, as saved (docs/projects.md); a button opens its model.
   */
  private void showForeign(State state, ForeignModels.Foreign foreign) {
    readOnly = true;
    var s = state.foreign().snapshot(foreign.model()).orElse(null);
    var env = s == null ? state.snapshot().environment() : s.environment();
    var stereotype = foreign.item().stereotype();
    header.setText(
        env.stereotype(stereotype).map(Stereotype::label).orElse(stereotype.name())
            + " · "
            + state.foreign().sourceName(foreign, state.snapshot().environment())
            + " "
            + dev.architect.diagrams.profile.ProfileScene.FOREIGN_MARK);
    var banner = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
    var note = new JLabel("From " + foreign.modelName() + ", read-only.  ");
    banner.add(note);
    var open =
        button(
            "Open in " + foreign.modelName(),
            "Open " + foreign.modelName() + " at this element",
            openForeign != null,
            () -> openForeign.accept(foreign.item().id()));
    editors.put("architect:open-model", open);
    banner.add(open);
    var c = new GridBagConstraints();
    c.gridx = 0;
    c.gridy = 0;
    c.gridwidth = 2;
    c.weightx = 1;
    c.anchor = GridBagConstraints.WEST;
    c.insets = new Insets(0, 0, 6, 0);
    fields.add(banner, c);
    if (s == null || env.stereotype(stereotype).isEmpty()) {
      // Its model cannot be read now, or its profile is unknown here: only what the diagram shows.
      var filler = new GridBagConstraints();
      filler.gridy = 1;
      filler.weighty = 1;
      fields.add(Box.createGlue(), filler);
      fields.revalidate();
      fields.repaint();
      return;
    }
    layout(s, foreign.item(), 1);
  }

  /** Lays out the form of {@code current}, an item of {@code s}, from {@code row} down. */
  private void layout(Snapshot s, Item current, int row) {
    var env = s.environment();
    var forms = new Forms(env, s);
    int advancedRow = 0;
    int calculatedRow = 0;
    // Calculated values matter to few users: they get their own section, after the advanced one.
    for (var field : forms.form(current)) {
      if (descriptor(s, current, field).derived())
        calculatedRow = add(calculated.fields, calculatedRow, s, current, field);
      else if (guidance(s, current, field).advanced())
        advancedRow = add(advanced.fields, advancedRow, s, current, field);
      else row = add(fields, row, s, current, field);
    }
    if (advancedRow > 0) row = advanced.place(row);
    if (calculatedRow > 0) row = calculated.place(row);
    var filler = new GridBagConstraints();
    filler.gridy = row;
    filler.weighty = 1;
    fields.add(Box.createGlue(), filler);
    fields.revalidate();
    fields.repaint();
  }

  /** A collapsible group of fields below the main ones, its expansion remembered per user. */
  private final class Section {
    final JToggleButton toggle = new JToggleButton();
    final JPanel fields = new JPanel(new GridBagLayout());
    private final String title;
    private boolean expanded;

    Section(String title, String accessibleName, String setting, String tooltip) {
      this.title = title;
      expanded = settings.integer(setting).orElse(0) != 0;
      toggle.setHorizontalAlignment(SwingConstants.LEFT);
      toggle.setToolTipText(tooltip);
      toggle.getAccessibleContext().setAccessibleName(accessibleName);
      toggle.addActionListener(
          e -> {
            expanded = toggle.isSelected();
            settings.setInteger(setting, expanded ? 1 : 0);
            update();
          });
    }

    /** Adds the section to the form at {@code row}; the next free row. */
    int place(int row) {
      var section = new JPanel(new BorderLayout(0, 4));
      section.add(toggle, BorderLayout.NORTH);
      section.add(fields, BorderLayout.CENTER);
      var constraints = new GridBagConstraints();
      constraints.gridx = 0;
      constraints.gridy = row;
      constraints.gridwidth = 2;
      constraints.weightx = 1;
      constraints.fill = GridBagConstraints.HORIZONTAL;
      constraints.insets = new Insets(8, 0, 0, 0);
      ProfileModelForm.this.fields.add(section, constraints);
      update();
      return row + 1;
    }

    private void update() {
      toggle.setSelected(expanded);
      toggle.setText((expanded ? "▾ " : "▸ ") + title);
      fields.setVisible(expanded);
      ProfileModelForm.this.fields.revalidate();
      ProfileModelForm.this.fields.repaint();
    }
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
    // A calculated list (a port's provided interfaces) stores nothing: its buttons are disabled.
    var d = descriptor(s, current, c);
    var members = c.members();
    for (int i = 0; i < members.size(); i++) {
      var member = members.get(i);
      var memberPanel = new JPanel(new GridBagLayout());
      int r = 0;
      if (member instanceof Forms.Group g)
        for (var f : g.fields()) r = add(memberPanel, r, s, current, f);
      else r = add(memberPanel, r, s, current, member);
      // Another model's element is only viewed: no buttons that would change it.
      if (!readOnly) {
        var buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 2, 0));
        int index = i;
        if (c.ordered()) {
          buttons.add(
              button(
                  "↑",
                  c.label() + " " + (i + 1) + " up",
                  !d.derived() && index > 0,
                  () -> move(c, index, index - 1)));
          buttons.add(
              button(
                  "↓",
                  c.label() + " " + (i + 1) + " down",
                  !d.derived() && index < members.size() - 1,
                  () -> move(c, index, index + 1)));
        }
        buttons.add(
            button(
                "Remove",
                "Remove " + c.label() + " " + (i + 1),
                !d.derived(),
                () -> remove(member)));
        var gc = new GridBagConstraints();
        gc.gridx = 0;
        gc.gridy = r;
        gc.gridwidth = 2;
        gc.anchor = GridBagConstraints.EAST;
        memberPanel.add(buttons, gc);
      }
      memberPanel.setBorder(
          BorderFactory.createMatteBorder(i == 0 ? 0 : 1, 0, 0, 0, Color.LIGHT_GRAY));
      var mc = new GridBagConstraints();
      mc.gridx = 0;
      mc.gridy = row++;
      mc.weightx = 1;
      mc.fill = GridBagConstraints.HORIZONTAL;
      panel.add(memberPanel, mc);
    }
    var ac = new GridBagConstraints();
    ac.gridx = 0;
    ac.gridy = row;
    ac.anchor = GridBagConstraints.WEST;
    if (readOnly) {
      if (members.isEmpty()) panel.add(new JLabel("(none)"), ac);
      return panel;
    }
    // A list of references is chosen as a whole, with check boxes; other lists add one member.
    var add =
        d.type() instanceof ValueType.Reference
            ? button("Choose…", "Choose " + c.label(), !d.derived(), () -> add(c))
            : button("Add", "Add " + c.label(), c.canAdd(), () -> add(c));
    editors.put(c.path() + "+", add);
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
    if (readOnly) return viewOnly(s, field);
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
        // A button showing the target; it opens the reference dialog (kind, then element).
        var target = p.value() instanceof Ref r ? r.target() : null;
        var text = target == null ? "(none)" : ProfileModelTree.label(s, target);
        var button = new JButton(p.editable() ? text + "  …" : text);
        button.setHorizontalAlignment(SwingConstants.LEFT);
        var item = target == null ? null : s.item(target).orElse(null);
        if (item != null) button.setIcon(TreeIcons.forItem(s, item));
        button.setEnabled(p.editable());
        button.addActionListener(e -> choose(p));
        yield button;
      }
      default -> throw new IllegalArgumentException(field.toString());
    };
  }

  /**
   * Asks for the single reference {@code p}'s target: a member of a list is replaced (it is removed
   * with its Remove button), an optional reference may also be cleared ("None").
   */
  private void choose(Forms.Picker p) {
    var current = current();
    var state = workspace.state();
    if (current == null || state == null) return;
    var s = state.snapshot();
    var descriptor = descriptor(s, current, p);
    if (!(descriptor.type() instanceof ValueType.Reference reference)) return;
    boolean member = p.path().segments().getLast() instanceof Integer;
    var target = p.value() instanceof Ref r ? r.target() : null;
    var candidates = new ArrayList<>(p.candidates());
    if (target != null && !candidates.contains(target) && s.item(target).isPresent())
      candidates.add(target);
    var chosen =
        dialogs.pickReferences(
            p.label(),
            referenceKinds(s, reference, candidates, foreignTargets(p.path())),
            false,
            !member && descriptor.lower() == 0,
            1,
            target == null ? java.util.List.of() : java.util.List.of(target));
    if (chosen == null) return;
    var next = chosen.isEmpty() ? null : new Ref(chosen.getFirst());
    if (!Objects.equals(next, p.value())) set(p.path(), next);
  }

  /**
   * The reference dialog's drop-down: one entry per stereotype the reference accepts (or, when it
   * accepts any item, per stereotype of the candidates) with the candidates of that kind, those
   * with elements first, each by label.
   */
  static java.util.List<Dialogs.ReferenceKind> referenceKinds(
      Snapshot s,
      ValueType.Reference reference,
      java.util.List<UUID> local,
      java.util.List<ForeignTarget> foreign) {
    var env = s.environment();
    record Row(dev.architect.model.generic.StereotypeId stereotype, Dialogs.ReferenceChoice c) {}
    var rows = new ArrayList<Row>();
    var seen = new HashSet<UUID>();
    for (var id : local) {
      var item = s.item(id).orElse(null);
      if (item == null || !seen.add(id)) continue;
      rows.add(
          new Row(
              item.stereotype(),
              new Dialogs.ReferenceChoice(
                  id,
                  ProfileModelTree.label(s, id),
                  ProfileModelTree.kind(s, item),
                  location(s, item),
                  TreeIcons.forItem(s, item))));
    }
    for (var f : foreign) {
      if (!seen.add(f.id())) continue;
      rows.add(
          new Row(
              f.stereotype(),
              new Dialogs.ReferenceChoice(
                  f.id(),
                  f.name() + " ↗",
                  env.stereotype(f.stereotype())
                      .map(Stereotype::label)
                      .orElse(f.stereotype().name()),
                  f.modelName(),
                  TreeIcons.forStereotype(env, f.stereotype()))));
    }
    var targets = new LinkedHashSet<>(reference.targets());
    if (targets.isEmpty()) rows.forEach(r -> targets.add(r.stereotype()));
    var byName =
        Comparator.comparing((Dialogs.ReferenceChoice c) -> c.name(), String.CASE_INSENSITIVE_ORDER)
            .thenComparing(Dialogs.ReferenceChoice::location, String.CASE_INSENSITIVE_ORDER);
    var kinds = new ArrayList<Dialogs.ReferenceKind>();
    for (var t : targets) {
      var label = env.stereotype(t).map(Stereotype::label).orElse(t.name());
      var choices =
          rows.stream()
              .filter(r -> env.isAnyOf(r.stereotype(), Set.of(t)))
              .map(Row::c)
              .sorted(byName)
              .toList();
      kinds.add(new Dialogs.ReferenceKind(label, choices));
    }
    kinds.sort(
        Comparator.comparing((Dialogs.ReferenceKind k) -> k.choices().isEmpty())
            .thenComparing(Dialogs.ReferenceKind::label, String.CASE_INSENSITIVE_ORDER));
    return kinds;
  }

  /** Where an item sits: its owners' labels from the model root down, or "(model root)". */
  static String location(Snapshot s, Item item) {
    var path = new ArrayDeque<String>();
    var owner = item.ownerId();
    for (int depth = 0; owner != null && depth < 64; depth++) {
      var o = s.item(owner).orElse(null);
      if (o == null) break;
      path.addFirst(ProfileModelTree.label(s, o.id()));
      owner = o.ownerId();
    }
    return path.isEmpty() ? "(model root)" : String.join(" › ", path);
  }

  /** An element of another model of the project a reference may point at. */
  record ForeignTarget(
      UUID id,
      String label,
      String detail,
      String name,
      dev.architect.model.generic.StereotypeId stereotype,
      String modelName) {}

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
      var name = Names.nameOrKind(env, f.item());
      out.add(
          new ForeignTarget(
              f.item().id(),
              name + " — " + f.modelName() + " ↗",
              stereotype.name() + " in " + f.modelName(),
              name,
              stereotype,
              f.modelName()));
    }
    return out;
  }

  /**
   * A value of another model's element, view only: a check box that cannot be changed, or its text
   * on the panel's background, selectable for copying but not editable.
   */
  private JComponent viewOnly(Snapshot s, Forms.Field field) {
    var value =
        switch (field) {
          case Forms.Scalar sc -> sc.value();
          case Forms.Choice ch -> ch.value();
          case Forms.Picker p -> p.value();
          default -> throw new IllegalArgumentException(field.toString());
        };
    if (field instanceof Forms.Scalar sc && sc.type() == ValueType.Primitive.BOOLEAN) {
      var check = new JCheckBox();
      check.setSelected(value instanceof Bool b && b.value());
      check.setEnabled(false);
      return check;
    }
    var text =
        switch (value) {
          case null -> field instanceof Forms.Picker ? "(none)" : "";
          case Ref r -> ProfileModelTree.label(s, r.target());
          case Literal l -> l.name();
          default -> display(value);
        };
    var shown = new JTextField(text, 16);
    shown.setEditable(false);
    shown.setOpaque(false);
    shown.setBorder(BorderFactory.createEmptyBorder(2, 2, 2, 2));
    shown.setCaretPosition(0);
    return shown;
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
              .map(Item::id)
              .toList();
      var kinds = referenceKinds(snapshot, reference, candidates, foreignTargets(c.path()));
      var members =
          Values.get(current, c.path())
              .filter(Many.class::isInstance)
              .map(v -> ((Many) v).values())
              .orElse(java.util.List.of());
      var checked = new ArrayList<UUID>();
      for (var m : members)
        if (m instanceof Ref r && !checked.contains(r.target())) checked.add(r.target());
      var chosen =
          dialogs.pickReferences(c.label(), kinds, true, false, descriptor.upper(), checked);
      if (chosen == null) return;
      var offered = new HashSet<UUID>();
      kinds.forEach(k -> k.choices().forEach(x -> offered.add(x.id())));
      // Members keep their order; ones the dialog did not offer (it cannot uncheck them) stay.
      var next = new ArrayList<Value>();
      for (var m : members)
        if (!(m instanceof Ref r) || chosen.contains(r.target()) || !offered.contains(r.target()))
          next.add(m);
      for (var id : chosen) if (!next.contains(new Ref(id))) next.add(new Ref(id));
      if (next.equals(members)) return;
      whole(c.path(), Values.set(current, c.path(), new Many(next)));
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
    if (readOnly) return;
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
