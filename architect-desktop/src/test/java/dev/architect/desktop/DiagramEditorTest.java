package dev.architect.desktop;

import static dev.architect.testkit.SampleModels.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.*;
import dev.architect.diagrams.*;
import dev.architect.model.*;
import dev.architect.storage.ModelLayout;
import dev.architect.testkit.Ids;
import java.awt.event.*;
import java.awt.image.BufferedImage;
import java.nio.file.*;
import java.util.*;
import java.util.List;
import javax.imageio.ImageIO;
import javax.swing.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/** The diagram editor driven like a user would, headless: tabs, palette, gestures and keys. */
class DiagramEditorTest {
  static final UUID LINE_NODE = Ids.of("node:overview/LineItem");
  static final UUID PRIORITY_NODE = Ids.of("node:overview/PriorityOrder");
  static final UUID PRICED_NODE = Ids.of("node:overview/Priced");
  static final UUID LINES_EDGE = Ids.of("edge:overview/lines");
  static final UUID GENERALIZATION_EDGE = Ids.of("edge:overview/generalization");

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
        () -> {
          panel = new ArchitectPanel(workspace, UserSettings.load(temp.resolve("config")), dialogs);
          assertTrue(panel.actions().openPath(dir));
        });
  }

  @AfterEach
  void tearDown() throws Exception {
    Edt.run(workspace::close);
  }

  ModelSnapshot snapshot() {
    return workspace.state().snapshot();
  }

  DiagramCanvas openOverview() {
    assertTrue(panel.treePanel().select(OVERVIEW));
    // Enter in the tree opens the selected diagram.
    var tree = panel.treePanel().tree();
    var binding = tree.getInputMap(JComponent.WHEN_FOCUSED).get(KeyStroke.getKeyStroke("ENTER"));
    tree.getActionMap().get(binding).actionPerformed(null);
    return panel.activeCanvas().orElseThrow();
  }

  int undoDepth() {
    return workspace.session().history().size();
  }

  @Test
  void diagramsOpenFromTheTreeInTabsThatFollowTheModel() throws Exception {
    Edt.run(
        () -> {
          var canvas = openOverview();
          var tabs = panel.diagrams().tabbedPane();
          assertEquals(1, tabs.getTabCount());
          assertEquals("Order overview", tabs.getTitleAt(0));
          assertEquals(4, canvas.scene().nodes().size());
          assertEquals(3, canvas.scene().edges().size());
          // Opening again selects the same tab.
          panel.openDiagram(OVERVIEW);
          assertEquals(1, tabs.getTabCount());
          panel.openDiagram(CUSTOMER_VIEW);
          assertEquals(2, tabs.getTabCount());
          assertEquals(CUSTOMER_VIEW, panel.diagrams().active().orElseThrow().diagramId());

          // Renaming a diagram retitles its tab; deleting it closes the tab.
          assertTrue(panel.actions().rename(OVERVIEW, "Bestellungen"));
          assertEquals("Bestellungen", tabs.getTitleAt(0));
          panel.treePanel().select(CUSTOMER_VIEW);
          dialogs.then(true);
          panel.action("Delete…").actionPerformed(null);
          assertEquals(1, tabs.getTabCount());
          assertTrue(snapshot().elements().containsKey(CUSTOMER), "elements stay");
          panel.action("Undo").actionPerformed(null);
          panel.action("Close diagram").actionPerformed(null);
          assertEquals(0, tabs.getTabCount());
          assertFalse(panel.action("Zoom in").isEnabled());

          // Closing the model closes every diagram.
          panel.openDiagram(OVERVIEW);
          dialogs.then(Dialogs.Unsaved.DISCARD);
          assertTrue(panel.actions().closeModel());
          assertEquals(0, tabs.getTabCount());
        });
  }

  @Test
  void tabChangesSynchronizeTheActiveSelectionWithTreeAndProperties() throws Exception {
    Edt.run(
        () -> {
          var overview = openOverview();
          overview.select(List.of(ORDER_NODE));
          var customer = panel.openDiagram(CUSTOMER_VIEW).canvas();
          customer.select(customer.scene().viewsOf(CUSTOMER));
          var tabs = panel.diagrams().tabbedPane();
          tabs.setSelectedIndex(0);
          assertEquals(List.of(ORDER), overview.selectedElements());
          assertEquals(List.of(TreeRef.element(ORDER)), panel.treePanel().selection());
          assertEquals(TreeRef.element(ORDER), panel.properties().shown());
          panel.action("Close diagram").actionPerformed(null);
          assertEquals(List.of(CUSTOMER), customer.selectedElements());
          assertEquals(List.of(TreeRef.element(CUSTOMER)), panel.treePanel().selection());
          assertEquals(TreeRef.element(CUSTOMER), panel.properties().shown());
          // A newly opened tab has no selected shape: show the diagram itself.
          panel.openDiagram(OVERVIEW);
          assertEquals(TreeRef.diagramRef(OVERVIEW), panel.properties().shown());
        });
  }

  @Test
  void gestureReleaseUsesTheFinalPositionAndModifiersInOneUndoStep() throws Exception {
    Edt.run(
        () -> {
          var canvas = openOverview();
          canvas.setSize(canvas.getPreferredSize());
          var before = snapshot();
          int depth = undoDepth();
          mouse(canvas, MouseEvent.MOUSE_PRESSED, canvas.toView(new Pt(140, 110)), 0, 1);
          mouse(
              canvas,
              MouseEvent.MOUSE_DRAGGED,
              canvas.toView(new Pt(151, 121)),
              InputEvent.ALT_DOWN_MASK,
              1);
          mouse(canvas, MouseEvent.MOUSE_RELEASED, canvas.toView(new Pt(183, 153)), 0, 1);
          assertEquals(Bounds.of(80, 80, 200, 140.5), snapshot().nodes().get(ORDER_NODE).bounds());
          assertEquals(depth + 1, undoDepth());
          panel.action("Undo").actionPerformed(null);
          assertEquals(before.nodes(), snapshot().nodes());

          canvas.select(List.of(LINE_NODE));
          mouse(canvas, MouseEvent.MOUSE_PRESSED, canvas.toView(new Pt(520, 120)), 0, 1);
          mouse(canvas, MouseEvent.MOUSE_DRAGGED, canvas.toView(new Pt(540, 140)), 0, 1);
          mouse(
              canvas,
              MouseEvent.MOUSE_RELEASED,
              canvas.toView(new Pt(553, 161)),
              InputEvent.ALT_DOWN_MASK,
              1);
          assertEquals(Bounds.of(360, 40, 193, 121), snapshot().nodes().get(LINE_NODE).bounds());
          assertEquals(depth + 1, undoDepth());
          panel.action("Undo").actionPerformed(null);
          assertEquals(before.nodes(), snapshot().nodes());

          workspace.execute(new SetRoute(LINES_EDGE, List.of(Point.of(300, 10))));
          canvas.select(List.of(LINES_EDGE));
          depth = undoDepth();
          mouse(canvas, MouseEvent.MOUSE_PRESSED, canvas.toView(new Pt(300, 10)), 0, 1);
          mouse(canvas, MouseEvent.MOUSE_DRAGGED, canvas.toView(new Pt(310, 20)), 0, 1);
          mouse(
              canvas,
              MouseEvent.MOUSE_RELEASED,
              canvas.toView(new Pt(317, 27)),
              InputEvent.ALT_DOWN_MASK,
              1);
          assertEquals(List.of(Point.of(317, 27)), snapshot().edges().get(LINES_EDGE).points());
          assertEquals(depth + 1, undoDepth());
          panel.action("Undo").actionPerformed(null);
          assertEquals(List.of(Point.of(300, 10)), snapshot().edges().get(LINES_EDGE).points());

          // Clicking an off-grid handle must not snap it or create an undo step.
          canvas.select(List.of(ORDER_NODE));
          canvas.press(new Pt(240, 180.5), false);
          canvas.release(new Pt(240, 180.5));
          assertEquals(depth, undoDepth());
          assertEquals(before.nodes(), snapshot().nodes());
        });
  }

  @Test
  void addingABendToAGeneratedLoopPreservesItsRouteAndIsUndoable() throws Exception {
    Edt.run(
        () -> {
          var canvas = openOverview();
          canvas.setTool(DiagramTool.ASSOCIATION);
          canvas.press(new Pt(140, 110), false);
          canvas.release(new Pt(140, 110));
          var edge = canvas.scene().edge(canvas.selection().getFirst()).orElseThrow();
          var path = edge.path();
          assertEquals(5, path.size());
          assertTrue(edge.bends().isEmpty());
          var at = new Pt((path.get(1).x() + path.get(2).x()) / 2, path.get(1).y());
          var expected =
              new ArrayList<>(path.subList(1, path.size() - 1).stream().map(Pt::toPoint).toList());
          expected.add(1, at.toPoint());
          int depth = undoDepth();
          canvas.doubleClick(at);
          assertEquals(expected, snapshot().edges().get(edge.id()).points());
          var edited = canvas.scene().edge(edge.id()).orElseThrow();
          assertNotEquals(edited.path().getFirst(), edited.path().getLast());
          assertEquals(depth + 1, undoDepth());
          panel.action("Undo").actionPerformed(null);
          assertEquals(path, canvas.scene().edge(edge.id()).orElseThrow().path());
          assertTrue(snapshot().edges().get(edge.id()).points().isEmpty());
          panel.action("Redo").actionPerformed(null);
          assertEquals(expected, snapshot().edges().get(edge.id()).points());
        });
  }

  @Test
  void paletteToolsCreateElementsAndViewsInOneUndoStepWithClearOwnership() throws Exception {
    Edt.run(
        () -> {
          var canvas = openOverview();
          var depth = undoDepth();
          canvas.setTool(DiagramTool.CLASS);
          dialogs.then("Invoice");
          canvas.press(new Pt(603, 298), false);
          canvas.release(new Pt(603, 298));
          assertEquals("text: New class [Class1]", dialogs.asked.getLast());
          assertEquals(DiagramTool.SELECT, canvas.tool(), "the tool returns to Select");
          var invoice =
              snapshot().elements().values().stream()
                  .filter(e -> e instanceof UmlClass c && c.name().equals("Invoice"))
                  .findFirst()
                  .orElseThrow();
          assertEquals(ORDERING, invoice.ownerId(), "owned by the diagram's package");
          var node = canvas.scene().node(canvas.selection().getFirst()).orElseThrow();
          assertEquals(invoice.id(), node.elementId());
          assertEquals(new Rect(600, 300, 100, 50), node.bounds(), "snapped, default size");
          assertEquals(depth + 1, undoDepth());
          assertTrue(panel.status().contains("in 'Ordering'"), panel.status());
          // The tree and the form follow the new shape.
          assertEquals(List.of(TreeRef.element(invoice.id())), panel.treePanel().selection());

          // A generalization from Invoice to Order, dragged between the shapes.
          canvas.setTool(DiagramTool.GENERALIZATION);
          canvas.press(new Pt(650, 320), false);
          canvas.drag(new Pt(400, 200), false);
          canvas.drag(new Pt(100, 100), false);
          canvas.release(new Pt(100, 100));
          var edge = canvas.scene().edge(canvas.selection().getFirst()).orElseThrow();
          var generalization = (Generalization) snapshot().elements().get(edge.elementId());
          assertEquals(invoice.id(), generalization.ownerId());
          assertEquals(ORDER, generalization.generalId());
          assertEquals(depth + 2, undoDepth());

          // An invalid connection is explained and changes nothing.
          var before = workspace.state();
          canvas.setTool(DiagramTool.REALIZATION);
          canvas.press(new Pt(650, 320), false);
          canvas.release(new Pt(100, 100));
          assertTrue(
              dialogs.errors.getLast().contains("INVALID_REFERENCE_KIND"),
              dialogs.errors.toString());
          assertSame(before, workspace.state());

          // Releasing outside a shape or cancelling the name creates nothing.
          canvas.setTool(DiagramTool.DEPENDENCY);
          canvas.press(new Pt(650, 320), false);
          canvas.release(new Pt(900, 900));
          canvas.setTool(DiagramTool.INTERFACE);
          dialogs.then(ScriptedDialogs.NULL);
          canvas.press(new Pt(0, 400), false);
          canvas.release(new Pt(0, 400));
          assertSame(before, workspace.state());

          panel.action("Undo").actionPerformed(null);
          panel.action("Undo").actionPerformed(null);
          assertFalse(snapshot().elements().containsKey(invoice.id()));
          assertTrue(canvas.scene().node(node.id()).isEmpty(), "one undo removes element and view");
        });
  }

  @Test
  void aDragIsOneUndoableMoveThatSnapsToTheGrid() throws Exception {
    Edt.run(
        () -> {
          var canvas = openOverview();
          var depth = undoDepth();
          var before = snapshot();
          canvas.press(new Pt(140, 110), false);
          assertEquals(List.of(ORDER_NODE), canvas.selection());
          for (int i = 1; i <= 10; i++) canvas.drag(new Pt(140 + i * 3.3, 110 + i * 2.1), false);
          // Only the preview moved so far.
          assertEquals(before, snapshot());
          assertEquals(
              new Rect(70, 60, 200, 140.5),
              canvas.shownScene().node(ORDER_NODE).orElseThrow().bounds());
          canvas.release(new Pt(173, 131));
          assertEquals(depth + 1, undoDepth());
          assertEquals("Move shape", workspace.session().nextUndo().orElseThrow().label());
          assertEquals(Bounds.of(70, 60, 200, 140.5), snapshot().nodes().get(ORDER_NODE).bounds());
          assertEquals(before.edges(), snapshot().edges(), "manual routes are preserved");
          assertEquals(before.elements(), snapshot().elements());

          // Alt disables snapping; a click without dragging changes nothing.
          canvas.press(new Pt(150, 100), false);
          canvas.drag(new Pt(151.5, 100), true);
          canvas.release(new Pt(151.5, 100));
          assertEquals(
              Bounds.of(71.5, 60, 200, 140.5), snapshot().nodes().get(ORDER_NODE).bounds());
          var state = workspace.state();
          canvas.press(new Pt(150, 100), false);
          canvas.release(new Pt(150, 100));
          assertSame(state, workspace.state());

          panel.action("Undo").actionPerformed(null);
          panel.action("Undo").actionPerformed(null);
          assertEquals(before.nodes(), snapshot().nodes());
        });
  }

  @Test
  void marqueeAndExtendedSelectionMoveTogetherCarryingTheirRoutes() throws Exception {
    Edt.run(
        () -> {
          var canvas = openOverview();
          // Marquee around Order and PriorityOrder (and the generalization between them).
          canvas.press(new Pt(30, 30), false);
          canvas.drag(new Pt(250, 340), false);
          canvas.release(new Pt(250, 340));
          assertEquals(
              Set.of(ORDER_NODE, PRIORITY_NODE, GENERALIZATION_EDGE),
              Set.copyOf(canvas.selection()));
          // Shift-click adds LineItem; clicking it again removes it.
          canvas.press(new Pt(400, 60), true);
          canvas.release(new Pt(400, 60));
          assertTrue(canvas.selection().contains(LINE_NODE));
          canvas.press(new Pt(400, 60), true);
          canvas.release(new Pt(400, 60));
          assertFalse(canvas.selection().contains(LINE_NODE));

          var bends = snapshot().edges().get(GENERALIZATION_EDGE).points();
          canvas.press(new Pt(100, 100), false);
          canvas.drag(new Pt(120, 140), false);
          canvas.release(new Pt(120, 140));
          var delta = workspace.session().nextUndo().orElseThrow().delta();
          assertEquals(Set.of(ORDER_NODE, PRIORITY_NODE, GENERALIZATION_EDGE), delta.changedIds());
          assertEquals(
              Point.of(
                  bends.getFirst().x().doubleValue() + 20, bends.getFirst().y().doubleValue() + 40),
              snapshot().edges().get(GENERALIZATION_EDGE).points().getFirst());
          // Clicking empty space clears the selection.
          canvas.press(new Pt(900, 900), false);
          canvas.release(new Pt(900, 900));
          assertEquals(List.of(), canvas.selection());
        });
  }

  @Test
  void resizeHandlesAndBendPointsAreEditedWithOneCommandEach() throws Exception {
    Edt.run(
        () -> {
          var canvas = openOverview();
          canvas.select(List.of(LINE_NODE));
          // Bottom-right handle of LineItem (360,40 160×80).
          canvas.press(new Pt(520, 120), false);
          canvas.drag(new Pt(553, 161), false);
          canvas.release(new Pt(553, 161));
          assertEquals(Bounds.of(360, 40, 190, 120), snapshot().nodes().get(LINE_NODE).bounds());
          assertEquals("Resize shape", workspace.session().nextUndo().orElseThrow().label());
          // Shapes never shrink below the minimum size.
          canvas.press(new Pt(550, 160), false);
          canvas.drag(new Pt(0, 0), false);
          canvas.release(new Pt(0, 0));
          assertEquals(
              Bounds.of(360, 40, DiagramCanvas.MIN_SIZE, DiagramCanvas.MIN_SIZE),
              snapshot().nodes().get(LINE_NODE).bounds());
          panel.action("Undo").actionPerformed(null);

          // Double-click on the straight association adds a bend point where clicked.
          var path = canvas.scene().edge(LINES_EDGE).orElseThrow().path();
          var middle = Routing.midpoint(path);
          canvas.doubleClick(middle);
          assertEquals(List.of(middle.toPoint()), snapshot().edges().get(LINES_EDGE).points());
          assertEquals(List.of(LINES_EDGE), canvas.selection());
          // Dragging the bend point moves it (snapped); double-clicking it removes it.
          canvas.press(middle, false);
          canvas.drag(new Pt(301, 7), false);
          canvas.release(new Pt(301, 7));
          assertEquals(List.of(Point.of(300, 10)), snapshot().edges().get(LINES_EDGE).points());
          canvas.doubleClick(new Pt(300, 10));
          assertEquals(List.of(), snapshot().edges().get(LINES_EDGE).points());
          assertEquals(
              "Straighten connector", workspace.session().nextUndo().orElseThrow().label());

          // Straighten from the menu.
          canvas.select(List.of(GENERALIZATION_EDGE));
          assertTrue(panel.action("Straighten connector").isEnabled());
          panel.action("Straighten connector").actionPerformed(null);
          assertEquals(List.of(), snapshot().edges().get(GENERALIZATION_EDGE).points());
        });
  }

  @Test
  void keyboardSelectsMovesRemovesAndDeletes() throws Exception {
    Edt.run(
        () -> {
          var canvas = openOverview();
          press(canvas, KeyEvent.VK_TAB, 0);
          assertEquals(1, canvas.selection().size());
          var first = canvas.selection().getFirst();
          press(canvas, KeyEvent.VK_TAB, 0);
          press(canvas, KeyEvent.VK_TAB, InputEvent.SHIFT_DOWN_MASK);
          assertEquals(List.of(first), canvas.selection());
          canvas.select(List.of(ORDER_NODE));
          press(canvas, KeyEvent.VK_RIGHT, 0);
          press(canvas, KeyEvent.VK_DOWN, InputEvent.SHIFT_DOWN_MASK);
          assertEquals(Bounds.of(41, 50, 200, 140.5), snapshot().nodes().get(ORDER_NODE).bounds());

          // Delete removes the view (and its connectors) from the diagram only.
          press(canvas, KeyEvent.VK_DELETE, 0);
          assertFalse(snapshot().nodes().containsKey(ORDER_NODE));
          assertTrue(snapshot().elements().containsKey(ORDER));
          assertFalse(snapshot().edges().containsKey(LINES_EDGE));
          assertTrue(snapshot().nodes().containsKey(Ids.of("node:customer/Order")));
          assertEquals(List.of(), canvas.selection());
          panel.action("Undo").actionPerformed(null);

          // Shift+Delete deletes the element from the model after confirmation.
          canvas.select(List.of(LINE_NODE));
          dialogs.then(false);
          press(canvas, KeyEvent.VK_DELETE, InputEvent.SHIFT_DOWN_MASK);
          assertTrue(dialogs.last().startsWith("confirm: Confirm deletion: Delete 'LineItem'"));
          assertTrue(snapshot().elements().containsKey(LINE_ITEM));
          dialogs.then(true);
          press(canvas, KeyEvent.VK_DELETE, InputEvent.SHIFT_DOWN_MASK);
          assertFalse(snapshot().elements().containsKey(LINE_ITEM));

          // Ctrl+A, Escape, F2 rename.
          press(canvas, KeyEvent.VK_A, InputEvent.CTRL_DOWN_MASK);
          assertEquals(
              canvas.scene().nodes().size() + canvas.scene().edges().size(),
              canvas.selection().size());
          press(canvas, KeyEvent.VK_ESCAPE, 0);
          assertEquals(List.of(), canvas.selection());
          canvas.select(List.of(ORDER_NODE));
          dialogs.then("Bestellung");
          press(canvas, KeyEvent.VK_F2, 0);
          assertEquals("Bestellung", ((UmlClass) snapshot().elements().get(ORDER)).name());
          assertEquals(
              "Bestellung", canvas.scene().node(ORDER_NODE).orElseThrow().content().name());
        });
  }

  static void press(JComponent c, int key, int modifiers) {
    var binding =
        c.getInputMap(JComponent.WHEN_FOCUSED).get(KeyStroke.getKeyStroke(key, modifiers));
    assertNotNull(binding, "no binding for " + KeyEvent.getKeyText(key));
    c.getActionMap().get(binding).actionPerformed(null);
  }

  @Test
  void treeDiagramAndPropertiesShareOneSelection() throws Exception {
    Edt.run(
        () -> {
          var canvas = openOverview();
          canvas.select(List.of(PRIORITY_NODE));
          assertEquals(List.of(TreeRef.element(PRIORITY_ORDER)), panel.treePanel().selection());
          assertEquals(TreeRef.element(PRIORITY_ORDER), panel.properties().shown());
          assertEquals(List.of(PRIORITY_NODE), canvas.selection(), "the tree does not echo back");
          // Selecting in the tree highlights the element's views.
          panel.treePanel().select(LINE_ITEM);
          assertEquals(List.of(LINE_NODE), canvas.selection());
          panel.treePanel().select(CUSTOMER);
          assertEquals(List.of(), canvas.selection());
          // A property edit is shown on the diagram at once.
          panel.treePanel().select(ORDER);
          assertTrue(panel.actions().rename(ORDER, "Purchase"));
          assertEquals("Purchase", canvas.scene().node(ORDER_NODE).orElseThrow().content().name());
          // Enter on a shape shows its element's properties.
          canvas.select(List.of(LINE_NODE));
          press(canvas, KeyEvent.VK_ENTER, 0);
          assertEquals(TreeRef.element(LINE_ITEM), panel.properties().shown());
        });
  }

  @Test
  void existingElementsAreAddedWithTheirRelationshipsToShownElements() throws Exception {
    Edt.run(
        () -> {
          var canvas = openOverview();
          panel.treePanel().select(CUSTOMER);
          assertTrue(panel.action("Add to diagram").isEnabled());
          var depth = undoDepth();
          panel.action("Add to diagram").actionPerformed(null);
          assertEquals(depth + 1, undoDepth(), "node and connectors are one undo step");
          var views = canvas.scene().viewsOf(CUSTOMER);
          assertEquals(1, views.size());
          assertEquals(views, canvas.selection());
          var dependency = Ids.of("dependency:Order->Customer");
          assertEquals(1, canvas.scene().viewsOf(dependency).size(), "the dependency is drawn");
          var customer = canvas.scene().node(views.getFirst()).orElseThrow();
          for (var other : canvas.scene().nodes())
            if (!other.id().equals(customer.id()))
              assertFalse(customer.bounds().intersects(other.bounds()), "placed in free space");

          // Adding it again selects the existing view instead of duplicating it.
          canvas.select(List.of());
          panel.treePanel().select(CUSTOMER);
          panel.action("Add to diagram").actionPerformed(null);
          assertEquals(depth + 1, undoDepth());
          assertEquals(views, canvas.selection());
          // Dropping elements that cannot be nodes explains why.
          canvas.dropElements(List.of(ORDER_NUMBER), new Pt(0, 0));
          assertTrue(panel.status().contains("cannot be shown"), panel.status());
          // The same element may be shown on several diagrams.
          panel.openDiagram(CUSTOMER_VIEW);
          assertEquals(1, panel.activeCanvas().orElseThrow().scene().viewsOf(CUSTOMER).size());
        });
  }

  @Test
  void alignmentAndStylesChangeOnlyPresentation() throws Exception {
    Edt.run(
        () -> {
          var canvas = openOverview();
          canvas.select(List.of(ORDER_NODE, LINE_NODE, PRICED_NODE));
          var elements = snapshot().elements();
          panel.action("Align top").actionPerformed(null);
          for (var id : List.of(ORDER_NODE, LINE_NODE, PRICED_NODE))
            assertEquals(40, snapshot().nodes().get(id).y().doubleValue());
          panel.action("Align bottom").actionPerformed(null);
          for (var id : List.of(ORDER_NODE, LINE_NODE, PRICED_NODE)) {
            var b = snapshot().nodes().get(id).bounds();
            assertEquals(180.5, b.y().add(b.height()).doubleValue());
          }
          assertEquals("Align bottom", workspace.session().nextUndo().orElseThrow().label());
          var menu = panel.diagramMenu(canvas);
          var style = menuNamed(menu, "Style");
          item(style, "Red fill").doClick();
          for (var id : List.of(ORDER_NODE, LINE_NODE, PRICED_NODE))
            assertEquals("#fee2e2", snapshot().nodes().get(id).style().fillColor());
          item(style, "Default style").doClick();
          assertEquals(Style.DEFAULT, snapshot().nodes().get(ORDER_NODE).style());
          assertEquals(elements, snapshot().elements());
        });
  }

  static JMenu menuNamed(JPopupMenu menu, String text) {
    for (var c : menu.getComponents())
      if (c instanceof JMenu m && m.getText().equals(text)) return m;
    throw new AssertionError("No menu " + text);
  }

  static JMenuItem item(JMenu menu, String text) {
    for (var c : menu.getMenuComponents())
      if (c instanceof JMenuItem i && i.getText().equals(text)) return i;
    throw new AssertionError("No item " + text);
  }

  @Test
  void keyboardCreationAndConnectionUseTheContextMenu() throws Exception {
    Edt.run(
        () -> {
          var canvas = openOverview();
          canvas.select(List.of());
          var menu = panel.diagramMenu(canvas);
          dialogs.then("Payable");
          item(menuNamed(menu, "New on diagram"), "Interface…").doClick();
          var payable =
              snapshot().elements().values().stream()
                  .filter(e -> e instanceof UmlInterface i && i.name().equals("Payable"))
                  .findFirst()
                  .orElseThrow();
          var node = canvas.selection().getFirst();
          assertEquals(payable.id(), canvas.scene().node(node).orElseThrow().elementId());
          canvas.select(List.of(ORDER_NODE));
          dialogs.then(node);
          item(menuNamed(panel.diagramMenu(canvas), "Connect to"), "Interface realization…")
              .doClick();
          assertTrue(dialogs.last().startsWith("pick: Interface realization from 'Order (Class)'"));
          var edge = canvas.scene().edge(canvas.selection().getFirst()).orElseThrow();
          var realization = (InterfaceRealization) snapshot().elements().get(edge.elementId());
          assertEquals(ORDER, realization.ownerId());
          assertEquals(payable.id(), realization.contractId());
        });
  }

  @Test
  void mouseEventsDriveTheSameGestures() throws Exception {
    Edt.run(
        () -> {
          var canvas = openOverview();
          canvas.setSize(canvas.getPreferredSize());
          var depth = undoDepth();
          var start = canvas.toView(new Pt(140, 110));
          var end = canvas.toView(new Pt(180, 150));
          mouse(canvas, MouseEvent.MOUSE_PRESSED, start, 0, 1);
          for (int i = 1; i <= 5; i++)
            mouse(
                canvas,
                MouseEvent.MOUSE_DRAGGED,
                new java.awt.Point(
                    start.x + (end.x - start.x) * i / 5, start.y + (end.y - start.y) * i / 5),
                0,
                1);
          mouse(canvas, MouseEvent.MOUSE_RELEASED, end, 0, 1);
          assertEquals(depth + 1, undoDepth(), "one drag, one undo step");
          assertEquals(Bounds.of(80, 80, 200, 140.5), snapshot().nodes().get(ORDER_NODE).bounds());
          // Ctrl+wheel zooms.
          canvas.dispatchEvent(
              new MouseWheelEvent(
                  canvas,
                  MouseEvent.MOUSE_WHEEL,
                  0,
                  InputEvent.CTRL_DOWN_MASK,
                  10,
                  10,
                  0,
                  false,
                  MouseWheelEvent.WHEEL_UNIT_SCROLL,
                  1,
                  -1));
          assertTrue(canvas.zoom() > 1);
          // A double-click on a shape shows its properties.
          var order = canvas.toView(new Pt(180, 150));
          mouse(canvas, MouseEvent.MOUSE_PRESSED, order, 0, 2);
          assertEquals(TreeRef.element(ORDER), panel.properties().shown());
          // The tooltip names the element and its documentation's first line.
          assertEquals(
              "Order (Class) — A customer's \"order\".",
              canvas.getToolTipText(
                  new MouseEvent(
                      canvas, MouseEvent.MOUSE_MOVED, 0, 0, order.x, order.y, 0, false)));

          // Dragging with the middle button pans the view without changing the model.
          var scroll = (JScrollPane) SwingUtilities.getAncestorOfClass(JScrollPane.class, canvas);
          scroll.setSize(300, 200);
          scroll.validate();
          var state = workspace.state();
          var viewport = scroll.getViewport();
          var before = viewport.getViewPosition();
          middle(canvas, MouseEvent.MOUSE_PRESSED, 250, 150);
          middle(canvas, MouseEvent.MOUSE_DRAGGED, 200, 120);
          middle(canvas, MouseEvent.MOUSE_RELEASED, 200, 120);
          assertEquals(
              new java.awt.Point(before.x + 50, before.y + 30), viewport.getViewPosition());
          assertSame(state, workspace.state());
        });
  }

  /** A middle-button event; screen and component coordinates coincide off screen. */
  static void middle(JComponent c, int id, int x, int y) {
    int mask = id == MouseEvent.MOUSE_RELEASED ? 0 : InputEvent.BUTTON2_DOWN_MASK;
    c.dispatchEvent(new MouseEvent(c, id, 0, mask, x, y, x, y, 1, false, MouseEvent.BUTTON2));
  }

  static void mouse(JComponent c, int id, java.awt.Point p, int modifiers, int clicks) {
    int button = InputEvent.BUTTON1_DOWN_MASK;
    c.dispatchEvent(
        new MouseEvent(
            c,
            id,
            System.currentTimeMillis(),
            id == MouseEvent.MOUSE_RELEASED ? modifiers : modifiers | button,
            p.x,
            p.y,
            clicks,
            false,
            MouseEvent.BUTTON1));
  }

  @Test
  void layoutSavesAsPresentationRecordsAndReopensUnchanged() throws Exception {
    Edt.run(
        () -> {
          var canvas = openOverview();
          canvas.select(List.of(PRICED_NODE));
          press(canvas, KeyEvent.VK_LEFT, InputEvent.SHIFT_DOWN_MASK);
          assertTrue(panel.actions().save());
          assertTrue(panel.status().startsWith("Saved: 1 file(s) written"), panel.status());
          var moved = snapshot().nodes().get(PRICED_NODE);
          var file = ModelLayout.resolve(dir, ModelLayout.node(OVERVIEW, PRICED_NODE));
          assertTrue(Files.readString(file).contains("\"x\": -130.5"));
          assertTrue(panel.actions().closeModel());
          assertTrue(panel.actions().openPath(dir));
          assertEquals(moved, snapshot().nodes().get(PRICED_NODE));
          var reopened = panel.openDiagram(OVERVIEW).canvas();
          assertEquals(DiagramScene.of(snapshot(), OVERVIEW).nodes(), reopened.scene().nodes());
        });
  }

  @Test
  void agentEditsFromAnotherThreadAppearOnTheOpenDiagram() throws Exception {
    Edt.run(this::openOverview);
    var thread =
        new Thread(() -> workspace.session().execute(MoveViews.of(Set.of(LINE_NODE), 100, 0)));
    thread.start();
    thread.join();
    Edt.run(
        () ->
            assertEquals(
                new Rect(460, 40, 160, 80),
                panel.activeCanvas().orElseThrow().scene().node(LINE_NODE).orElseThrow().bounds()));
  }

  @Test
  void diagramsExportAsSvgAndPngAndPaintWithoutADisplay() throws Exception {
    Edt.run(
        () -> {
          var canvas = openOverview();
          var svg = temp.resolve("overview.svg");
          dialogs.then(svg);
          panel.action("Export as SVG…").actionPerformed(null);
          assertEquals("save file: Export diagram as SVG [Order overview.svg]", dialogs.last());
          assertEquals(SvgExport.write(canvas.scene()), Files.readString(svg));
          var png = temp.resolve("overview.png");
          dialogs.then(png);
          panel.action("Export as PNG…").actionPerformed(null);
          var image = ImageIO.read(png.toFile());
          assertTrue(image.getWidth() > 1000 && image.getHeight() > 500);
          dialogs.then(ScriptedDialogs.NULL);
          panel.action("Export as PNG…").actionPerformed(null);

          canvas.select(List.of(ORDER_NODE, LINES_EDGE));
          canvas.setSize(800, 600);
          var screen = new BufferedImage(800, 600, BufferedImage.TYPE_INT_RGB);
          var g = screen.createGraphics();
          canvas.paint(g);
          g.dispose();
          // Something other than the canvas color was drawn inside Order.
          var at = canvas.toView(new Pt(230, 172));
          assertNotEquals(0xFFFFFF, screen.getRGB(at.x, at.y) & 0xFFFFFF);
        });
  }
}
