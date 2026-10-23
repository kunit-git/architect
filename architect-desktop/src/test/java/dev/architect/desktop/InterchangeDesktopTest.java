package dev.architect.desktop;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.SetProperty;
import dev.architect.interchange.*;
import dev.architect.model.*;
import dev.architect.testkit.ShopModel;
import java.nio.file.*;
import java.util.*;
import java.util.function.Function;
import javax.swing.JComponent;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 * XMI in the desktop (ADR 0008 §6, P7-65): export writes the library's bytes; an import is reviewed
 * before anything changes, cancelling changes nothing, and applying it is one undo step.
 */
class InterchangeDesktopTest {
  @TempDir Path temp;
  Workspace workspace;
  ScriptedDialogs dialogs;
  List<String> status;
  ModelActions actions;

  @BeforeEach
  void setUp() {
    workspace = new Workspace(-1);
    dialogs = new ScriptedDialogs();
    status = new ArrayList<>();
    actions =
        new ModelActions(
            workspace, UserSettings.load(temp.resolve("config")), dialogs, status::add);
  }

  @AfterEach
  void tearDown() throws Exception {
    Edt.run(workspace::close);
  }

  @Test
  void exportThenReviewCancelAndApplyAnImportAsOneUndoStep() throws Exception {
    var shop = Fixtures.shop(temp.resolve("shop"));
    var xmi = temp.resolve("shop.xmi");
    var target = temp.resolve("target");
    Edt.run(
        () -> {
          assertTrue(actions.openPath(shop));
          dialogs.then(xmi);
          assertTrue(actions.exportXmi());
          assertEquals("text shown: XMI export report", dialogs.last());
          assertTrue(dialogs.shownTexts.getLast().contains("DIAGRAMS_NOT_EXPORTED"));
          assertArrayEquals(XmiExport.write(ShopModel.snapshot()).bytes(), Files.readAllBytes(xmi));
          assertTrue(status.getLast().contains("diagrams are not included"), status.getLast());

          // Importing its own export finds every element again and changes nothing.
          dialogs.then(xmi, 0);
          assertFalse(actions.importXmi(workspace.state().snapshot().modelId()));
          assertEquals("panel: Import XMI: nothing to change [Close]", dialogs.last());
          assertFalse(workspace.session().isDirty());
          assertTrue(actions.closeModel());

          dialogs.then(target, "Target");
          assertTrue(actions.newModel());
          var root = workspace.state().snapshot().modelId();
          var revision = workspace.state().revision();
          var rows = new int[1];
          Function<JComponent, Integer> cancel =
              panel -> {
                rows[0] = ((ImportReviewPanel) panel).report.getRowCount();
                return 1;
              };
          dialogs.then(xmi, cancel);
          assertFalse(actions.importXmi(root));
          assertEquals("panel: Import XMI [Import, Cancel]", dialogs.last());
          assertEquals(1, rows[0], "the root's documentation is reported");
          assertEquals(revision, workspace.state().revision(), "cancelling changes nothing");

          dialogs.then(xmi, 0);
          assertTrue(actions.importXmi(root));
          var snapshot = workspace.state().snapshot();
          assertEquals(ShopModel.snapshot().elements().size(), snapshot.elements().size());
          assertTrue(workspace.session().isDirty(), "imported but not saved");
          assertEquals("Import shop.xmi", workspace.session().nextUndo().orElseThrow().label());
          assertTrue(status.getLast().startsWith("Imported shop.xmi: "), status.getLast());
          actions.undo();
          assertEquals(1, workspace.state().snapshot().elements().size(), "one undo step");
          actions.redo();

          dialogs.then(ScriptedDialogs.NULL);
          assertFalse(actions.importXmi(root), "a cancelled file choice");
        });
  }

  @Test
  void exportShowsContentLossesAsWellAsTheDiagramNotice() throws Exception {
    var shop = Fixtures.shop(temp.resolve("shop"));
    Edt.run(
        () -> {
          assertTrue(actions.openPath(shop));
          var application =
              workspace.state().snapshot().elements().values().stream()
                  .filter(e -> e instanceof StereotypeApplication)
                  .findFirst()
                  .orElseThrow();
          workspace
              .session()
              .execute(new SetProperty(application.id(), "documentation", "Application notes"));
          var before = workspace.state().snapshot();
          dialogs.then(temp.resolve("export.xmi"));
          assertTrue(actions.exportXmi());
          assertEquals("text shown: XMI export report", dialogs.last());
          assertTrue(dialogs.shownTexts.getLast().contains("APPLICATION_DETAILS_NOT_EXPORTED"));
          assertTrue(dialogs.shownTexts.getLast().contains("DIAGRAMS_NOT_EXPORTED"));
          assertEquals(before, workspace.state().snapshot());
        });
  }

  @Test
  void unreadableFilesAreExplained() throws Exception {
    var shop = Fixtures.shop(temp.resolve("shop"));
    var bad = temp.resolve("bad.xmi");
    Files.writeString(bad, "<!DOCTYPE x><x/>");
    Edt.run(
        () -> {
          assertTrue(actions.openPath(shop));
          dialogs.then(bad);
          assertFalse(actions.importXmi(workspace.state().snapshot().modelId()));
          assertTrue(
              dialogs.errors.getLast().startsWith("Cannot import: "), dialogs.errors.toString());
          assertFalse(workspace.session().isDirty());
        });
  }
}
