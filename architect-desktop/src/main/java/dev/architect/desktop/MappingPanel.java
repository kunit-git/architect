package dev.architect.desktop;

import dev.architect.commands.generic.MappingQuestions;
import dev.architect.commands.generic.MappingQuestions.Question;
import java.awt.*;
import java.util.*;
import java.util.List;
import javax.swing.*;

/**
 * The questions an upgrade mapping needs (docs/user-guide.md), one row each: a choice of the valid
 * answers, or a field for a required value's default. {@link #answers()} reads what the user chose;
 * the caller checks the mapping and shows the panel again with the questions that follow from it.
 */
final class MappingPanel extends JPanel {
  static final String UNANSWERED = "— choose —";

  private final Map<String, JComboBox<String>> choices = new LinkedHashMap<>();
  private final Map<String, JTextField> fields = new LinkedHashMap<>();

  MappingPanel(String intro, List<Question> questions, Map<String, String> answers, String status) {
    super(new BorderLayout(8, 8));
    var top = new JTextArea(intro);
    top.setEditable(false);
    top.setLineWrap(true);
    top.setWrapStyleWord(true);
    top.setOpaque(false);
    top.setColumns(60);
    add(top, BorderLayout.NORTH);
    var rows = new JPanel(new GridBagLayout());
    var c = new GridBagConstraints();
    c.insets = new Insets(3, 4, 3, 4);
    c.anchor = GridBagConstraints.WEST;
    int y = 0;
    for (var q : questions) {
      c.gridy = y++;
      c.gridx = 0;
      c.fill = GridBagConstraints.NONE;
      c.weightx = 0;
      var label = new JLabel(q.text());
      rows.add(label, c);
      c.gridx = 1;
      c.fill = GridBagConstraints.HORIZONTAL;
      c.weightx = 1;
      JComponent input;
      if (q.kind() == MappingQuestions.Kind.DEFAULT) {
        var field = new JTextField(answers.getOrDefault(q.key(), ""), 16);
        fields.put(q.key(), field);
        input = field;
      } else {
        var options = new ArrayList<String>(List.of(UNANSWERED));
        options.addAll(q.options());
        var box = new JComboBox<>(options.toArray(String[]::new));
        box.setSelectedItem(answers.getOrDefault(q.key(), UNANSWERED));
        choices.put(q.key(), box);
        input = box;
      }
      input.getAccessibleContext().setAccessibleName(q.text());
      label.setLabelFor(input);
      rows.add(input, c);
    }
    var scroll = new JScrollPane(rows);
    scroll.setBorder(BorderFactory.createEmptyBorder());
    scroll.setPreferredSize(
        new Dimension(760, Math.min(360, 40 + 34 * Math.max(1, questions.size()))));
    add(scroll, BorderLayout.CENTER);
    var bottom = new JLabel(status);
    bottom.getAccessibleContext().setAccessibleName("Mapping status");
    add(bottom, BorderLayout.SOUTH);
  }

  /** The keys of the questions shown. */
  Set<String> keys() {
    var out = new LinkedHashSet<String>(choices.keySet());
    out.addAll(fields.keySet());
    return out;
  }

  /** The answers chosen or typed, by question key; unanswered questions are left out. */
  Map<String, String> answers() {
    var out = new LinkedHashMap<String, String>();
    choices.forEach(
        (key, box) -> {
          var v = (String) box.getSelectedItem();
          if (v != null && !v.equals(UNANSWERED)) out.put(key, v);
        });
    fields.forEach(
        (key, field) -> {
          if (!field.getText().isBlank()) out.put(key, field.getText().strip());
        });
    return out;
  }

  /**
   * Chooses {@code answer} for every question whose text contains {@code text} (for tests); false
   * if there is none or the answer is not offered.
   */
  boolean answer(String text, String answer) {
    boolean any = false;
    for (var e : choices.entrySet())
      if (e.getValue().getAccessibleContext().getAccessibleName().contains(text)) {
        e.getValue().setSelectedItem(answer);
        if (!answer.equals(e.getValue().getSelectedItem())) return false;
        any = true;
      }
    for (var e : fields.entrySet())
      if (e.getValue().getAccessibleContext().getAccessibleName().contains(text)) {
        e.getValue().setText(answer);
        any = true;
      }
    return any;
  }

  /** The questions' texts, in order (for tests). */
  List<String> questions() {
    var out = new ArrayList<String>();
    for (var b : choices.values()) out.add(b.getAccessibleContext().getAccessibleName());
    for (var f : fields.values()) out.add(f.getAccessibleContext().getAccessibleName());
    return out;
  }
}
