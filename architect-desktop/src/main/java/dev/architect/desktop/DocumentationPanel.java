package dev.architect.desktop;

import dev.architect.commands.generic.DocumentDiagram;
import dev.architect.commands.generic.Session;
import dev.architect.commands.generic.SetValue;
import dev.architect.commands.generic.State;
import dev.architect.model.generic.Value;
import dev.architect.profiles.model.Names;
import java.awt.*;
import java.awt.event.*;
import java.util.*;
import java.util.List;
import javax.swing.*;
import javax.swing.event.*;

/**
 * A larger editor for the documentation of the selected item or diagram (Alt+7). Ctrl+Enter or
 * Apply sets it as one undoable command; Escape or Revert discards the draft. A draft survives
 * model changes and is committed before saving, closing or switching the selection, like the
 * property form's fields; text changed elsewhere (the form, an agent) replaces the editor's content
 * only when there is no draft.
 */
public final class DocumentationPanel extends JPanel {
  private final ModelHost host;
  private final JLabel heading = new JLabel("Nothing selected");
  private final JTextArea area = new JTextArea(8, 40);
  private final JButton apply = new JButton("Apply");
  private final JButton revert = new JButton("Revert");
  private final JLabel problem = new JLabel(" ");
  private State state;
  private TreeRef shown;
  private TreeRef selected;
  private boolean loading;
  private boolean dirty;
  private boolean committing;

  public DocumentationPanel(ModelHost host) {
    super(new BorderLayout(2, 2));
    this.host = host;
    area.setLineWrap(true);
    area.setWrapStyleWord(true);
    area.getAccessibleContext().setAccessibleName("Documentation");
    heading.setLabelFor(area);
    apply.setMnemonic('Y');
    revert.setMnemonic('V');
    apply.addActionListener(e -> commitPendingEdit());
    revert.addActionListener(e -> revert());
    Keys.bind(area, KeyEvent.VK_ENTER, InputEvent.CTRL_DOWN_MASK, "architect-commit", this::commit);
    Keys.bind(area, KeyEvent.VK_ESCAPE, 0, "architect-revert", this::revert);
    area.getDocument()
        .addDocumentListener(
            new DocumentListener() {
              @Override
              public void insertUpdate(DocumentEvent e) {
                edited();
              }

              @Override
              public void removeUpdate(DocumentEvent e) {
                edited();
              }

              @Override
              public void changedUpdate(DocumentEvent e) {
                edited();
              }
            });
    var buttons = new JPanel(new FlowLayout(FlowLayout.TRAILING, 4, 0));
    buttons.add(problem);
    buttons.add(revert);
    buttons.add(apply);
    add(heading, BorderLayout.NORTH);
    add(new JScrollPane(area), BorderLayout.CENTER);
    add(buttons, BorderLayout.SOUTH);
    update();
  }

  public JTextArea area() {
    return area;
  }

  public String heading() {
    return heading.getText();
  }

  public boolean isDirty() {
    return dirty;
  }

  /**
   * Shows the documentation of {@code ref} in {@code newState}; a draft for another item is
   * committed first. A rejected draft stays with its original item until applied or reverted.
   */
  public void show(State newState, TreeRef ref) {
    if (state == null || newState == null || !state.sessionId().equals(newState.sessionId())) {
      dirty = false;
      problem.setText(" ");
    }
    state = newState;
    if (ref != null && (state == null || current(ref) == null)) ref = null;
    var selectionChanged = !Objects.equals(ref, selected);
    selected = ref;
    // Command notifications are synchronous: refresh the state, but finish the commit before
    // changing the editor's target or content.
    if (committing) return;
    if (shown == null || current(shown) == null) {
      dirty = false;
      problem.setText(" ");
    }
    if (dirty && selectionChanged && !Objects.equals(selected, shown) && !commitPendingEdit()) {
      update();
      return;
    }
    if (!dirty) showSelected();
    else update();
  }

  /** Commits a draft; returns false (keeping the draft) if the edit was rejected. */
  public boolean commitPendingEdit() {
    if (!dirty || shown == null || state == null) return true;
    var current = current(shown);
    if (current == null) {
      dirty = false;
      return true;
    }
    if (current.equals(area.getText())) {
      dirty = false;
      problem.setText(" ");
      showSelected();
      return true;
    }
    Optional<String> error;
    committing = true;
    try {
      var text = area.getText();
      error =
          host.tryExecute(
              "Set documentation",
              List.of(
                  shown.diagram()
                      ? new DocumentDiagram(shown.id(), text)
                      : SetValue.of(
                          shown.id(),
                          writableKey(shown).orElseThrow(),
                          text.isEmpty() ? null : new Value.Text(text))));
    } finally {
      committing = false;
    }
    if (error.isPresent()) {
      problem.setText("⚠ " + error.get());
      return false;
    }
    dirty = false;
    problem.setText(" ");
    showSelected();
    return true;
  }

  private void commit() {
    commitPendingEdit();
  }

  private void revert() {
    dirty = false;
    problem.setText(" ");
    showSelected();
  }

  private void showSelected() {
    shown = selected;
    load();
    update();
  }

  private void edited() {
    if (loading) return;
    dirty = true;
    update();
  }

  private void load() {
    loading = true;
    try {
      var text = shown == null ? "" : current(shown);
      if (text != null && !area.getText().equals(text)) area.setText(text);
      area.setCaretPosition(0);
    } finally {
      loading = false;
    }
  }

  /**
   * The stored documentation of an item or diagram, or null if it does not exist or its stereotype
   * has no documentation.
   */
  private String current(TreeRef ref) {
    if (state == null) return null;
    var s = state.snapshot();
    if (ref.diagram()) {
      var d = s.diagrams().get(ref.id());
      return d == null ? null : d.documentation();
    }
    var item = s.item(ref.id()).orElse(null);
    if (item == null) return null;
    return Names.documentation(s.environment(), s, item).orElse(null);
  }

  /**
   * The key the shown item's documentation is written to; empty for a diagram, for an item without
   * a documentation property, and for one whose documentation is derived (read-only).
   */
  private Optional<String> writableKey(TreeRef ref) {
    if (state == null || ref.diagram()) return Optional.empty();
    var s = state.snapshot();
    return s.item(ref.id())
        .flatMap(item -> s.environment().documentationProperty(item.stereotype()))
        .filter(p -> !p.derived())
        .map(p -> p.key());
  }

  /** True when the shown record's documentation can be edited here. */
  private boolean writable(TreeRef ref) {
    return ref.diagram() || writableKey(ref).isPresent();
  }

  private void update() {
    boolean editable =
        shown != null
            && writable(shown)
            && host.workspace().isOpen()
            && host.workspace().session().status() == Session.Status.OPEN;
    area.setEditable(editable);
    apply.setEnabled(editable && dirty);
    revert.setEnabled(dirty);
    if (shown == null) heading.setText(state == null ? "No model open" : "Nothing selected");
    else {
      var name = Names.describe(state.snapshot(), shown.id());
      heading.setText(
          "Documentation of "
              + name
              + (dirty ? "  (not applied — Ctrl+Enter applies, Escape reverts)" : ""));
    }
  }
}
