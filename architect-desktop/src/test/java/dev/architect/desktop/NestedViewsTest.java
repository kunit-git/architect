package dev.architect.desktop;

import static dev.architect.testkit.ShopModel.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.*;
import dev.architect.diagrams.*;
import dev.architect.model.*;
import dev.architect.testkit.Ids;
import java.nio.file.*;
import java.util.*;
import java.util.List;
import javax.swing.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/** Shapes drawn inside the shapes of the elements that contain them, and moving with them. */
class NestedViewsTest {
  static final UUID LANE = view(CUSTOMER);
  static final UUID CHECKOUT = view(CHECK_OUT);

  @TempDir Path temp;
  Workspace workspace;
  ScriptedDialogs dialogs;
  ArchitectPanel panel;

  static UUID view(UUID element) {
    return Ids.of("shop:node:a/" + element);
  }

  @BeforeEach
  void setUp() throws Exception {
    var dir = Fixtures.shop(temp.resolve("shop"));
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

  static void drag(DiagramCanvas canvas, Pt from, Pt to) {
    canvas.press(from, false);
    canvas.drag(to, true);
    canvas.release(to, true);
  }

  @Test
  void aShapeDrawnInsideAnotherIsNestedAndMovesWithIt() throws Exception {
    Edt.run(
        () -> {
          var canvas = panel.openDiagram(ACTIVITY_DIAGRAM).canvas();
          canvas.setTool(DiagramTool.ACTION);
          dialogs.then("Browse");
          canvas.press(new Pt(250, 150), false);
          canvas.release(new Pt(250, 150));
          var browse = canvas.selection().getFirst();
          assertEquals(LANE, snapshot().nodes().get(browse).parentId());
          assertEquals(250, canvas.scene().node(browse).get().bounds().x());
          var stored = snapshot().nodes().get(browse);
          // Dragging the lane by an empty spot moves the action, without rewriting it.
          drag(canvas, new Pt(40, 740), new Pt(60, 740));
          assertSame(stored, snapshot().nodes().get(browse));
          assertEquals(270, canvas.scene().node(browse).orElseThrow().bounds().x());
          assertEquals(List.of(), workspace.state().structuralDiagnostics());
        });
  }

  @Test
  void draggingAShapeIntoOrOutOfAContainingShapeChangesWhereItIsDrawn() throws Exception {
    Edt.run(
        () -> {
          var canvas = panel.openDiagram(ACTIVITY_DIAGRAM).canvas();
          // Check out (70,190 100×40) is drawn in its lane but not nested yet.
          assertNull(snapshot().nodes().get(CHECKOUT).parentId());
          var depth = workspace.session().history().size();
          drag(canvas, new Pt(120, 210), new Pt(130, 210));
          assertEquals(depth + 1, workspace.session().history().size(), "one undo step");
          assertEquals(LANE, snapshot().nodes().get(CHECKOUT).parentId());
          assertEquals(new Rect(80, 190, 100, 40), canvas.scene().node(CHECKOUT).get().bounds());
          // Out of every shape that contains it: top-level again, and out of the Customer's lane.
          drag(canvas, new Pt(130, 210), new Pt(830, 210));
          assertNull(snapshot().nodes().get(CHECKOUT).parentId());
          assertEquals(new Rect(780, 190, 100, 40), canvas.scene().node(CHECKOUT).get().bounds());
          assertNull(((OpaqueAction) snapshot().elements().get(CHECK_OUT)).responsibleId());
          // Dropped in the Shop lane, the Shop executes it and its lane holds it.
          drag(canvas, new Pt(830, 210), new Pt(430, 210));
          assertEquals(view(SHOP), snapshot().nodes().get(CHECKOUT).parentId());
          assertEquals(SHOP, ((OpaqueAction) snapshot().elements().get(CHECK_OUT)).responsibleId());
        });
  }

  @Test
  void contentsAreNotAddedWithTheirContainerButCanBeShownAndHidden() throws Exception {
    var diagram = UUID.randomUUID();
    Edt.run(
        () -> {
          workspace.execute(
              "Create diagram",
              List.of(
                  new CreateDiagram(
                      diagram, REQUIREMENTS, DiagramKind.ACTIVITY_DIAGRAM, "Overview")));
          var canvas = panel.openDiagram(diagram).canvas();
          canvas.dropElements(List.of(CUSTOMER), new Pt(40, 40));
          assertEquals(1, canvas.scene().nodes().size(), "contents are not added");
          var lane = canvas.selection().getFirst();
          var actions = panel.diagramActions();
          // A lane's contents are the nodes its element executes.
          var hidden =
              actions.hiddenContents(canvas.scene(), lane).stream().map(Element::id).toList();
          assertTrue(hidden.containsAll(List.of(FILL_CART, CHECK_OUT)), hidden.toString());
          assertFalse(hidden.contains(CONFIRM_ORDER), "the Shop executes it");

          // The context menu offers them.
          canvas.select(List.of(lane));
          var menu = panel.diagramMenu(canvas);
          var contents =
              Arrays.stream(menu.getComponents())
                  .filter(c -> c instanceof JMenu m && m.getText().equals("Show contents"))
                  .map(JMenu.class::cast)
                  .findFirst()
                  .orElseThrow();
          assertEquals("All (" + hidden.size() + ")", contents.getItem(0).getText());

          // They go inside the lane, which grows to hold them.
          var shown = actions.showContents(diagram, lane, hidden);
          var scene = canvas.scene();
          for (var id : shown) {
            assertEquals(lane, snapshot().nodes().get(id).parentId());
            var bounds = scene.node(id).orElseThrow().bounds();
            assertTrue(scene.node(lane).orElseThrow().bounds().contains(bounds));
          }
          assertEquals(List.of(), actions.hiddenContents(scene, lane));
          assertEquals(List.of(), workspace.state().structuralDiagnostics());

          // Hiding a lane's contents removes their views, not the elements.
          assertTrue(actions.removeFromDiagram(scene.nested(lane)));
          assertEquals(List.of(), canvas.scene().nested(lane));
          assertNotNull(snapshot().elements().get(CHECK_OUT));

          // An element dropped on a shape that contains it is drawn inside it.
          var laneBounds = canvas.scene().node(lane).orElseThrow().bounds();
          canvas.dropElements(List.of(CHECK_OUT), new Pt(laneBounds.x() + 30, laneBounds.y() + 60));
          var checkout = canvas.selection().getFirst();
          assertEquals(lane, snapshot().nodes().get(checkout).parentId());
          // Removing the lane's shape removes everything drawn inside it.
          assertTrue(actions.removeFromDiagram(List.of(lane)));
          assertEquals(List.of(), canvas.scene().nodes());
        });
  }

  @Test
  void anActivityDrawnInsideAnActivityIsNestedInIt() throws Exception {
    var diagram = UUID.randomUUID();
    Edt.run(
        () -> {
          workspace.execute(
              "Create diagram",
              List.of(
                  new CreateDiagram(
                      diagram, REQUIREMENTS, DiagramKind.ACTIVITY_DIAGRAM, "Refunds")));
          var canvas = panel.openDiagram(diagram).canvas();
          canvas.setTool(DiagramTool.ACTIVITY);
          dialogs.then("Refund");
          canvas.press(new Pt(40, 40), false);
          canvas.release(new Pt(40, 40));
          var outer = canvas.selection().getFirst();
          var outerElement = snapshot().nodes().get(outer).elementId();
          assertEquals(REQUIREMENTS, snapshot().elements().get(outerElement).ownerId());
          var bounds = canvas.scene().node(outer).orElseThrow().bounds();
          canvas.setTool(DiagramTool.ACTIVITY);
          dialogs.then("Verify");
          var inside = new Pt(bounds.x() + 20, bounds.y() + 40);
          canvas.press(inside, false);
          canvas.release(inside);
          var inner = canvas.selection().getFirst();
          var innerElement = snapshot().nodes().get(inner).elementId();
          assertEquals(outerElement, snapshot().elements().get(innerElement).ownerId());
          assertEquals(outer, snapshot().nodes().get(inner).parentId());
          // An activity drawn on an activity's own diagram outside every activity shape is not.
          var own = panel.openDiagram(ACTIVITY_DIAGRAM).canvas();
          own.setTool(DiagramTool.ACTIVITY);
          dialogs.then("Audit");
          own.press(new Pt(900, 100), false);
          own.release(new Pt(900, 100));
          var audit = snapshot().nodes().get(own.selection().getFirst()).elementId();
          assertNotEquals(PLACE_ORDER_ACTIVITY, snapshot().elements().get(audit).ownerId());
          assertEquals(List.of(), workspace.state().structuralDiagnostics());
        });
  }

  /** Draws with the palette tool for {@code kind} at {@code at}; returns the new view. */
  UUID draw(DiagramCanvas canvas, DiagramKind diagramKind, ElementKind kind, Pt at, String name) {
    canvas.setTool(
        DiagramTool.palette(diagramKind).stream().filter(t -> t.kind == kind).findFirst().get());
    dialogs.then(name);
    canvas.press(at, false);
    canvas.release(at);
    return canvas.selection().getFirst();
  }

  UUID elementOf(UUID view) {
    return snapshot().nodes().get(view).elementId();
  }

  @Test
  void aComponentDrawnInsideAComponentIsOwnedByItAndNested() throws Exception {
    Edt.run(
        () -> {
          var canvas = panel.openDiagram(COMPONENTS_DIAGRAM).canvas();
          var orderService = Ids.of("shop:node:c/OrderService");
          var inner =
              draw(
                  canvas,
                  DiagramKind.COMPONENT_DIAGRAM,
                  ElementKind.COMPONENT,
                  new Pt(100, 100),
                  "Validator");
          assertEquals(ORDER_SERVICE, snapshot().elements().get(elementOf(inner)).ownerId());
          assertEquals(orderService, snapshot().nodes().get(inner).parentId());
          // It moves with the outer component.
          var before = canvas.scene().node(inner).orElseThrow().bounds();
          assertTrue(panel.diagramActions().move(List.of(orderService), 30, 0));
          assertEquals(before.translate(30, 0), canvas.scene().node(inner).orElseThrow().bounds());
          assertEquals(List.of(), workspace.state().structuralDiagnostics());
        });
  }

  @Test
  void draggingAComponentIntoAnotherMovesItThereInOneStep() throws Exception {
    Edt.run(
        () -> {
          var canvas = panel.openDiagram(COMPONENTS_DIAGRAM).canvas();
          var orderService = Ids.of("shop:node:c/OrderService");
          var audit =
              draw(
                  canvas,
                  DiagramKind.COMPONENT_DIAGRAM,
                  ElementKind.COMPONENT,
                  new Pt(700, 600),
                  "Audit");
          var element = elementOf(audit);
          var owner = snapshot().elements().get(element).ownerId();
          assertNull(snapshot().nodes().get(audit).parentId());
          var center = canvas.scene().node(audit).orElseThrow().bounds().center();
          var depth = workspace.session().history().size();
          // Dropped with its center inside Order service (40,40 200×150).
          drag(canvas, center, new Pt(140, 115));
          assertEquals(depth + 1, workspace.session().history().size(), dialogs.errors.toString());
          assertEquals(ORDER_SERVICE, snapshot().elements().get(element).ownerId());
          assertEquals(orderService, snapshot().nodes().get(audit).parentId());
          assertEquals(List.of(), workspace.state().structuralDiagnostics());
          // Dragging it out again leaves it owned by Order service, but free-standing.
          drag(canvas, new Pt(140, 115), center);
          assertNull(snapshot().nodes().get(audit).parentId());
          assertEquals(ORDER_SERVICE, snapshot().elements().get(element).ownerId());
          workspace.undo();
          workspace.undo();
          assertEquals(owner, snapshot().elements().get(element).ownerId());
          assertNull(snapshot().nodes().get(audit).parentId());
        });
  }

  @Test
  void aRefusedNewOwnerStillMovesTheShape() throws Exception {
    Edt.run(
        () -> {
          var canvas = panel.openDiagram(COMPONENTS_DIAGRAM).canvas();
          var inventory = Ids.of("shop:node:c/Inventory");
          var owner = snapshot().elements().get(INVENTORY).ownerId();
          // Inventory is a part of the Shop wired by a connector: it cannot leave the Shop.
          drag(canvas, new Pt(140, 470), new Pt(140, 115));
          assertEquals(List.of(), dialogs.errors);
          assertEquals(owner, snapshot().elements().get(INVENTORY).ownerId());
          assertNull(snapshot().nodes().get(inventory).parentId());
          assertEquals(140, canvas.scene().node(inventory).orElseThrow().bounds().center().x());
          assertEquals(115, canvas.scene().node(inventory).orElseThrow().bounds().center().y());
        });
  }

  @Test
  void packagesNestPackagesAndTheElementsDrawnInThem() throws Exception {
    var diagram = UUID.randomUUID();
    Edt.run(
        () -> {
          var canvas = panel.openDiagram(PACKAGE_DIAGRAM).canvas();
          var interfaces = Ids.of("shop:node:p/Interfaces");
          var domain = Ids.of("shop:node:p/Domain");
          // Domain (360,240 180×90) dropped onto Interfaces (360,40 180×90).
          drag(canvas, new Pt(450, 285), new Pt(450, 85));
          assertEquals(INTERFACES, snapshot().elements().get(DOMAIN).ownerId());
          assertEquals(interfaces, snapshot().nodes().get(domain).parentId());
          var before = canvas.scene().node(domain).orElseThrow().bounds();
          assertTrue(panel.diagramActions().move(List.of(interfaces), 0, 300));
          assertEquals(
              before.translate(0, 300), canvas.scene().node(domain).orElseThrow().bounds());

          // On a class diagram too: a package, a class drawn inside it, a package inside that.
          workspace.execute(
              "Create diagram",
              List.of(new CreateDiagram(diagram, MODEL, DiagramKind.CLASS_DIAGRAM, "Sketch")));
          var sketch = panel.openDiagram(diagram).canvas();
          var outer =
              draw(
                  sketch,
                  DiagramKind.CLASS_DIAGRAM,
                  ElementKind.PACKAGE,
                  new Pt(40, 40),
                  "Billing");
          assertTrue(panel.diagramActions().resize(outer, new Rect(40, 40, 400, 300)));
          var invoice =
              draw(sketch, DiagramKind.CLASS_DIAGRAM, ElementKind.CLASS, new Pt(60, 90), "Invoice");
          assertEquals(elementOf(outer), snapshot().elements().get(elementOf(invoice)).ownerId());
          assertEquals(outer, snapshot().nodes().get(invoice).parentId());
          var inner =
              draw(sketch, DiagramKind.CLASS_DIAGRAM, ElementKind.PACKAGE, new Pt(260, 90), "Tax");
          assertEquals(elementOf(outer), snapshot().elements().get(elementOf(inner)).ownerId());
          assertEquals(outer, snapshot().nodes().get(inner).parentId());
          assertEquals(List.of(), workspace.state().structuralDiagnostics());
        });
  }

  @Test
  void aPartsPortInsideAComponentProxiesTheComponentsPort() throws Exception {
    var diagram = UUID.randomUUID();
    Edt.run(
        () -> {
          workspace.execute(
              "Create diagram",
              List.of(
                  new CreateDiagram(
                      diagram, COMPONENTS, DiagramKind.COMPONENT_DIAGRAM, "Decomposition")));
          var canvas = panel.openDiagram(diagram).canvas();
          var actions = panel.diagramActions();
          dialogs.then("Gateway");
          var gateway = actions.createElement(diagram, ElementKind.COMPONENT, new Pt(100, 100));
          assertTrue(actions.resize(gateway, new Rect(100, 100, 500, 300)));
          dialogs.then("in");
          var outerPort = actions.createElement(diagram, ElementKind.PORT, new Pt(100, 200));
          dialogs.then("Router");
          var router = actions.createElement(diagram, ElementKind.COMPONENT, new Pt(250, 180));
          assertEquals(gateway, snapshot().nodes().get(router).parentId());
          // A port of the part, on the part's left side: in the part's frame, inside the Gateway.
          dialogs.then("routerIn");
          var innerPort = actions.createElement(diagram, ElementKind.PORT, new Pt(250, 200));
          assertNotNull(innerPort, dialogs.errors.toString());
          assertEquals(gateway, snapshot().nodes().get(innerPort).parentId());
          var scene = canvas.scene();
          assertEquals(Optional.of(router), scene.host(innerPort));
          assertEquals(Optional.of(gateway), scene.host(outerPort));
          // The delegation from the Gateway's port to the part's port.
          var delegation = actions.connect(diagram, DiagramTool.CONNECTOR, outerPort, innerPort);
          assertNotNull(delegation, dialogs.errors.toString());
          assertEquals(List.of(), workspace.state().diagnostics());

          // Everything moves with the Gateway; the part's port moves with the part.
          var before = canvas.scene();
          assertTrue(actions.move(List.of(gateway), 50, 20));
          for (var id : List.of(outerPort, router, innerPort))
            assertEquals(
                before.node(id).orElseThrow().bounds().translate(50, 20),
                canvas.scene().node(id).orElseThrow().bounds());
          before = canvas.scene();
          assertTrue(actions.move(List.of(router), 30, 0));
          assertEquals(
              before.node(innerPort).orElseThrow().bounds().translate(30, 0),
              canvas.scene().node(innerPort).orElseThrow().bounds());
          assertEquals(Optional.of(router), canvas.scene().host(innerPort));

          // Hidden and shown again, the part comes back with its port and the delegation.
          assertTrue(actions.removeFromDiagram(List.of(router)));
          assertTrue(canvas.scene().node(innerPort).isEmpty());
          var shown =
              actions.showContents(
                  diagram,
                  gateway,
                  actions.hiddenContents(canvas.scene(), gateway).stream()
                      .map(Element::id)
                      .toList());
          assertEquals(1, shown.size());
          assertEquals(1, canvas.scene().edges().size(), "the delegation is drawn again");
          assertEquals(List.of(), workspace.state().diagnostics());
        });
  }
}
