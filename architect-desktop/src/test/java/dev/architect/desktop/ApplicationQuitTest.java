package dev.architect.desktop;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.application.ApplicationRuntime;
import dev.architect.commands.generic.SetValue;
import dev.architect.model.generic.Value;
import dev.architect.model.generic.ValuePath;
import dev.architect.storage.GenericReader;
import dev.architect.storage.GenericStore;
import dev.architect.testkit.ServicesModel;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import javax.swing.JFrame;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledIf;
import org.junit.jupiter.api.io.TempDir;

@DisabledIf(value = "java.awt.GraphicsEnvironment#isHeadless", disabledReason = "needs a window")
class ApplicationQuitTest {
  @TempDir Path temp;

  @Test
  void profileOnlyQuitCanBeCancelledAndThenSaved() throws Exception {
    var dir = temp.resolve("profile");
    try (var store = GenericStore.create(dir, ServicesModel.build())) {}
    Edt.run(
        () -> {
          var dialogs = new ScriptedDialogs();
          var workspace = new ProfileModelWorkspace(ApplicationRuntime.standard());
          var panel = new ProfileModelPanel(workspace, dialogs);
          panel.projectsOnly = false;
          var frame = new JFrame();
          try {
            assertTrue(panel.open(dir));
            frame.setContentPane(panel);
            frame.pack();
            ApplicationQuit.register(frame, panel::prepareExit, frame::dispose);
            workspace.execute(
                new SetValue(ServicesModel.LEDGER, ValuePath.of("name"), new Value.Text("Edited")));
            dialogs.then(Dialogs.Unsaved.CANCEL);
            assertFalse(ApplicationQuit.prepareQuit());
            assertTrue(frame.isDisplayable());
            assertTrue(workspace.session().isDirty());
            dialogs.then(Dialogs.Unsaved.SAVE);
            assertTrue(ApplicationQuit.prepareQuit());
            assertFalse(frame.isDisplayable());
            assertFalse(workspace.isOpen());
          } finally {
            workspace.close();
            frame.dispose();
          }
        });
    assertEquals(
        new Value.Text("Edited"),
        GenericReader.load(dir)
            .snapshot()
            .item(ServicesModel.LEDGER)
            .orElseThrow()
            .get("name")
            .orElseThrow());
  }

  @Test
  void quitChecksEveryWindowAndStopsOnCancellationOrFailedSave() throws Exception {
    Edt.run(
        () -> {
          var uml = new JFrame();
          var profile = new JFrame();
          var later = new JFrame();
          var checked = new ArrayList<String>();
          var allowClose = new boolean[] {false};
          try {
            for (var frame : List.of(uml, profile, later)) frame.pack();
            ApplicationQuit.register(
                uml,
                () -> {
                  checked.add("uml");
                  return true;
                },
                uml::dispose);
            ApplicationQuit.register(
                profile,
                () -> {
                  checked.add("profile");
                  return allowClose[0];
                },
                profile::dispose);
            ApplicationQuit.register(
                later,
                () -> {
                  checked.add("later");
                  return true;
                },
                later::dispose);
            assertFalse(ApplicationQuit.prepareQuit());
            assertEquals(List.of("uml", "profile"), checked);
            assertTrue(profile.isDisplayable());
            assertTrue(later.isDisplayable());
            allowClose[0] = true;
            checked.clear();
            assertTrue(ApplicationQuit.prepareQuit());
            assertEquals(List.of("profile", "later"), checked);
          } finally {
            for (var frame : List.of(uml, profile, later)) frame.dispose();
          }
        });
  }
}
