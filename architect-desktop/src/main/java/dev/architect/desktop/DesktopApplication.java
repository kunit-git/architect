package dev.architect.desktop;

import java.awt.*;
import java.awt.event.*;
import java.io.IOException;
import java.nio.file.Path;
import javax.swing.*;

/** Creates the main window. Preferences are kept in {@link UserSettings}, outside model files. */
public final class DesktopApplication {
  /** Quiet period before the file watcher verifies changes. */
  static final long WATCH_SETTLE_MILLIS = 400;

  private DesktopApplication() {}

  /**
   * Shows the main window on the event dispatch thread.
   *
   * @param model a model directory to open, or null
   */
  public static void launch(Path model) {
    SwingUtilities.invokeLater(
        () -> {
          if (model != null
              && java.nio.file.Files.isDirectory(model)
              && dev.architect.storage.GenericReader.formatVersion(model).orElse(1) == 2) {
            // A profile model gets its own window; the UML window opens only if it fails.
            if (ProfileModelFrame.open(
                    model, dev.architect.commands.generic.ProfileRuntime.standard())
                != null) return;
            open(null);
          } else open(model);
        });
  }

  static JFrame open(Path model) {
    var settings = UserSettings.load(UserSettings.defaultDirectory());
    var frame = new JFrame("Architect");
    ApplicationBrand.applyTo(frame);
    frame.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
    var workspace = new Workspace(WATCH_SETTLE_MILLIS);
    var panel = new ArchitectPanel(workspace, settings, new SwingDialogs(frame));
    frame.setJMenuBar(panel.menuBar());
    frame.setContentPane(panel);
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
          } catch (IOException e) {
            System.err.println("Could not save preferences: " + e.getMessage());
          }
          frame.dispose();
        };
    panel.setExitHandler(exit);
    frame.addWindowListener(
        new WindowAdapter() {
          @Override
          public void windowClosing(WindowEvent e) {
            if (panel.prepareExit()) exit.run();
          }
        });
    ApplicationQuit.register(frame, panel::prepareExit, exit);
    var bounds = settings.windowBounds().filter(DesktopApplication::onScreen);
    if (bounds.isPresent()) frame.setBounds(bounds.get());
    else {
      frame.setSize(1200, 760);
      frame.setLocationByPlatform(true);
    }
    if (settings.windowMaximized()) frame.setExtendedState(Frame.MAXIMIZED_BOTH);
    frame.setVisible(true);
    panel.restoreLayout();
    if (model != null) panel.actions().openPath(model);
    return frame;
  }

  /** Ignores saved bounds that no longer intersect any screen (for example a removed monitor). */
  private static boolean onScreen(Rectangle bounds) {
    for (var device : GraphicsEnvironment.getLocalGraphicsEnvironment().getScreenDevices())
      if (device.getDefaultConfiguration().getBounds().intersects(bounds)) return true;
    return false;
  }
}
