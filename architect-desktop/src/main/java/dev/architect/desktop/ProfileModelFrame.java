package dev.architect.desktop;

import dev.architect.commands.generic.ProfileRuntime;
import java.awt.*;
import java.awt.event.*;
import java.nio.file.Path;
import javax.swing.*;

/**
 * Opens a window for a format-2 model ({@link ProfileModelPanel}). Format-1 UML models keep the
 * main window until the UML profile replaces it (profile milestone 4); each profile model gets its
 * own window and its own writer lock. Call on the event dispatch thread.
 */
public final class ProfileModelFrame {
  private ProfileModelFrame() {}

  /** A window with {@code model} open, or null if it could not be opened. */
  public static JFrame open(Path model, ProfileRuntime runtime) {
    var frame = frame(runtime);
    var panel = (ProfileModelPanel) frame.getContentPane();
    frame.setVisible(true);
    if (!panel.open(model)) {
      frame.dispose();
      return null;
    }
    return frame;
  }

  /** A window that asks for a profile and creates a model selecting it. */
  public static JFrame newModel(ProfileRuntime runtime) {
    var frame = frame(runtime);
    var panel = (ProfileModelPanel) frame.getContentPane();
    frame.setVisible(true);
    if (!panel.newModel()) {
      frame.dispose();
      return null;
    }
    return frame;
  }

  /** A window that previews a draft profile folder in a temporary sample model. */
  public static JFrame preview(ProfileRuntime runtime) {
    var frame = frame(runtime);
    var panel = (ProfileModelPanel) frame.getContentPane();
    frame.setVisible(true);
    panel.previewProfile();
    if (!panel.workspace().isOpen()) {
      frame.dispose();
      return null;
    }
    return frame;
  }

  private static JFrame frame(ProfileRuntime runtime) {
    var frame = new JFrame("Architect");
    ApplicationBrand.applyTo(frame);
    frame.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
    var panel = new ProfileModelPanel(new ProfileModelWorkspace(runtime), new SwingDialogs(frame));
    frame.setContentPane(panel);
    frame.setJMenuBar(panel.menuBar());
    panel.setTitleListener(
        title -> {
          frame.setTitle(title);
          frame.getRootPane().putClientProperty("Window.documentModified", title.startsWith("*"));
        });
    panel.setExitHandler(frame::dispose);
    ApplicationQuit.register(frame, panel::prepareExit, frame::dispose);
    frame.addWindowListener(
        new WindowAdapter() {
          @Override
          public void windowClosing(WindowEvent e) {
            if (panel.prepareExit()) frame.dispose();
          }
        });
    frame.setSize(1200, 760);
    frame.setLocationByPlatform(true);
    return frame;
  }
}
