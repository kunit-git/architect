package dev.architect.desktop;

import static dev.architect.testkit.SampleModels.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.*;
import dev.architect.diagrams.*;
import dev.architect.model.*;
import java.nio.file.*;
import java.util.*;
import java.util.List;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/** Copy/paste, scoped search, documentation, the consolidated problems view and empty states. */
class EditingConveniencesTest {
  @TempDir Path temp;
  Workspace workspace;
  ScriptedDialogs dialogs;
  ArchitectPanel panel;
  Path dir;

  @BeforeEach
  void setUp() throws Exception {
    dir = Fixtures.orders(temp.resolve("m"));
    workspace = new Workspace(-1);
    dialogs = new ScriptedDialogs();
    Edt.run(
        () ->
            panel =
                new ArchitectPanel(workspace, UserSettings.load(temp.resolve("config")), dialogs));
  }

  @AfterEach
  void tearDown() throws Exception {
    Edt.run(workspace::close);
  }

  ModelSnapshot snapshot() {
    return workspace.state().snapshot();
  }

  int undoDepth() {
    return workspace.session().history().size();
  }

  void open() {
    assertTrue(panel.actions().openPath(dir));
  }

  @Test
  void cutPasteWithDiagramFocusKeepsTheCutForPastingInTheTree() throws Exception {
    Edt.run(
        () -> {
          open();
          var canvas = panel.openDiagram(OVERVIEW).canvas();
          canvas.select(List.of(ORDER_NODE));
          var original = java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager();
          var focus =
              new java.awt.DefaultKeyboardFocusManager() {
                @Override
                public java.awt.Component getFocusOwner() {
                  return canvas;
                }
              };
          java.awt.KeyboardFocusManager.setCurrentKeyboardFocusManager(focus);
          try {
            panel.action("Cut").actionPerformed(null);
            var before = workspace.state();
            panel.action("Paste").actionPerformed(null);
            assertSame(before, workspace.state());
            assertTrue(panel.clipboard().isCut());
            assertEquals(List.of(ORDER), panel.clipboard().contents());
            assertEquals("Paste cut elements in the tree to move them", panel.status());
            ComponentDiagramTest.find(panel.diagramMenu(canvas), "Paste").doClick();
            assertSame(before, workspace.state());
          } finally {
            java.awt.KeyboardFocusManager.setCurrentKeyboardFocusManager(original);
          }
          panel.treePanel().select(PAYMENTS);
          panel.action("Paste").actionPerformed(null);
          assertEquals(PAYMENTS, snapshot().elements().get(ORDER).ownerId());
          assertTrue(panel.clipboard().isEmpty());
        });
  }

  @Test
  void rejectedDocumentationDraftKeepsItsTargetUntilAppliedOrReverted() throws Exception {
    Edt.run(
        () -> {
          open();
          panel.treePanel().select(CUSTOMER);
          var docs = panel.documentation();
          var orderDocs = snapshot().elements().get(ORDER).documentation();
          docs.area().setText("Customer draft\rwith invalid newline");
          panel.treePanel().select(ORDER);
          assertTrue(
              docs.heading()
                  .startsWith("Documentation of " + snapshot().elements().get(CUSTOMER).label()),
              docs.heading());
          assertTrue(docs.isDirty());
          // Another edit must refresh the state without retargeting the rejected draft.
          panel.actions().rename(ORDER, "Purchase");
          docs.area().setText("Customer draft with corrected newline");
          var depth = undoDepth();
          assertTrue(docs.commitPendingEdit());
          assertEquals(depth + 1, undoDepth());
          assertEquals(
              "Customer draft with corrected newline",
              snapshot().elements().get(CUSTOMER).documentation());
          assertEquals(orderDocs, snapshot().elements().get(ORDER).documentation());
          assertTrue(docs.heading().startsWith("Documentation of Purchase"));
          assertEquals(orderDocs, docs.area().getText());
          panel.actions().undo();
          assertEquals("Customer (顧客).", snapshot().elements().get(CUSTOMER).documentation());

          panel.treePanel().select(CUSTOMER);
          docs.area().setText("invalid\rdraft");
          panel.treePanel().select(ORDER);
          var escape = docs.area().getInputMap().get(javax.swing.KeyStroke.getKeyStroke("ESCAPE"));
          docs.area().getActionMap().get(escape).actionPerformed(null);
          assertFalse(docs.isDirty());
          assertTrue(docs.heading().startsWith("Documentation of Purchase"));
          assertEquals(orderDocs, docs.area().getText());
        });
  }

  @Test
  void documentationDraftCannotLeakAfterItsTargetIsDeletedOrModelIsClosed() throws Exception {
    Edt.run(
        () -> {
          open();
          panel.treePanel().select(CUSTOMER);
          var docs = panel.documentation();
          var orderDocs = snapshot().elements().get(ORDER).documentation();
          docs.area().setText("invalid\rdraft");
          panel.treePanel().select(ORDER);
          workspace.execute(new Delete(Set.of(CUSTOMER)));
          assertFalse(docs.isDirty());
          assertEquals(orderDocs, docs.area().getText());
          docs.area().setText("another\rinvalid draft");
          workspace.close();
          open();
          panel.treePanel().select(ORDER);
          assertFalse(docs.isDirty());
          assertEquals(orderDocs, docs.area().getText());
        });
  }

  @Test
  void emptyStatesExplainWhatToDo() throws Exception {
    Edt.run(
        () -> {
          assertTrue(panel.diagrams().hint().contains("No model is open"));
          open();
          assertTrue(panel.diagrams().hint().contains("No diagram is open"));
          // A new, empty diagram paints guidance (headless painting must not fail).
          assertTrue(
              panel
                  .actions()
                  .execute(
                      "t",
                      "d",
                      List.of(new CreateDiagram(null, SALES, DiagramKind.CLASS_DIAGRAM, "Empty"))));
          var empty =
              snapshot().diagrams().values().stream()
                  .filter(d -> d.name().equals("Empty"))
                  .findFirst()
                  .orElseThrow();
          var canvas = panel.openDiagram(empty.id()).canvas();
          canvas.setSize(600, 400);
          var image =
              new java.awt.image.BufferedImage(600, 400, java.awt.image.BufferedImage.TYPE_INT_RGB);
          var g = image.createGraphics();
          canvas.paint(g);
          g.dispose();
          assertTrue(canvas.scene().nodes().isEmpty());
        });
  }

  @Test
  void copyAndPasteInTheTreeDuplicatesAndCutMoves() throws Exception {
    Edt.run(
        () -> {
          open();
          assertTrue(panel.treePanel().select(ORDER));
          panel.action("Copy").actionPerformed(null);
          assertTrue(panel.status().startsWith("Copied 1 element(s)"), panel.status());
          // Pasting onto an attribute goes to the nearest owner that may own a class.
          assertTrue(panel.treePanel().select(ORDER_NUMBER));
          var depth = undoDepth();
          panel.action("Paste").actionPerformed(null);
          assertEquals(depth + 1, undoDepth());
          var copies =
              snapshot().elements().values().stream()
                  .filter(e -> e instanceof UmlClass c && c.name().equals("Order copy"))
                  .toList();
          assertEquals(1, copies.size());
          assertEquals(ORDERING, copies.getFirst().ownerId());
          assertEquals(
              4,
              workspace.state().children(copies.getFirst().id()).stream()
                  .filter(e -> e instanceof UmlAttribute)
                  .count(),
              "members are copied");

          // Cut and paste moves (no copy) and empties the clipboard.
          assertTrue(panel.treePanel().select(CUSTOMER));
          panel.action("Cut").actionPerformed(null);
          assertTrue(panel.treePanel().select(PAYMENTS));
          panel.action("Paste").actionPerformed(null);
          assertEquals(PAYMENTS, snapshot().elements().get(CUSTOMER).ownerId());
          assertFalse(panel.action("Paste").isEnabled());

          // An owner that cannot hold the copy is explained.
          assertTrue(panel.treePanel().select(ORDER_NUMBER));
          panel.action("Copy").actionPerformed(null);
          assertTrue(panel.treePanel().select(SALES));
          var before = workspace.state();
          panel.action("Paste").actionPerformed(null);
          assertTrue(dialogs.last().startsWith("error: Cannot paste"), dialogs.last());
          assertSame(before, workspace.state());
        });
  }

  @Test
  void pastingOnADiagramDuplicatesWithLayoutOrShowsTheSameElements() throws Exception {
    Edt.run(
        () -> {
          open();
          var canvas = panel.openDiagram(OVERVIEW).canvas();
          canvas.select(List.of(ORDER_NODE));
          canvas.requestFocusInWindow();
          var clipboard = panel.clipboard();
          var layout = Map.of(ORDER, canvas.scene().node(ORDER_NODE).orElseThrow().bounds());
          assertTrue(clipboard.copy(canvas.selectedElements(), layout, false));
          var depth = undoDepth();
          var views = clipboard.pasteOnDiagram(OVERVIEW, new Pt(0, 0));
          assertEquals(depth + 1, undoDepth(), "copy and view are one undo step");
          assertEquals(1, views.size());
          var node = snapshot().nodes().get(views.getFirst());
          assertEquals(
              new Rect(60, 60, 200, 140.5).toBounds(), node.bounds(), "copied layout + 20");
          var copy = snapshot().elements().get(node.elementId());
          assertEquals("Order copy", copy.label());
          assertEquals(ORDERING, copy.ownerId());
          // Paste as views shows the original element (here: already shown, so it is selected).
          assertTrue(panel.action("Paste as views").isEnabled());
          panel.action("Paste as views").actionPerformed(null);
          assertEquals(List.of(ORDER_NODE), canvas.selection());
          assertEquals(depth + 1, undoDepth());
        });
  }

  @Test
  void scopedSearchFindsNamesAndDocumentationAndFollowsEdits() throws Exception {
    Edt.run(
        () -> {
          open();
          var search = panel.search();
          assertTrue(panel.treePanel().select(ORDERING));
          panel.action("Find…").actionPerformed(null);
          assertEquals(2, search.scopeBox().getItemCount(), "whole model or the selection");
          assertEquals(1, search.scopeBox().getSelectedIndex());
          search.queryField().setText("order");
          search.run();
          var labels = new ArrayList<String>();
          for (int i = 0; i < search.resultList().getModel().getSize(); i++)
            labels.add(search.resultList().getModel().getElementAt(i).label());
          assertTrue(labels.contains("Class Order"), labels.toString());
          assertTrue(labels.stream().noneMatch(l -> l.contains("Customer")), "scoped: " + labels);
          // The whole model, limited to classes, with documentation.
          search.scopeBox().setSelectedIndex(0);
          search.queryField().setText("owned by the order");
          search.run();
          assertEquals(1, search.resultList().getModel().getSize(), search.summary());
          var hit = search.resultList().getModel().getElementAt(0);
          assertEquals(ORDER, hit.id());
          assertTrue(
              hit.detail().contains("documentation: Lines are owned by the order."), hit.detail());
          search.documentationBox().doClick();
          assertEquals(0, search.resultList().getModel().getSize(), "names only now");
          // Results follow edits.
          search.documentationBox().doClick();
          panel.actions().rename(ORDER, "Purchase");
          assertEquals("Class Purchase", search.resultList().getModel().getElementAt(0).label());
          // Enter navigates.
          search.resultList().setSelectedIndex(0);
          var binding =
              search
                  .resultList()
                  .getInputMap(javax.swing.JComponent.WHEN_FOCUSED)
                  .get(javax.swing.KeyStroke.getKeyStroke("ENTER"));
          search.resultList().getActionMap().get(binding).actionPerformed(null);
          assertEquals(List.of(TreeRef.element(ORDER)), panel.treePanel().selection());
        });
  }

  @Test
  void theDocumentationViewEditsAsOneCommandAndCommitsBeforeSaving() throws Exception {
    Edt.run(
        () -> {
          open();
          assertTrue(panel.treePanel().select(CUSTOMER));
          var docs = panel.documentation();
          assertTrue(
              docs.heading()
                  .startsWith("Documentation of " + snapshot().elements().get(CUSTOMER).label()),
              docs.heading());
          docs.area().setText("A person who orders.\nSecond line.");
          assertTrue(docs.isDirty());
          var depth = undoDepth();
          assertTrue(docs.commitPendingEdit());
          assertEquals(depth + 1, undoDepth());
          assertEquals(
              "A person who orders.\nSecond line.",
              snapshot().elements().get(CUSTOMER).documentation());
          // A draft is committed by Save, like the property form's fields.
          docs.area().setText("Changed before saving.");
          panel.action("Save").actionPerformed(null);
          assertFalse(docs.isDirty());
          assertFalse(workspace.session().isDirty());
          assertEquals(
              "Changed before saving.", snapshot().elements().get(CUSTOMER).documentation());
          // Invalid text (CR) is explained and kept as a draft.
          docs.area().setText("bad\rtext");
          assertFalse(docs.commitPendingEdit());
          assertTrue(docs.isDirty());
          // Diagrams have documentation too; switching the selection commits nothing invalid.
          docs.area().setText("fixed");
          assertTrue(panel.treePanel().select(OVERVIEW));
          assertEquals("fixed", snapshot().elements().get(CUSTOMER).documentation());
          assertTrue(docs.heading().startsWith("Documentation of Order overview"), docs.heading());
        });
  }

  @Test
  void theProblemsViewCombinesCategoriesAndFilters() throws Exception {
    Edt.run(
        () -> {
          open();
          // A semantic warning (duplicate name) and an inheritance cycle (semantic error).
          panel
              .actions()
              .execute(
                  "t", "dup", List.of(CreateElement.named(ElementKind.CLASS, ORDERING, "Order")));
          panel
              .actions()
              .execute(
                  "t",
                  "cycle",
                  List.of(
                      new CreateElement(
                          null,
                          ElementKind.GENERALIZATION,
                          ORDER,
                          Map.of("generalId", PRIORITY_ORDER),
                          null)));
          var problems = panel.problems();
          assertEquals(2, problems.shownCount(), problems.summary());
          problems.severityFilter().setSelectedIndex(1);
          assertEquals(1, problems.shownCount());
          assertEquals("Error", problems.table().getValueAt(0, 0));
          problems.severityFilter().setSelectedIndex(2);
          assertEquals("DUPLICATE_NAME", problems.table().getValueAt(0, 2));
          problems.severityFilter().setSelectedIndex(0);
          problems.categoryFilter().setSelectedIndex(2);
          assertEquals(0, problems.shownCount(), "no structural findings");
          problems.categoryFilter().setSelectedIndex(3);
          assertEquals(2, problems.shownCount());
          assertEquals(ProblemsPanel.Category.SEMANTIC, problems.category(0));
          // Storage findings appear in the same view.
          problems.categoryFilter().setSelectedIndex(0);
          problems.show(
              workspace.state(),
              List.of(Diagnostic.warning("NON_CANONICAL", "elements/x.json", "not canonical")));
          assertEquals(3, problems.shownCount());
          problems.categoryFilter().setSelectedIndex(1);
          assertEquals(1, problems.shownCount());
          assertEquals("Storage", problems.table().getValueAt(0, 1));
        });
  }
}
