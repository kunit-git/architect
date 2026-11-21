package dev.architect.desktop;

import java.nio.file.Path;
import java.util.*;
import javax.swing.Icon;

/**
 * The questions the desktop asks the user. {@link SwingDialogs} shows modal Swing dialogs; tests
 * supply scripted answers, so every flow can be verified without a display.
 */
public interface Dialogs {
  enum Unsaved {
    SAVE,
    DISCARD,
    CANCEL
  }

  /** One selectable element in a picker. */
  record Choice(UUID id, String label, String detail, Icon icon) {}

  /** A directory, or null if cancelled. */
  Path chooseDirectory(String title, String approveLabel);

  /**
   * A file to write, or null if cancelled. The name gets {@code extension} (for example ".svg") if
   * it has none; replacing an existing file is confirmed by the dialog.
   */
  Path chooseSaveFile(String title, String suggestedName, String extension);

  /** An existing file to read with {@code extension} (for example ".xmi"), or null if cancelled. */
  Path chooseOpenFile(String title, String extension);

  /** Text entered by the user, or null if cancelled. */
  String askText(String title, String prompt, String initial);

  /** A new model's name and the index of its profile among the options. */
  record NewModel(String name, int profile) {}

  /**
   * A new model's name and profile, asked together: a name field and a drop-down of {@code
   * profiles}, the first selected; null if cancelled. The name is never blank.
   */
  NewModel askNewModel(String title, String initialName, List<String> profiles);

  /** True if the user confirmed. */
  boolean confirm(String title, String message);

  /** The index of the chosen option, or -1 if cancelled. */
  int choose(String title, String message, List<String> options);

  /**
   * The index of the row chosen from a table with these column headings, or -1 if cancelled. For
   * options that are records rather than a few words, which {@link #choose} would show as buttons.
   */
  int chooseRow(String title, String message, List<String> headings, List<List<String>> rows);

  /**
   * The indices (ascending) of the options checked in a scrolling list of check boxes, none checked
   * at first; empty if cancelled or nothing was checked. For picking several of many options.
   */
  List<Integer> chooseMany(String title, String message, List<String> options);

  void error(String title, String message);

  /**
   * Shows selectable text the user may copy (for example a credential shown once), with an
   * explanation.
   */
  void showText(String title, String message, String text);

  /** What to do with unsaved changes before closing the model. */
  Unsaved unsaved(String modelName);

  /**
   * Shows a component (for example the conflict resolver) in a modal dialog with the given buttons.
   *
   * @return the index of the button pressed, or -1 if the dialog was closed
   */
  int showPanel(String title, javax.swing.JComponent panel, List<String> buttons);

  /** The chosen element, or null if cancelled. */
  UUID pick(String title, List<Choice> choices);

  /**
   * The chosen element, or null if cancelled, from choices listed in groups: each choice's detail
   * names its group, and choices of one group are adjacent.
   */
  default UUID pickGrouped(String title, List<Choice> choices) {
    return pick(title, choices);
  }

  /** An element a reference may point at: one row of {@link #pickReferences}. */
  record ReferenceChoice(UUID id, String name, String kind, String location, Icon icon) {}

  /** One entry of {@link #pickReferences}'s kind drop-down, with the elements of that kind. */
  record ReferenceKind(String label, List<ReferenceChoice> choices) {}

  /**
   * The elements chosen for a reference, or null if cancelled. A drop-down offers {@code kinds}
   * (after "None" when {@code allowNone}); a table below lists the chosen kind's elements. With
   * {@code many} each row has a check box, checks are kept while switching kinds and at most {@code
   * max} may be checked (-1: no limit); otherwise one row is selected. {@code selected} starts
   * checked or selected. "None", or nothing checked, answers an empty list.
   */
  List<UUID> pickReferences(
      String title,
      List<ReferenceKind> kinds,
      boolean many,
      boolean allowNone,
      int max,
      List<UUID> selected);
}
