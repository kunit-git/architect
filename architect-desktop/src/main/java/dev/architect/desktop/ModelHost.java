package dev.architect.desktop;

import dev.architect.commands.generic.Edit;
import java.nio.file.Path;
import java.util.*;

/**
 * What the views of a model window need from it: the workspace and dialogs, saving, reopening and
 * navigation, and running edits with a readable rejection. The window implements it.
 */
interface ModelHost {
  ProfileModelWorkspace workspace();

  Dialogs dialogs();

  /** Saves; false (after telling the user) when it failed. */
  boolean save();

  /**
   * Saves every open model with unsaved changes; false (after telling the user) when one failed.
   */
  boolean saveAll();

  /** Saves the current state to another folder; false when cancelled or failed. */
  boolean saveCopy();

  /** Opens a model folder in this window, closing the current one; false when it failed. */
  boolean open(Path dir);

  /** Selects an item or diagram in the tree (and opens a diagram's editor). */
  void navigate(UUID id);

  void setStatus(String text);

  /** Runs edits as one transaction; the rejection's message when they were refused. */
  Optional<String> tryExecute(String label, List<? extends Edit> edits);
}
