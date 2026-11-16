package dev.architect.desktop;

import dev.architect.application.ApplicationRuntime;
import java.awt.*;
import java.awt.event.*;
import java.nio.file.Path;
import javax.swing.*;

/**
 * Opens Architect windows ({@link ProfileModelPanel}): each model gets its own window and its own
 * writer lock. Call on the event dispatch thread.
 */
public final class ProfileModelFrame {
  private ProfileModelFrame() {}

  /** A window with {@code model} open, or null if it could not be opened. */
  public static JFrame open(Path model, ApplicationRuntime runtime) {
    var frame = frame(runtime);
    var panel = (ProfileModelPanel) frame.getContentPane();
    frame.setVisible(true);
    panel.restoreLayout();
    if (!panel.open(model)) {
      frame.dispose();
      return null;
    }
    return frame;
  }

  /** A window that asks for a profile and creates a model selecting it. */
  public static JFrame newModel(ApplicationRuntime runtime) {
    var frame = frame(runtime);
    var panel = (ProfileModelPanel) frame.getContentPane();
    frame.setVisible(true);
    panel.restoreLayout();
    if (!panel.newModel()) {
      frame.dispose();
      return null;
    }
    return frame;
  }

  /** A window that previews a draft profile folder in a temporary sample model. */
  public static JFrame preview(ApplicationRuntime runtime) {
    var frame = frame(runtime);
    var panel = (ProfileModelPanel) frame.getContentPane();
    frame.setVisible(true);
    panel.restoreLayout();
    panel.previewProfile();
    if (!panel.workspace().isOpen()) {
      frame.dispose();
      return null;
    }
    return frame;
  }

  /**
   * A window with saved bounds and panel layout from {@code settings}, which it updates when it
   * closes; {@code onScreen} tells whether saved bounds are still visible.
   */
  static JFrame create(
      ApplicationRuntime runtime,
      UserSettings settings,
      long watchSettleMillis,
      java.util.function.Predicate<Rectangle> onScreen) {
    Appearance.restore(settings);
    var frame = new JFrame("Architect");
    ApplicationBrand.applyTo(frame);
    frame.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
    var panel =
        new ProfileModelPanel(
            new ProfileModelWorkspace(runtime, watchSettleMillis),
            new SwingDialogs(frame),
            settings);
    frame.setContentPane(panel);
    frame.setJMenuBar(panel.menuBar());
    panel.setTitleListener(
        title -> {
          frame.setTitle(title);
          // macOS shows a dot in the close button for unsaved documents.
          frame.getRootPane().putClientProperty("Window.documentModified", title.startsWith("*"));
        });
    Runnable exit =
        () -> {
          if (frame.getExtendedState() == Frame.NORMAL) settings.setWindowBounds(frame.getBounds());
          settings.setWindowMaximized((frame.getExtendedState() & Frame.MAXIMIZED_BOTH) != 0);
          try {
            settings.save();
          } catch (java.io.IOException e) {
            System.err.println("Could not save preferences: " + e.getMessage());
          }
          frame.dispose();
        };
    panel.setExitHandler(exit);
    ApplicationQuit.register(frame, panel::prepareExit, exit);
    frame.addWindowListener(
        new WindowAdapter() {
          @Override
          public void windowClosing(WindowEvent e) {
            if (panel.prepareExit()) exit.run();
          }
        });
    var bounds = settings.windowBounds().filter(onScreen);
    if (bounds.isPresent()) frame.setBounds(bounds.get());
    else {
      frame.setSize(1200, 760);
      frame.setLocationByPlatform(true);
    }
    if (settings.windowMaximized()) frame.setExtendedState(Frame.MAXIMIZED_BOTH);
    return frame;
  }

  private static JFrame frame(ApplicationRuntime runtime) {
    return create(
        runtime,
        DesktopApplication.settings(),
        DesktopApplication.WATCH_SETTLE_MILLIS,
        DesktopApplication::onScreen);
  }
}
