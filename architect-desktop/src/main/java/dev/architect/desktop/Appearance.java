package dev.architect.desktop;

import java.awt.Window;
import java.util.ArrayList;
import java.util.List;
import javax.swing.*;

/** Application-wide Swing appearance. All operations run on the event dispatch thread. */
final class Appearance {
  private Appearance() {}

  record Choice(String label, String className) {
    @Override
    public String toString() {
      return label;
    }
  }

  static List<Choice> choices() {
    var result = new ArrayList<Choice>();
    for (var info : UIManager.getInstalledLookAndFeels()) {
      try {
        var look = UIManager.createLookAndFeel(info.getName());
        if (look.isSupportedLookAndFeel())
          result.add(new Choice(info.getName(), info.getClassName()));
      } catch (UnsupportedLookAndFeelException | LinkageError ignored) {
        // An optional look and feel may not be available in this runtime.
      }
    }
    return List.copyOf(result);
  }

  static void restore(UserSettings settings) {
    try {
      apply(settings.lookAndFeel());
    } catch (ReflectiveOperationException | UnsupportedLookAndFeelException e) {
      try {
        apply(UIManager.getCrossPlatformLookAndFeelClassName());
      } catch (ReflectiveOperationException | UnsupportedLookAndFeelException fallback) {
        System.err.println("Could not restore appearance: " + fallback.getMessage());
      }
    }
  }

  static void apply(String className)
      throws ReflectiveOperationException, UnsupportedLookAndFeelException {
    if (UIManager.getLookAndFeel().getClass().getName().equals(className)) return;
    if (choices().stream().noneMatch(choice -> choice.className().equals(className)))
      throw new UnsupportedLookAndFeelException(
          "This look and feel is not available on this computer.");
    UIManager.setLookAndFeel(className);
    for (var window : Window.getWindows()) {
      if (window.isDisplayable()) SwingUtilities.updateComponentTreeUI(window);
    }
  }
}
