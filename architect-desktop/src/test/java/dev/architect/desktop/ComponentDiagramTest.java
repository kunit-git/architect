package dev.architect.desktop;

import static dev.architect.testkit.ShopModel.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.diagrams.*;
import dev.architect.model.*;
import dev.architect.testkit.Ids;
import java.nio.file.*;
import java.util.*;
import java.util.List;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/** Component diagrams in the desktop editor: ports, usages, connectors, derived interfaces. */
class ComponentDiagramTest {
  static final UUID S_SHOP = Ids.of("shop:node:s/Shop");
  static final UUID S_API = Ids.of("shop:node:s/api");
  static final UUID S_ORDERS = Ids.of("shop:node:s/OrderService");
  static final UUID S_PAYMENTS = Ids.of("shop:node:s/PaymentGateway");
  static final UUID S_INVENTORY = Ids.of("shop:node:s/Inventory");
  static final UUID C_PAYMENTS = Ids.of("shop:node:c/PaymentGateway");
  static final UUID C_IINVENTORY = Ids.of("shop:node:c/IInventory");

  @TempDir Path temp;
  Workspace workspace;
  ScriptedDialogs dialogs;
  ArchitectPanel panel;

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

  int undoDepth() {
    return workspace.session().history().size();
  }

  @Test
  void automaticallyAddedPortsBringTheirExistingConnectorsInOneUndoStep() throws Exception {
    Edt.run(
        () -> {
          // Both endpoints added together, and a new port connected to a port already shown.
          for (var together : List.of(true, false)) {
            var diagramId = UUID.randomUUID();
            workspace.execute(
                new dev.architect.commands.CreateDiagram(
                    diagramId, SHOP, DiagramKind.COMPONENT_DIAGRAM, "Ports " + together));
            var canvas = panel.openDiagram(diagramId).canvas();
            if (!together) canvas.dropElements(List.of(SHOP), new Pt(0, 0));
            var before = snapshot();
            var depth = undoDepth();
            canvas.dropElements(
                together ? List.of(SHOP, ORDER_SERVICE) : List.of(ORDER_SERVICE), new Pt(400, 0));
            var scene = canvas.scene();
            var api = scene.viewsOf(API_PORT).getFirst();
            var orders = scene.viewsOf(ORDERS_PORT).getFirst();
            assertEquals(Optional.of(scene.viewsOf(SHOP).getFirst()), scene.host(api));
            assertEquals(Optional.of(scene.viewsOf(ORDER_SERVICE).getFirst()), scene.host(orders));
            assertEquals(1, scene.viewsOf(DELEGATION).size());
            var edge = scene.edge(scene.viewsOf(DELEGATION).getFirst()).orElseThrow();
            assertEquals(api, edge.sourceId());
            assertEquals(orders, edge.targetId());
            assertEquals(depth + 1, undoDepth());
            var after = snapshot();
            panel.actions().undo();
            assertEquals(before.nodes(), snapshot().nodes());
            assertEquals(before.edges(), snapshot().edges());
            assertEquals(before.elements(), snapshot().elements());
            panel.actions().redo();
            assertEquals(after.nodes(), snapshot().nodes());
            assertEquals(after.edges(), snapshot().edges());
          }
        });
  }

  @Test
  void thePortToolAddsAPortOnTheClickedComponentsBoundary() throws Exception {
    Edt.run(
        () -> {
          var canvas = panel.openDiagram(STRUCTURE_DIAGRAM).canvas();
          assertTrue(
              DiagramTool.palette(DiagramKind.COMPONENT_DIAGRAM)
                  .containsAll(
                      List.of(DiagramTool.PORT, DiagramTool.USAGE, DiagramTool.CONNECTOR)));
          var depth = undoDepth();
          canvas.setTool(DiagramTool.PORT);
          dialogs.then("admin");
          // Inside PaymentGateway (460,80 180×100), near its right side.
          canvas.press(new Pt(630, 150), false);
          canvas.release(new Pt(630, 150));
          var portView = canvas.selection().getFirst();
          var port =
              (UmlPort)
                  snapshot()
                      .elements()
                      .get(canvas.scene().node(portView).orElseThrow().elementId());
          assertEquals("admin", port.name());
          assertEquals(PAYMENT_GATEWAY, port.ownerId(), "owned by the clicked component");
          assertEquals(Optional.of(S_PAYMENTS), canvas.scene().host(portView));
          assertEquals(
              new Rect(630, 140, 20, 20), canvas.scene().node(portView).orElseThrow().bounds());
          assertEquals(depth + 1, undoDepth(), "port and view are one undo step");

          // Outside every component the tool explains itself and changes nothing.
          var before = workspace.state();
          canvas.setTool(DiagramTool.PORT);
          canvas.press(new Pt(900, 900), false);
          canvas.release(new Pt(900, 900));
          assertTrue(dialogs.last().startsWith("error: Cannot create port"), dialogs.last());
          assertSame(before, workspace.state());

          // Keyboard: New port… on a selected component uses the next free slot.
          canvas.select(List.of(S_INVENTORY));
          dialogs.then("events");
          var item = find(panel.diagramMenu(canvas), "New port…");
          item.doClick();
          var keyboardPort = canvas.selection().getFirst();
          assertEquals(Optional.of(S_INVENTORY), canvas.scene().host(keyboardPort));
          assertEquals(
              460, canvas.scene().node(keyboardPort).orElseThrow().bounds().center().x(), 1e-9);
        });
  }

  @Test
  void portsSlideAlongTheBoundaryAndFollowTheirComponent() throws Exception {
    Edt.run(
        () -> {
          var canvas = panel.openDiagram(STRUCTURE_DIAGRAM).canvas();
          canvas.setSnapToGrid(false);
          var depth = undoDepth();
          // Drag the api port (center 40,140) into the Shop: it slides down the left side.
          canvas.press(new Pt(40, 140), false);
          canvas.drag(new Pt(100, 260), false);
          canvas.release(new Pt(100, 260));
          assertEquals(
              new Rect(30, 250, 20, 20), canvas.scene().node(S_API).orElseThrow().bounds());
          assertEquals(depth + 1, undoDepth());
          // Dragging the Shop by its title moves the attached port with it, in one step.
          canvas.select(List.of());
          canvas.press(new Pt(300, 60), false);
          canvas.drag(new Pt(320, 70), false);
          canvas.release(new Pt(320, 70));
          assertEquals(
              new Rect(50, 260, 20, 20), canvas.scene().node(S_API).orElseThrow().bounds());
          assertEquals(depth + 2, undoDepth());
          // Arrow keys slide a selected port too.
          canvas.select(List.of(S_API));
          canvas.nudge(0, 1, true);
          assertEquals(
              new Rect(50, 270, 20, 20), canvas.scene().node(S_API).orElseThrow().bounds());
          canvas.nudge(1, 0, true);
          assertEquals(
              new Rect(50, 270, 20, 20),
              canvas.scene().node(S_API).orElseThrow().bounds(),
              "stays on the boundary");
        });
  }

  @Test
  void connectorAndUsageToolsChooseTheirOwnerAndExplainScope() throws Exception {
    Edt.run(
        () -> {
          var canvas = panel.openDiagram(STRUCTURE_DIAGRAM).canvas();
          var actions = panel.diagramActions();
          var edge = actions.connect(STRUCTURE_DIAGRAM, DiagramTool.CONNECTOR, S_API, S_INVENTORY);
          assertNotNull(edge);
          var connector =
              (Connector) snapshot().elements().get(snapshot().edges().get(edge).elementId());
          assertEquals(
              SHOP, connector.ownerId(), "owned by the component whose ports and parts it joins");
          assertEquals(
              "Delegation (api — Inventory)", Labels.summary(workspace.state(), connector));
          // The Shop itself is not inside the Shop: explained, nothing changes.
          var before = workspace.state();
          assertNull(actions.connect(STRUCTURE_DIAGRAM, DiagramTool.CONNECTOR, S_SHOP, S_ORDERS));
          assertTrue(
              dialogs.last().contains("joins ports and parts inside one component"),
              dialogs.last());
          assertSame(before, workspace.state());

          var components = panel.openDiagram(COMPONENTS_DIAGRAM).canvas();
          var usageEdge =
              actions.connect(COMPONENTS_DIAGRAM, DiagramTool.USAGE, C_PAYMENTS, C_IINVENTORY);
          var usage =
              (Usage) snapshot().elements().get(snapshot().edges().get(usageEdge).elementId());
          assertEquals(PAYMENT_GATEWAY, usage.ownerId());
          assertEquals(I_INVENTORY, usage.supplierId());
          assertEquals(
              "«use»", components.scene().edge(usageEdge).orElseThrow().notation().label());
        });
  }

  @Test
  void addingAComponentAlsoShowsItsPortsOnItsBoundary() throws Exception {
    Edt.run(
        () -> {
          var canvas = panel.openDiagram(COMPONENTS_DIAGRAM).canvas();
          var depth = undoDepth();
          canvas.dropElements(List.of(SHOP), new Pt(700, 40));
          var scene = canvas.scene();
          var shopView = scene.viewsOf(SHOP).getFirst();
          var apiView = scene.viewsOf(API_PORT).getFirst();
          assertEquals(Optional.of(shopView), scene.host(apiView));
          assertEquals(depth + 1, undoDepth());
        });
  }

  @Test
  void theFormShowsDerivedInterfacesAndConnectorKinds() throws Exception {
    Edt.run(
        () -> {
          assertTrue(panel.treePanel().select(ORDER_SERVICE));
          assertEquals("IOrders", field(panel.properties(), "Provides").getText());
          assertEquals("IInventory, IPayments", field(panel.properties(), "Requires").getText());
          assertTrue(panel.treePanel().select(PAYMENT_ASSEMBLY));
          assertEquals("Assembly", field(panel.properties(), "Connector kind").getText());
          // Derived rows follow edits.
          assertTrue(panel.treePanel().select(ORDER_SERVICE));
          panel
              .actions()
              .execute(
                  "t",
                  "Delete",
                  List.of(
                      new dev.architect.commands.Delete(
                          Set.of(Ids.of("shop:usage:OrderService-IPayments")))));
          assertEquals("IInventory", field(panel.properties(), "Requires").getText());
        });
  }

  @Test
  void findUsagesListsWhoProvidesAndRequiresAnInterface() {
    var rows = UsagesPanel.usages(workspace.state(), I_ORDERS);
    var texts = rows.stream().map(c -> c.label() + " — " + c.detail()).toList();
    assertTrue(texts.contains("Component OrderService — provides it"), texts.toString());
    assertTrue(texts.contains("Port api : IOrders — provides it"), texts.toString());
    assertTrue(texts.contains("Component Shop — provides it"), "through its port: " + texts);
  }

  static javax.swing.JMenuItem find(javax.swing.JPopupMenu menu, String text) {
    for (var c : menu.getComponents())
      if (c instanceof javax.swing.JMenuItem item && item.getText().equals(text)) return item;
    throw new AssertionError("No menu item " + text);
  }

  static javax.swing.JTextField field(java.awt.Container root, String accessibleName) {
    for (var c : root.getComponents()) {
      if (c instanceof javax.swing.JTextField f
          && accessibleName.equals(f.getAccessibleContext().getAccessibleName())) return f;
      if (c instanceof java.awt.Container inner) {
        try {
          return field(inner, accessibleName);
        } catch (AssertionError ignored) {
          // Not in this branch.
        }
      }
    }
    throw new AssertionError("No field " + accessibleName);
  }
}
