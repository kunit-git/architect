package dev.architect.desktop;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.application.ApplicationRuntime;
import java.nio.file.*;
import java.util.function.Function;
import javax.swing.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AppearanceTest {
  @TempDir Path temp;
  private static final String NIMBUS = "javax.swing.plaf.nimbus.NimbusLookAndFeel";

  @Test
  void changingAppearanceUpdatesEveryOpenWindowWithoutResizingOrLosingDrafts() throws Exception {
    org.junit.jupiter.api.Assumptions.assumeFalse(java.awt.GraphicsEnvironment.isHeadless());
    Edt.run(
        () -> {
          var original = UIManager.getLookAndFeel();
          var first = new JFrame();
          var second = new JFrame();
          try {
            UIManager.setLookAndFeel(UIManager.getCrossPlatformLookAndFeelClassName());
            var draft = new JTextField("unsaved draft");
            var button = new JButton("Save");
            first.add(draft);
            second.add(button);
            first.pack();
            second.pack();
            var bounds = first.getBounds();
            var previousUI = button.getUI();
            Appearance.apply(NIMBUS);
            assertNotEquals(previousUI.getClass(), button.getUI().getClass());
            assertTrue(draft.getUI().getClass().getName().contains("synth"));
            assertEquals("unsaved draft", draft.getText());
            assertEquals(bounds, first.getBounds());
          } finally {
            first.dispose();
            second.dispose();
            UIManager.setLookAndFeel(original);
          }
        });
  }

  @Test
  void settingsMenuAppliesAndPersistsAppearanceWithoutAnOpenModel() throws Exception {
    Edt.run(
        () -> {
          var original = UIManager.getLookAndFeel();
          try {
            var settings = UserSettings.load(temp);
            var dialogs =
                new ScriptedDialogs()
                    .then(
                        (Function<JComponent, Integer>)
                            panel -> {
                              ((SettingsPanel) panel).select(NIMBUS);
                              return 0;
                            });
            var panel =
                new ProfileModelPanel(
                    new ProfileModelWorkspace(ApplicationRuntime.standard()), dialogs, settings);
            var menu = panel.menuBar().getMenu(1);
            var item = menu.getItem(menu.getItemCount() - 1);
            assertEquals("Settings…", item.getText());
            assertNotNull(item.getAccelerator());
            assertTrue(item.isEnabled());
            item.doClick();
            assertEquals(NIMBUS, UIManager.getLookAndFeel().getClass().getName());
            assertEquals(NIMBUS, UserSettings.load(temp).lookAndFeel());
            UIManager.setLookAndFeel(original);
            Appearance.restore(UserSettings.load(temp));
            assertEquals(NIMBUS, UIManager.getLookAndFeel().getClass().getName());
            assertTrue(dialogs.errors.isEmpty());
          } finally {
            UIManager.setLookAndFeel(original);
          }
        });
  }

  @Test
  void cancelAndWindowCloseDiscardTheDraft() throws Exception {
    Edt.run(
        () -> {
          var settings = UserSettings.load(temp);
          var original = UIManager.getLookAndFeel();
          for (int result : new int[] {1, -1}) {
            var dialogs =
                new ScriptedDialogs()
                    .then(
                        (Function<JComponent, Integer>)
                            panel -> {
                              ((SettingsPanel) panel).select(NIMBUS);
                              return result;
                            });
            SettingsPanel.show(settings, dialogs);
            assertSame(original, UIManager.getLookAndFeel());
            assertEquals(UIManager.getCrossPlatformLookAndFeelClassName(), settings.lookAndFeel());
            assertFalse(Files.exists(temp.resolve(UserSettings.FILE)));
          }
        });
  }

  @Test
  void failedSaveRestoresAppearanceAndExplainsTheFailure() throws Exception {
    Files.writeString(temp.resolve("not-a-directory"), "occupied");
    Edt.run(
        () -> {
          var original = UIManager.getLookAndFeel();
          try {
            var settings = UserSettings.load(temp.resolve("not-a-directory"));
            var previous = settings.lookAndFeel();
            var dialogs =
                new ScriptedDialogs()
                    .then(
                        (Function<JComponent, Integer>)
                            panel -> {
                              ((SettingsPanel) panel).select(NIMBUS);
                              return 0;
                            });
            SettingsPanel.show(settings, dialogs);
            assertEquals(original.getClass(), UIManager.getLookAndFeel().getClass());
            assertEquals(previous, settings.lookAndFeel());
            assertEquals(1, dialogs.errors.size());
          } finally {
            UIManager.setLookAndFeel(original);
          }
        });
  }

  @Test
  void unavailableSavedAppearanceFallsBackToThePortableDefault() throws Exception {
    Edt.run(
        () -> {
          var original = UIManager.getLookAndFeel();
          try {
            UIManager.setLookAndFeel(NIMBUS);
            var settings = UserSettings.inMemory();
            settings.setLookAndFeel("unavailable.LookAndFeel");
            Appearance.restore(settings);
            assertEquals(
                UIManager.getCrossPlatformLookAndFeelClassName(),
                UIManager.getLookAndFeel().getClass().getName());
            assertTrue(
                Appearance.choices().stream()
                    .anyMatch(choice -> choice.className().equals(NIMBUS)));
          } finally {
            UIManager.setLookAndFeel(original);
          }
        });
  }
}
