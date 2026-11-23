package dev.architect.desktop;

import dev.architect.application.ApplicationRuntime;
import java.awt.*;
import java.awt.event.*;
import java.nio.file.Path;
import javax.swing.*;

/**
 * Creates the application's windows. Preferences are kept in {@link UserSettings}, outside model
 * files.
 */
public final class DesktopApplication {
  /** Quiet period before the file watcher verifies changes. */
  static final long WATCH_SETTLE_MILLIS = 400;

  private DesktopApplication() {}

  private static final class Preferences {
    private static final UserSettings SETTINGS = UserSettings.load(UserSettings.defaultDirectory());
  }

  static UserSettings settings() {
    return Preferences.SETTINGS;
  }

  /**
   * Shows a window on the event dispatch thread.
   *
   * @param model a model directory to open, or null
   */
  public static void launch(Path model, ApplicationRuntime runtime) {
    EdtStats.install();
    SwingUtilities.invokeLater(() -> open(model, runtime));
  }

  static JFrame open(Path model, ApplicationRuntime runtime) {
    var settings = settings();
    var frame =
        ProfileModelFrame.create(
            runtime, settings, WATCH_SETTLE_MILLIS, DesktopApplication::onScreen);
    var panel = (ProfileModelPanel) frame.getContentPane();
    frame.setVisible(true);
    panel.restoreLayout();
    if (model != null) panel.open(model);
    return frame;
  }

  /** Ignores saved bounds that no longer intersect any screen (for example a removed monitor). */
  static boolean onScreen(Rectangle bounds) {
    for (var device : GraphicsEnvironment.getLocalGraphicsEnvironment().getScreenDevices())
      if (device.getDefaultConfiguration().getBounds().intersects(bounds)) return true;
    return false;
  }
}
