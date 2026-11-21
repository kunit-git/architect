package dev.architect.desktop;

import java.nio.file.Path;
import java.util.*;
import java.util.function.Function;

/** Answers dialogs from queued responses and records every question asked. */
final class ScriptedDialogs implements Dialogs {
  final Deque<Object> answers = new ArrayDeque<>();
  final List<String> asked = new ArrayList<>();
  final List<String> errors = new ArrayList<>();

  /** Queues answers in the order the questions will be asked. */
  ScriptedDialogs then(Object... values) {
    answers.addAll(Arrays.asList(values));
    return this;
  }

  private Object next(String question) {
    asked.add(question);
    if (answers.isEmpty()) throw new AssertionError("Unexpected dialog: " + question);
    var answer = answers.poll();
    return answer == NULL ? null : answer;
  }

  /** Queue marker for a cancelled dialog. */
  static final Object NULL = new Object();

  @Override
  public Path chooseDirectory(String title, String approveLabel) {
    return (Path) next("directory: " + title);
  }

  @Override
  public Path chooseSaveFile(String title, String suggestedName, String extension) {
    return (Path) next("save file: " + title + " [" + suggestedName + extension + "]");
  }

  @Override
  public Path chooseOpenFile(String title, String extension) {
    return (Path) next("open file: " + title + " [" + extension + "]");
  }

  @Override
  public String askText(String title, String prompt, String initial) {
    var answer = next("text: " + title + " [" + initial + "]");
    return answer == null ? null : answer.toString();
  }

  /**
   * Answers with a {@link Dialogs.NewModel}, or a {@code Function<List<String>, NewModel>} that
   * picks from the offered profiles.
   */
  @Override
  @SuppressWarnings("unchecked")
  public NewModel askNewModel(String title, String initialName, List<String> profiles) {
    var answer = next("new model: " + title + " [" + initialName + "] " + profiles);
    if (answer instanceof Function<?, ?> f)
      return ((Function<List<String>, NewModel>) f).apply(profiles);
    return (NewModel) answer;
  }

  @Override
  public boolean confirm(String title, String message) {
    return (Boolean) next("confirm: " + title + ": " + message);
  }

  @Override
  public int choose(String title, String message, List<String> options) {
    return (Integer) next("choose: " + title + ": " + message + " " + options);
  }

  @Override
  public int chooseRow(
      String title, String message, List<String> headings, List<List<String>> rows) {
    return (Integer) next("choose row: " + title + ": " + message + " " + rows);
  }

  /** Answers with a {@code List<Integer>} of checked indices. */
  @Override
  @SuppressWarnings("unchecked")
  public List<Integer> chooseMany(String title, String message, List<String> options) {
    var answer = next("choose many: " + title + ": " + message + " " + options);
    return answer == null ? List.of() : (List<Integer>) answer;
  }

  @Override
  public void error(String title, String message) {
    asked.add("error: " + title + ": " + message);
    errors.add(title + ": " + message);
  }

  final List<String> shownTexts = new ArrayList<>();

  @Override
  public void showText(String title, String message, String text) {
    asked.add("text shown: " + title);
    shownTexts.add(text);
  }

  @Override
  public Unsaved unsaved(String modelName) {
    return (Unsaved) next("unsaved: " + modelName);
  }

  @Override
  @SuppressWarnings("unchecked")
  public UUID pick(String title, List<Choice> choices) {
    var answer = next("pick: " + title);
    if (answer instanceof Function<?, ?> f)
      return ((Function<List<Choice>, UUID>) f).apply(choices);
    return (UUID) answer;
  }

  /** The last reference question's arguments, for assertions. */
  record ReferenceQuestion(
      List<ReferenceKind> kinds, boolean many, boolean allowNone, int max, List<UUID> selected) {
    /** The kind labels in drop-down order. */
    List<String> labels() {
      return kinds.stream().map(ReferenceKind::label).toList();
    }

    /** The IDs offered under the kind labelled {@code label}. */
    List<UUID> ids(String label) {
      return kinds.stream()
          .filter(k -> k.label().equals(label))
          .flatMap(k -> k.choices().stream())
          .map(ReferenceChoice::id)
          .toList();
    }
  }

  /**
   * Answers with a {@code List<UUID>}, or a {@code Function<ReferenceQuestion, List<UUID>>} that
   * may inspect the question first.
   */
  @Override
  @SuppressWarnings("unchecked")
  public List<UUID> pickReferences(
      String title,
      List<ReferenceKind> kinds,
      boolean many,
      boolean allowNone,
      int max,
      List<UUID> selected) {
    var answer = next("references: " + title);
    var question = new ReferenceQuestion(kinds, many, allowNone, max, List.copyOf(selected));
    if (answer instanceof Function<?, ?> f)
      return ((Function<ReferenceQuestion, List<UUID>>) f).apply(question);
    return (List<UUID>) answer;
  }

  /**
   * Answers with an Integer, or a {@code Function<JComponent, Integer>} that may operate the panel
   * (for example make decisions in the conflict resolver) before choosing a button.
   */
  @Override
  @SuppressWarnings("unchecked")
  public int showPanel(String title, javax.swing.JComponent panel, List<String> buttons) {
    var answer = next("panel: " + title + " " + buttons);
    if (answer instanceof Function<?, ?> f)
      return ((Function<javax.swing.JComponent, Integer>) f).apply(panel);
    return (Integer) answer;
  }

  String last() {
    return asked.isEmpty() ? "" : asked.getLast();
  }
}
