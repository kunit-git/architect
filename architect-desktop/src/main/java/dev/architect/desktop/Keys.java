package dev.architect.desktop;

import java.awt.event.ActionEvent;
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
}
