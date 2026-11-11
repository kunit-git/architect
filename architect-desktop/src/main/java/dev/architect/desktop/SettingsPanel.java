package dev.architect.desktop;

import java.awt.BorderLayout;
import java.awt.event.KeyEvent;
import java.io.IOException;
import java.util.List;
import javax.swing.*;

/** Appearance settings edited as a draft until the user chooses OK. */
final class SettingsPanel extends JPanel {
  private final JComboBox<Appearance.Choice> lookAndFeel =
      new JComboBox<>(Appearance.choices().toArray(Appearance.Choice[]::new));

  SettingsPanel(UserSettings settings) {
    super(new BorderLayout(12, 16));
    setBorder(BorderFactory.createEmptyBorder(12, 12, 12, 12));
    var label = new JLabel("Look & feel:");
    label.setDisplayedMnemonic(KeyEvent.VK_L);
    label.setLabelFor(lookAndFeel);
    lookAndFeel.getAccessibleContext().setAccessibleName("Look & feel");
    select(settings.lookAndFeel());
    add(label, BorderLayout.WEST);
    add(lookAndFeel, BorderLayout.CENTER);
    add(
        new JLabel("Applies to all open windows and is remembered for next time."),
        BorderLayout.SOUTH);
  }

  void select(String className) {
    for (int i = 0; i < lookAndFeel.getItemCount(); i++) {
      if (lookAndFeel.getItemAt(i).className().equals(className)) {
        lookAndFeel.setSelectedIndex(i);
        return;
      }
    }
    var current = UIManager.getLookAndFeel().getClass().getName();
    if (!current.equals(className)) select(current);
  }

  static void show(UserSettings settings, Dialogs dialogs) {
    var panel = new SettingsPanel(settings);
    if (dialogs.showPanel("Settings", panel, List.of("OK", "Cancel")) != 0) return;
    var choice = (Appearance.Choice) panel.lookAndFeel.getSelectedItem();
    if (choice == null) return;
    var previousSetting = settings.lookAndFeel();
    var previousLook = UIManager.getLookAndFeel().getClass().getName();
    try {
      Appearance.apply(choice.className());
      settings.setLookAndFeel(choice.className());
      settings.save();
    } catch (ReflectiveOperationException | UnsupportedLookAndFeelException | IOException e) {
      settings.setLookAndFeel(previousSetting);
      try {
        Appearance.apply(previousLook);
      } catch (ReflectiveOperationException | UnsupportedLookAndFeelException rollback) {
        e.addSuppressed(rollback);
      }
      dialogs.error("Could not save settings", e.getMessage());
    }
  }
}
