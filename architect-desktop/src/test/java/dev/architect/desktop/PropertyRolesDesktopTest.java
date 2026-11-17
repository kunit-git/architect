package dev.architect.desktop;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.application.ApplicationRuntime;
import dev.architect.diagrams.Pt;
import dev.architect.model.generic.Item;
import dev.architect.model.generic.Value.Text;
import dev.architect.profiles.model.Snapshot;
import dev.architect.testkit.TestProfiles;
import java.nio.file.Path;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * A profile that names items by {@code title} and documents them in {@code notes} (the tasks
 * sample, FIX_ARCH.md P4b): creating a model, tree labels, rename, numbered copies, search and
 * documentation editing all follow the declared roles, with no Java for the profile.
 */
class PropertyRolesDesktopTest {
  @TempDir Path temp;
  final ScriptedDialogs dialogs = new ScriptedDialogs();

  static Text text(Item item, String key) {
    return (Text) item.values().get(key);
  }

  static UUID titled(Snapshot s, String title) {
    return s.items().stream()
        .filter(i -> new Text(title).equals(i.values().get("title")))
        .map(Item::id)
        .findFirst()
        .orElseThrow(() -> new AssertionError("no task " + title));
  }

  @Test
  void aTitleAndNotesProfileIsNamedRenamedCopiedSearchedAndDocumented() throws Exception {
    var dir = temp.resolve("launch");
    Edt.run(
        () -> {
          var panel =
              new ProfileModelPanel(
                  new ProfileModelWorkspace(ApplicationRuntime.standard()), dialogs);
          panel.projectsOnly = false;
          try {
            dialogs.then(new Dialogs.NewModel("Launch", 0), TestProfiles.tasksDir(), dir);
            assertTrue(panel.newModel(), dialogs.asked.toString());
            var s = panel.workspace().state().snapshot();
            var root = s.item(s.modelId()).orElseThrow();
            assertEquals(new Text("Launch"), text(root, "title"), "the root is named by title");
            assertEquals("Launch", ProfileModelTree.label(s, root.id()));

            var canvas = panel.activeCanvas().orElseThrow();
            canvas.useTool(ProfileModelPanelTest.tool(canvas, "task"));
            canvas.toolClick(new Pt(40, 40));
            s = panel.workspace().state().snapshot();
            var task = titled(s, "Task");
            assertEquals(new Text("T-1"), text(s.item(task).orElseThrow(), "code"));
            assertEquals(
                "T-1: Task", ProfileModelTree.label(s, task), "the tree shows the derived label");

            assertTrue(panel.tree().select(task));
            dialogs.then("Design");
            panel.renameSelection();
            s = panel.workspace().state().snapshot();
            assertEquals(new Text("Design"), text(s.item(task).orElseThrow(), "title"));
            assertFalse(s.item(task).orElseThrow().values().containsKey("name"));
            assertEquals("T-1: Design", ProfileModelTree.label(s, task));

            assertTrue(panel.tree().select(task));
            panel.duplicateSelection();
            s = panel.workspace().state().snapshot();
            var copy = titled(s, "Design copy");
            assertEquals(new Text("T-2"), text(s.item(copy).orElseThrow(), "code"));

            assertTrue(panel.tree().select(task));
            var docs = panel.documentation();
            assertTrue(docs.area().isEditable(), "notes are the documentation");
            docs.area().setText("Sketch the launch page.");
            assertTrue(docs.commitPendingEdit());
            s = panel.workspace().state().snapshot();
            assertEquals(
                new Text("Sketch the launch page."), text(s.item(task).orElseThrow(), "notes"));

            var search = panel.search();
            search.queryField().setText("design");
            search.run();
            assertEquals(2, search.resultList().getModel().getSize(), search.summary());
            search.queryField().setText("launch page");
            search.run();
            assertEquals(1, search.resultList().getModel().getSize(), search.summary());
            assertEquals(task, search.resultList().getModel().getElementAt(0).id());
          } finally {
            panel.workspace().close();
          }
        });
  }
}
