package dev.architect.desktop;

import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.util.function.BooleanSupplier;
import javax.swing.*;

/** Key bindings of components. */
final class Keys {
  private Keys() {}

  /** Runs {@code action} when the component (or a component inside it) has focus. */
  static void bind(JComponent c, int key, int modifiers, String name, Runnable action) {
    c.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke(key, modifiers), name);
    c.getActionMap()
        .put(
            name,
            new AbstractAction() {
              @Override
              public void actionPerformed(ActionEvent e) {
                action.run();
              }
            });
  }

  /**
   * Enter does what a double-click does on {@code tree}: {@code open} the selected row, and when it
   * opens nothing, expand or collapse the selected node.
   */
  static void bindActivate(JTree tree, BooleanSupplier open) {
    bind(
        tree,
        KeyEvent.VK_ENTER,
        0,
        "architect-open",
        () -> {
          if (open.getAsBoolean()) return;
          var path = tree.getLeadSelectionPath();
          if (path == null || tree.getModel().isLeaf(path.getLastPathComponent())) return;
          if (tree.isExpanded(path)) tree.collapsePath(path);
          else tree.expandPath(path);
        });
  }
}
