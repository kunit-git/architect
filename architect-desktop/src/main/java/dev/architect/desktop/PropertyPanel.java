package dev.architect.desktop;

import dev.architect.commands.*;
import dev.architect.model.*;
import java.awt.*;
import java.awt.event.*;
import java.util.*;
import java.util.List;
import java.util.function.Consumer;
import javax.swing.*;
import javax.swing.event.*;
import javax.swing.text.JTextComponent;

/**
 * Properties of the selected element or diagram, generated from the {@link ElementProperties}
 * schema: text fields for names and multiplicities, check boxes for flags, lists for enumerations,
 * reference pickers filtered to the kinds the reference may target, a stereotype's metaclasses as a
 * comma-separated list, one optional multiline field per tag definition of a stereotype
 * application, and a documentation area. Each committed value is one command in the shared undo
 * history: {@link SetProperty}, or {@link ChangeEnd} when retargeting an extend so its stale
 * extension point is cleared too. A rejected value is explained beside the form and is not applied;
 * Escape restores the current value.
 *
 * <p>Text fields commit on Enter or when focus leaves them; the documentation area commits when
 * focus leaves it or on Ctrl+Enter, as do tagged value areas. A breadcrumb bar shows the owner
 * chain for navigation.
 */
public final class PropertyPanel extends JPanel {
  private final ModelActions actions;
  private final Consumer<UUID> navigate;
  private final JPanel breadcrumbs = new JPanel(new FlowLayout(FlowLayout.LEADING, 2, 0));
  private final JLabel heading = new JLabel(" ");
  private final JPanel form = new JPanel(new GridBagLayout());
  private final JLabel problem = new JLabel(" ");
  private final DefaultListModel<String> findings = new DefaultListModel<>();
  private final JScrollPane findingScroll;
  private final List<Editor> editors = new ArrayList<>();
  private ModelState state;
  private TreeRef shown;
  private Object shownSchema;
  private Map<String, Editor> reusableEditors = Map.of();
  private boolean loading;

  public PropertyPanel(ModelActions actions, Consumer<UUID> navigate) {
    super(new BorderLayout(4, 4));
    this.actions = actions;
    this.navigate = navigate;
    setBorder(BorderFactory.createEmptyBorder(6, 6, 6, 6));
    getAccessibleContext().setAccessibleName("Properties");
    var top = new JPanel(new BorderLayout(2, 2));
    breadcrumbs.getAccessibleContext().setAccessibleName("Owner path");
    top.add(breadcrumbs, BorderLayout.NORTH);
    heading.setFont(heading.getFont().deriveFont(Font.BOLD));
    top.add(heading, BorderLayout.CENTER);
    add(top, BorderLayout.NORTH);
    var formHolder = new JPanel(new BorderLayout());
    formHolder.add(form, BorderLayout.NORTH);
    var scroll = new JScrollPane(formHolder);
    scroll.setBorder(BorderFactory.createEmptyBorder());
    add(scroll, BorderLayout.CENTER);
    var bottom = new JPanel(new BorderLayout(2, 2));
    problem.setForeground(new Color(0xB91C1C));
    problem.getAccessibleContext().setAccessibleName("Property error");
    bottom.add(problem, BorderLayout.NORTH);
    var findingList = new JList<>(findings);
    findingList.setVisibleRowCount(3);
    findingList.getAccessibleContext().setAccessibleName("Problems of this element");
    findingScroll = new JScrollPane(findingList);
    findingScroll.setVisible(false);
    bottom.add(findingScroll, BorderLayout.CENTER);
    add(bottom, BorderLayout.SOUTH);
    show(null, null);
  }

  /** The element or diagram currently shown, or null. */
  public TreeRef shown() {
    return shown;
  }

  /** The error shown for the last rejected value, or an empty string. */
  public String problemText() {
    return problem.getText().isBlank() ? "" : problem.getText();
  }

  /** Validates and commits all text drafts atomically before saving or leaving this model. */
  public boolean commitPendingEdits() {
    var pending = editors.stream().filter(e -> e.pending).toList();
    var commands = new ArrayList<Command>();
    for (var editor : pending) {
      try {
        commands.add(new SetProperty(editor.target.id(), editor.property, editor.inputValue()));
      } catch (IllegalArgumentException e) {
        fail(e.getMessage());
        return false;
      }
    }
    if (commands.isEmpty()) return true;
    // Notifications are synchronous. Permit the applied values to refresh, but retain rejected
    // drafts so Save/Close cannot silently drop them after a failed focus-loss commit.
    pending.forEach(e -> e.pending = false);
    var error = actions.tryExecute("Edit properties", commands);
    if (error.isPresent()) {
      pending.forEach(e -> e.pending = true);
      fail(error.get());
      return false;
    }
    problem.setText(" ");
    return true;
  }

  /** Shows {@code ref} (null for nothing) in {@code newState}. */
  public void show(ModelState newState, TreeRef ref) {
    state = newState;
    if (ref != null && (newState == null || !exists(newState, ref))) ref = null;
    var schema = ref == null ? null : schemaOf(newState, ref);
    boolean sameSelection = Objects.equals(ref, shown);
    if (!sameSelection || !Objects.equals(schema, shownSchema)) {
      shown = ref;
      shownSchema = schema;
      rebuild(sameSelection);
    } else {
      refresh();
    }
  }

  private static boolean exists(ModelState state, TreeRef ref) {
    return ref.diagram()
        ? state.snapshot().diagrams().containsKey(ref.id())
        : state.snapshot().elements().containsKey(ref.id());
  }

  private record TagField(UUID id, String name) {}

  private record ApplicationSchema(UUID stereotypeId, List<TagField> tags) {}

  private static Object schemaOf(ModelState state, TreeRef ref) {
    if (ref.diagram()) return state.snapshot().diagrams().get(ref.id()).kind();
    var element = state.snapshot().elements().get(ref.id());
    if (element instanceof StereotypeApplication a)
      return new ApplicationSchema(
          a.stereotypeId(),
          state.children(a.stereotypeId()).stream()
              .filter(UmlAttribute.class::isInstance)
              .map(e -> new TagField(e.id(), e.label()))
              .toList());
    return element.kind();
  }

  private void rebuild(boolean sameSelection) {
    // Keep editors (including pending drafts) for properties that survive a schema change.
    reusableEditors = new HashMap<>();
    if (sameSelection) for (var editor : editors) reusableEditors.put(editor.property(), editor);
    form.removeAll();
    editors.clear();
    derived.clear();
    row = 0;
    problem.setText(" ");
    if (shown == null) {
      heading.setText(state == null ? "No model open" : "Nothing selected");
      heading.setIcon(null);
    } else if (shown.diagram()) {
      var d = state.snapshot().diagrams().get(shown.id());
      heading.setIcon(Labels.icon(d.kind()));
      addEditor(new TextEditor("name", false));
      addEditor(new DocumentationEditor());
      addInfo("Kind", Labels.kind(d.kind()));
      addInfo("Views", Integer.toString(state.index().diagramViews(d.id()).size()));
    } else {
      var e = state.snapshot().elements().get(shown.id());
      heading.setIcon(Labels.icon(e.kind()));
      for (var p : ElementProperties.of(e.kind())) addEditor(editorFor(e, p));
      var id = e.id();
      if (e instanceof StereotypeApplication a)
        for (var child : state.children(a.stereotypeId()))
          if (child instanceof UmlAttribute tag)
            addEditor(
                new OptionalMultilineEditor(
                    ElementProperties.tagValueProperty(tag.id()), "Tag " + tag.name()),
                "Tag " + tag.name());
      if (UmlRules.STEREOTYPABLE.contains(e.kind()))
        addDerived("Stereotypes", () -> Labels.stereotypes(state, id));
      switch (e.kind()) {
        case CLASS, COMPONENT, PORT -> {
          addDerived("Provides", () -> interfaceNames(id, true));
          addDerived("Requires", () -> interfaceNames(id, false));
        }
        case CONNECTOR ->
            addDerived(
                "Connector kind",
                () ->
                    state.snapshot().elements().get(id) instanceof Connector c
                        ? Labels.connectorKind(state, c)
                        : "");
        default -> {}
      }
      if (e.ownerId() != null) {
        var usages = new JButton("Find usages");
        usages.setMnemonic('U');
        usages.addActionListener(ev -> navigateUsages());
        row("", usages);
      }
    }
    addInfo("ID", shown == null ? "" : shown.id().toString());
    reusableEditors = Map.of();
    refresh();
    form.revalidate();
    form.repaint();
  }

  private Consumer<UUID> usagesListener = id -> {};

  /** Receives "Find usages" requests from the form. */
  public void setUsagesListener(Consumer<UUID> listener) {
    usagesListener = Objects.requireNonNull(listener);
  }

  private void navigateUsages() {
    if (shown != null) usagesListener.accept(shown.id());
  }

  private void refresh() {
    loading = true;
    try {
      breadcrumbs.removeAll();
      findings.clear();
      if (shown == null) return;
      if (shown.diagram()) {
        var d = state.snapshot().diagrams().get(shown.id());
        heading.setText(Labels.kind(d.kind()) + " · " + d.name());
        crumbs(d.ownerId());
      } else {
        var e = state.snapshot().elements().get(shown.id());
        heading.setText(Labels.kind(e.kind()) + " · " + Labels.summary(state, e));
        crumbs(e.ownerId());
      }
      for (var editor : editors) if (!editor.pending) editor.load();
      derived.forEach(Runnable::run);
      for (var d : state.diagnostics())
        if (d.ids().contains(shown.id()))
          findings.addElement(d.severity().name().toLowerCase(Locale.ROOT) + ": " + d.message());
    } finally {
      loading = false;
      if (findingScroll.isVisible() == findings.isEmpty()) {
        findingScroll.setVisible(!findings.isEmpty());
        revalidate();
      }
      breadcrumbs.revalidate();
      breadcrumbs.repaint();
    }
  }

  private void crumbs(UUID ownerId) {
    var chain = new ArrayList<Element>();
    var seen = new HashSet<UUID>();
    var current = ownerId == null ? null : state.snapshot().elements().get(ownerId);
    while (current != null && seen.add(current.id())) {
      chain.addFirst(current);
      current =
          current.ownerId() == null ? null : state.snapshot().elements().get(current.ownerId());
    }
    for (int i = 0; i < chain.size(); i++) {
      var e = chain.get(i);
      var link = new JButton(e.label());
      link.setBorderPainted(false);
      link.setContentAreaFilled(false);
      link.setMargin(new Insets(0, 1, 0, 1));
      link.setForeground(new Color(0x1D4ED8));
      link.setToolTipText("Go to " + Labels.kind(e.kind()).toLowerCase(Locale.ROOT));
      link.getAccessibleContext().setAccessibleName("Go to " + e.label());
      link.addActionListener(ev -> navigate.accept(e.id()));
      breadcrumbs.add(link);
      breadcrumbs.add(new JLabel("›"));
    }
  }

  // Form construction.

  private int row;

  private void row(String label, JComponent editor) {
    var c = new GridBagConstraints();
    c.gridy = row++;
    c.insets = new Insets(2, 2, 2, 6);
    c.anchor = GridBagConstraints.FIRST_LINE_START;
    if (!label.isEmpty()) {
      var l = new JLabel(label);
      l.setLabelFor(editor);
      form.add(l, c);
    }
    c.gridx = 1;
    c.weightx = 1;
    c.fill = GridBagConstraints.HORIZONTAL;
    form.add(editor, c);
  }

  private final List<Runnable> derived = new ArrayList<>();

  /** A read-only row whose value is recomputed on every refresh (derived model information). */
  private void addDerived(String label, java.util.function.Supplier<String> value) {
    var field = new JTextField();
    field.setEditable(false);
    field.getAccessibleContext().setAccessibleName(label);
    field.setToolTipText("Derived from the model; not edited here");
    derived.add(() -> field.setText(value.get()));
    row(label, field);
  }

  /** Names of the interfaces an element provides or requires (derived), or "none". */
  private String interfaceNames(UUID id, boolean provided) {
    if (state == null || !state.snapshot().elements().containsKey(id)) return "";
    var interfaces =
        ComponentRules.interfaces(ComponentRules.lookup(state.snapshot(), state.index()), id);
    var ids = provided ? interfaces.provided() : interfaces.required();
    if (ids.isEmpty()) return "none";
    return String.join(", ", ids.stream().map(i -> Labels.ref(state, i)).sorted().toList());
  }

  private void addInfo(String label, String value) {
    var field = new JTextField(value);
    field.setEditable(false);
    field.getAccessibleContext().setAccessibleName(label);
    row(label, field);
  }

  private void addEditor(Editor editor) {
    addEditor(editor, Labels.property(editor.property()));
  }

  private void addEditor(Editor editor, String label) {
    var previous = reusableEditors.get(editor.property());
    if (previous != null && previous.getClass() == editor.getClass()) editor = previous;
    editors.add(editor);
    editor.label(label);
    row(label, editor.component());
  }

  private Editor editorFor(Element e, ElementProperties.Property p) {
    return switch (p.type()) {
      case NAME -> new TextEditor(p.name(), false);
      case OPTIONAL_NAME -> new TextEditor(p.name(), true);
      case TEXT ->
          p.name().equals("documentation")
              ? new DocumentationEditor()
              : new DocumentationEditor(p.name(), 2);
      case TEXT_OR_NULL -> new OptionalTextEditor(p.name());
      case BOOLEAN -> new FlagEditor(p.name());
      case VISIBILITY ->
          new ChoiceEditor(
              p.name(),
              e instanceof PackageImport ? PackageImport.VISIBILITIES : Visibility.values());
      case DIRECTION -> new ChoiceEditor(p.name(), ParameterDirection.values());
      case AGGREGATION -> new ChoiceEditor(p.name(), Aggregation.values());
      case PSEUDOSTATE_KIND -> new ChoiceEditor(p.name(), PseudostateKind.values());
      case MESSAGE_SORT -> new ChoiceEditor(p.name(), MessageSort.values());
      case INTERACTION_OPERATOR -> new ChoiceEditor(p.name(), InteractionOperator.values());
      case MULTIPLICITY -> new MultiplicityEditor(p.name());
      case REFERENCE, REFERENCE_OR_NULL -> new ReferenceEditor(e, p);
      case METACLASSES -> new MetaclassesEditor(p.name());
    };
  }

  /** Reads a record's current value of a property, or null if the record no longer exists. */
  private Object current(TreeRef target, String property) {
    if (target.diagram()) {
      var d = state.snapshot().diagrams().get(target.id());
      if (d == null) return null;
      return property.equals("name") ? d.name() : d.documentation();
    }
    var e = state.snapshot().elements().get(target.id());
    return e == null ? null : ElementProperties.get(e, property);
  }

  /** Commits a value; returns true if applied (or unchanged). */
  private boolean commit(TreeRef target, String property, Object value) {
    if (loading || target == null || state == null || !exists(state, target)) return true;
    if (Objects.equals(current(target, property), value)) {
      if (target.equals(shown)) problem.setText(" ");
      return true;
    }
    Command command =
        !target.diagram()
                && state.snapshot().elements().get(target.id()) instanceof Extend
                && property.equals("extendedCaseId")
            ? new ChangeEnd(target.id(), ChangeEnd.End.TARGET, (UUID) value)
            : new SetProperty(target.id(), property, value);
    var error =
        actions.tryExecute(
            "Set " + Labels.property(property).toLowerCase(Locale.ROOT), List.of(command));
    problem.setText(error.map(m -> "⚠ " + m).orElse(" "));
    return error.isEmpty();
  }

  private void fail(String message) {
    problem.setText("⚠ " + message);
  }

  private abstract class Editor {
    /** The record this editor was built for; a late focus-loss commit still applies to it. */
    final TreeRef target = shown;

    final String property;
    boolean pending;

    Editor(String property) {
      this.property = property;
    }

    String property() {
      return property;
    }

    abstract JComponent component();

    JComponent focusTarget() {
      return component();
    }

    void label(String label) {
      focusTarget().getAccessibleContext().setAccessibleName(label);
    }

    abstract void load();

    Object inputValue() {
      return current(target, property);
    }

    boolean commitInput() {
      // A removed tag's old component may emit focus loss after the schema has changed.
      if (target.equals(shown) && !editors.contains(this)) return true;
      Object value;
      try {
        value = inputValue();
      } catch (IllegalArgumentException e) {
        fail(e.getMessage());
        return false;
      }
      boolean wasPending = pending;
      pending = false;
      if (commit(target, property, value)) return true;
      pending = wasPending;
      return false;
    }

    void revert() {
      boolean wasLoading = loading;
      loading = true;
      try {
        pending = false;
        load();
      } finally {
        loading = wasLoading;
      }
    }

    void track(JTextComponent text) {
      text.getDocument()
          .addDocumentListener(
              new DocumentListener() {
                @Override
                public void insertUpdate(DocumentEvent e) {
                  changedUpdate(e);
                }

                @Override
                public void removeUpdate(DocumentEvent e) {
                  changedUpdate(e);
                }

                @Override
                public void changedUpdate(DocumentEvent e) {
                  if (!loading) pending = true;
                }
              });
    }
  }

  /** Installs Enter/focus-loss commit and Escape revert on a text field. */
  private void textBehaviour(JTextField field, Runnable commit, Runnable revert) {
    field.addActionListener(e -> commit.run());
    field.addFocusListener(
        new FocusAdapter() {
          @Override
          public void focusLost(FocusEvent e) {
            commit.run();
          }
        });
    field.getInputMap().put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), "architect-revert");
    field
        .getActionMap()
        .put(
            "architect-revert",
            new AbstractAction() {
              @Override
              public void actionPerformed(ActionEvent e) {
                revert.run();
                problem.setText(" ");
              }
            });
  }

  private final class TextEditor extends Editor {
    final JTextField field = new JTextField(20);
    final boolean optional;

    TextEditor(String property, boolean optional) {
      super(property);
      this.optional = optional;
      track(field);
      textBehaviour(field, this::commitInput, this::revert);
      if (optional) field.setToolTipText("Leave empty for an unnamed relationship or end");
    }

    @Override
    JComponent component() {
      return field;
    }

    @Override
    void load() {
      field.setText((String) current(target, property));
    }

    @Override
    Object inputValue() {
      return field.getText();
    }
  }

  /** A stereotype's metaclasses as comma-separated kind names, for example "Class, Component". */
  private final class MetaclassesEditor extends Editor {
    final JTextField field = new JTextField(20);

    MetaclassesEditor(String property) {
      super(property);
      field.setToolTipText(
          "Element kinds this stereotype extends, comma-separated: "
              + Labels.metaclasses(UmlRules.STEREOTYPABLE));
      track(field);
      textBehaviour(field, this::commitInput, this::revert);
    }

    @Override
    JComponent component() {
      return field;
    }

    @Override
    void load() {
      @SuppressWarnings("unchecked")
      var kinds = (Set<ElementKind>) current(target, property);
      field.setText(kinds == null || kinds.isEmpty() ? "" : Labels.metaclasses(kinds));
    }

    @Override
    Object inputValue() {
      var kinds = EnumSet.noneOf(ElementKind.class);
      for (var part : field.getText().split(",")) {
        var name = part.strip();
        if (name.isEmpty()) continue;
        var kind =
            UmlRules.STEREOTYPABLE.stream()
                .filter(k -> k.jsonName().equalsIgnoreCase(name))
                .findFirst()
                .orElseThrow(
                    () ->
                        new IllegalArgumentException(
                            "'"
                                + name
                                + "' is not a kind a stereotype can extend; use "
                                + Labels.metaclasses(UmlRules.STEREOTYPABLE)));
        kinds.add(kind);
      }
      return kinds;
    }
  }

  private final class MultiplicityEditor extends Editor {
    final JTextField field = new JTextField(8);

    MultiplicityEditor(String property) {
      super(property);
      field.setToolTipText("For example 1, 0..1, 0..*, 1..*, 2..5");
      track(field);
      textBehaviour(field, this::commitInput, this::revert);
    }

    @Override
    JComponent component() {
      return field;
    }

    @Override
    void load() {
      field.setText(current(target, property).toString());
    }

    @Override
    Object inputValue() {
      try {
        return Multiplicity.parse(field.getText().strip());
      } catch (IllegalArgumentException e) {
        throw new IllegalArgumentException(
            e.getMessage() + " — use forms like 1, 0..1, 0..* or 2..5");
      }
    }
  }

  private class DocumentationEditor extends Editor {
    final JTextArea area = new JTextArea(5, 20);
    final JScrollPane scroll = new JScrollPane(area);

    DocumentationEditor() {
      this("documentation", 5);
    }

    /** A multi-line text property: documentation, or an extend's condition. */
    DocumentationEditor(String property, int rows) {
      super(property);
      area.setRows(rows);
      track(area);
      area.setLineWrap(true);
      area.setWrapStyleWord(true);
      // Tab moves focus instead of inserting a tab character.
      area.setFocusTraversalKeys(KeyboardFocusManager.FORWARD_TRAVERSAL_KEYS, null);
      area.setFocusTraversalKeys(KeyboardFocusManager.BACKWARD_TRAVERSAL_KEYS, null);
      area.addFocusListener(
          new FocusAdapter() {
            @Override
            public void focusLost(FocusEvent e) {
              commitInput();
            }
          });
      area.getInputMap()
          .put(
              KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, InputEvent.CTRL_DOWN_MASK),
              "architect-commit");
      area.getActionMap()
          .put(
              "architect-commit",
              new AbstractAction() {
                @Override
                public void actionPerformed(ActionEvent e) {
                  commitInput();
                }
              });
      area.getInputMap().put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), "architect-revert");
      area.getActionMap()
          .put(
              "architect-revert",
              new AbstractAction() {
                @Override
                public void actionPerformed(ActionEvent e) {
                  revert();
                  problem.setText(" ");
                }
              });
    }

    @Override
    JComponent component() {
      return scroll;
    }

    @Override
    JComponent focusTarget() {
      return area;
    }

    @Override
    void load() {
      var text = (String) current(target, property);
      if (!area.getText().equals(text)) area.setText(text);
    }

    @Override
    Object inputValue() {
      return area.getText();
    }
  }

  /** Optional tagged text, with the same multiline editing gestures as documentation. */
  private final class OptionalMultilineEditor extends DocumentationEditor {
    final JCheckBox present = new JCheckBox("Set");
    final JPanel panel = new JPanel(new BorderLayout(4, 0));

    OptionalMultilineEditor(String property, String label) {
      super(property, 2);
      panel.add(present, BorderLayout.WEST);
      panel.add(scroll, BorderLayout.CENTER);
      label(label);
      present.addActionListener(
          e -> {
            area.setEnabled(present.isSelected());
            commitInput();
          });
    }

    @Override
    void label(String label) {
      super.label(label);
      present.getAccessibleContext().setAccessibleName(label + " is set");
    }

    @Override
    JComponent component() {
      return panel;
    }

    @Override
    void load() {
      var value = (String) current(target, property);
      present.setSelected(value != null);
      area.setEnabled(value != null);
      var text = value == null ? "" : value;
      if (!area.getText().equals(text)) area.setText(text);
    }

    @Override
    Object inputValue() {
      return present.isSelected() ? area.getText() : null;
    }
  }

  private final class OptionalTextEditor extends Editor {
    final JCheckBox present = new JCheckBox("Set");
    final JTextField field = new JTextField(16);
    final JPanel panel = new JPanel(new BorderLayout(4, 0));

    OptionalTextEditor(String property) {
      this(property, Labels.property(property));
    }

    OptionalTextEditor(String property, String label) {
      super(property);
      track(field);
      panel.add(present, BorderLayout.WEST);
      panel.add(field, BorderLayout.CENTER);
      present.getAccessibleContext().setAccessibleName(label + " is set");
      present.addActionListener(
          e -> {
            field.setEnabled(present.isSelected());
            commitInput();
          });
      textBehaviour(field, this::commitInput, this::revert);
    }

    @Override
    JComponent component() {
      return panel;
    }

    @Override
    JComponent focusTarget() {
      return field;
    }

    @Override
    void load() {
      var value = (String) current(target, property);
      present.setSelected(value != null);
      field.setEnabled(value != null);
      field.setText(value == null ? "" : value);
    }

    @Override
    Object inputValue() {
      return present.isSelected() ? field.getText() : null;
    }
  }

  private final class FlagEditor extends Editor {
    final JCheckBox box = new JCheckBox();

    FlagEditor(String property) {
      super(property);
      box.addActionListener(e -> commit(target, property, box.isSelected()));
    }

    @Override
    JComponent component() {
      return box;
    }

    @Override
    void load() {
      box.setSelected((Boolean) current(target, property));
    }
  }

  private final class ChoiceEditor extends Editor {
    final JComboBox<Enum<?>> box;

    ChoiceEditor(String property, Enum<?>[] values) {
      super(property);
      box = new JComboBox<>(values);
      box.setRenderer(
          new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(
                JList<?> list, Object value, int index, boolean selected, boolean focus) {
              var text = value == null ? "" : value.toString().toLowerCase(Locale.ROOT);
              return super.getListCellRendererComponent(list, text, index, selected, focus);
            }
          });
      box.addActionListener(e -> commit(target, property, box.getSelectedItem()));
    }

    @Override
    JComponent component() {
      return box;
    }

    @Override
    void load() {
      box.setSelectedItem(current(target, property));
    }
  }

  /**
   * Shows the referenced element and offers Choose… (a filtered picker of allowed targets), Clear
   * (optional references only) and Go to.
   */
  private final class ReferenceEditor extends Editor {
    final JTextField field = new JTextField(16);
    final JButton choose = new JButton("Choose…");
    final JButton clear = new JButton("Clear");
    final JButton go = new JButton("Go to");
    final JPanel panel = new JPanel(new BorderLayout(4, 0));
    final ElementKind kind;
    final boolean nullable;

    ReferenceEditor(Element e, ElementProperties.Property p) {
      super(p.name());
      kind = e.kind();
      nullable = p.type().nullable();
      field.setEditable(false);
      var buttons = new JPanel(new FlowLayout(FlowLayout.LEADING, 2, 0));
      buttons.add(choose);
      if (nullable) buttons.add(clear);
      buttons.add(go);
      panel.add(field, BorderLayout.CENTER);
      panel.add(buttons, BorderLayout.EAST);
      var name = Labels.property(p.name());
      choose.getAccessibleContext().setAccessibleName("Choose " + name.toLowerCase(Locale.ROOT));
      clear.getAccessibleContext().setAccessibleName("Clear " + name.toLowerCase(Locale.ROOT));
      go.getAccessibleContext().setAccessibleName("Go to " + name.toLowerCase(Locale.ROOT));
      choose.addActionListener(ev -> pick());
      clear.addActionListener(ev -> commit(target, property, null));
      go.addActionListener(
          ev -> {
            var referenced = (UUID) current(target, property);
            if (referenced != null) navigate.accept(referenced);
          });
    }

    private void pick() {
      var element = state.snapshot().elements().get(target.id());
      if (element == null) return;
      var owner =
          element.ownerId() == null ? null : state.snapshot().elements().get(element.ownerId());
      var allowed = UmlRules.referenceTargets(kind, property, owner == null ? null : owner.kind());
      var choice =
          actions
              .dialogs()
              .pick(
                  "Choose " + Labels.property(property).toLowerCase(Locale.ROOT),
                  ModelActions.choices(
                      state, c -> allowed.contains(c.kind()) && inScope(element, c)));
      if (choice != null) commit(target, property, choice);
    }

    /**
     * An extend's extension point must belong to its extended use case (ADR 0008); a node's
     * partition and a flow's ends must belong to the same activity (§9); a transition's ends to its
     * state machine (§10); a message's ends to its interaction (§11); a slot's attribute to its
     * object's classifier or its generals (§13).
     */
    private boolean inScope(Element element, Element choice) {
      if (element instanceof Slot && property.equals("definingFeatureId")) {
        var lookup = ComponentRules.lookup(state.snapshot(), state.index());
        var instance = state.snapshot().elements().get(element.ownerId());
        return instance instanceof InstanceSpecification i
            && Instances.features(lookup, i.classifierId()).stream()
                .anyMatch(f -> f.id().equals(choice.id()));
      }
      if (element instanceof Extend x && property.equals("extensionPointId"))
        return choice.ownerId().equals(x.extendedCaseId());
      if (property.equals("partitionId"))
        return Activities.activityOf(
                ComponentRules.lookup(state.snapshot(), state.index()), choice.id())
            .map(element.ownerId()::equals)
            .orElse(false);
      if (element instanceof ActivityEdge && property.equals("targetId")) {
        var source = state.snapshot().elements().get(element.ownerId());
        return source != null
            && Objects.equals(
                Activities.activityOfNode(state.snapshot().elements().get(choice.ownerId())),
                Activities.activityOfNode(state.snapshot().elements().get(source.ownerId())));
      }
      if (element instanceof Transition && property.equals("targetId")) {
        var lookup = ComponentRules.lookup(state.snapshot(), state.index());
        var machine = StateMachines.machineOf(lookup, element.id());
        return machine.isPresent() && machine.equals(StateMachines.machineOf(lookup, choice.id()));
      }
      if (element instanceof Message && property.equals("enclosingId")) {
        var lookup = ComponentRules.lookup(state.snapshot(), state.index());
        return Interactions.interactionOf(lookup, element.id())
            .equals(Interactions.interactionOf(lookup, choice.id()));
      }
      if (element instanceof Message && property.equals("targetId")) {
        var lookup = ComponentRules.lookup(state.snapshot(), state.index());
        return Interactions.interactionOf(lookup, element.id())
            .map(choice.ownerId()::equals)
            .orElse(false);
      }
      return true;
    }

    @Override
    JComponent component() {
      return panel;
    }

    @Override
    JComponent focusTarget() {
      return field;
    }

    @Override
    void load() {
      var referenced = (UUID) current(target, property);
      field.setText(Labels.ref(state, referenced));
      go.setEnabled(referenced != null);
      clear.setEnabled(referenced != null);
    }
  }
}
