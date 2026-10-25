package dev.architect.commands;

import static dev.architect.testkit.ShopModel.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.*;
import dev.architect.storage.*;
import dev.architect.testkit.*;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/** Usages, connectors, attached ports and duplication into a given ID (ADR 0006). */
class ComponentCommandsTest {
  static final UUID STRUCTURE_SHOP = Ids.of("shop:node:s/Shop");
  static final UUID STRUCTURE_API = Ids.of("shop:node:s/api");
  static final UUID STRUCTURE_ORDERS = Ids.of("shop:node:s/OrderService");
  static final UUID STRUCTURE_ORDERS_PORT = Ids.of("shop:node:s/orders");
  static final UUID PAYMENTS_EDGE = Ids.of("shop:edge:s/payments");

  @TempDir Path temp;
  ModelEditor editor;

  @BeforeEach
  void setUp() {
    editor = new ModelEditor(ShopModel.snapshot(), Ids.seeded(7), 100);
  }

  ModelSnapshot snapshot() {
    return editor.state().snapshot();
  }

  String rejection(Command... commands) {
    var before = editor.state();
    var e = assertThrows(CommandException.class, () -> editor.execute("test", List.of(commands)));
    assertSame(before, editor.state(), "a rejected transaction must not change the state");
    return e.code();
  }

  @Test
  void usagesAreOwnedByTheirClientAndTargetInterfaces() {
    var created =
        editor.execute(
            new CreateElement(
                null, ElementKind.USAGE, PAYMENT_GATEWAY, Map.of("supplierId", I_INVENTORY), null));
    var usage = (Usage) snapshot().elements().get(created.created().getFirst());
    assertEquals(PAYMENT_GATEWAY, usage.ownerId());
    assertEquals(I_INVENTORY, usage.supplierId());
    assertEquals(
        "MISSING_PROPERTY",
        rejection(new CreateElement(null, ElementKind.USAGE, INVENTORY, Map.of(), null)));
    assertEquals(
        "INVALID_REFERENCE_KIND",
        rejection(
            new CreateElement(
                null, ElementKind.USAGE, INVENTORY, Map.of("supplierId", ORDER), null)));
    assertEquals(
        "INVALID_OWNER_KIND",
        rejection(
            new CreateElement(
                null, ElementKind.USAGE, INTERFACES, Map.of("supplierId", I_ORDERS), null)));
    // Changing the source of a usage moves it to the new client.
    editor.execute(new ChangeEnd(usage.id(), ChangeEnd.End.SOURCE, INVENTORY));
    assertEquals(INVENTORY, snapshot().elements().get(usage.id()).ownerId());
  }

  @Test
  void connectorsMustStayInsideTheirComponent() {
    var created =
        editor.execute(
            new CreateElement(
                null,
                ElementKind.CONNECTOR,
                API_PORT,
                Map.of("targetId", INVENTORY, "name", "audit"),
                null));
    var connector = (Connector) snapshot().elements().get(created.created().getFirst());
    assertEquals("audit", connector.name());
    // Out of scope: a component outside the Shop.
    var outside =
        editor
            .execute(CreateElement.named(ElementKind.COMPONENT, COMPONENTS, "Outside"))
            .created()
            .getFirst();
    assertEquals(
        "CONNECTOR_END_OUT_OF_SCOPE",
        rejection(
            new CreateElement(
                null, ElementKind.CONNECTOR, ORDER_SERVICE, Map.of("targetId", outside), null)));
    assertEquals(
        "INVALID_CONNECTOR",
        rejection(
            new CreateElement(
                null, ElementKind.CONNECTOR, INVENTORY, Map.of("targetId", INVENTORY), null)));
    // Moving a connected part out of the component is refused while the connector exists.
    assertEquals("CONNECTOR_END_OUT_OF_SCOPE", rejection(new Move(INVENTORY, COMPONENTS, null)));
    // Retargeting checks the scope too.
    assertEquals(
        "CONNECTOR_END_OUT_OF_SCOPE",
        rejection(new ChangeEnd(connector.id(), ChangeEnd.End.TARGET, outside)));
    editor.execute(new ChangeEnd(connector.id(), ChangeEnd.End.TARGET, PAYMENT_GATEWAY));
    assertEquals(
        PAYMENT_GATEWAY, ((Connector) snapshot().elements().get(connector.id())).targetId());
  }

  @Test
  void deletingAPortOrPartDeletesItsConnectorsAndTheirEdges() {
    var impact = editor.previewDelete(List.of(ORDERS_PORT));
    assertTrue(impact.elements().contains(DELEGATION));
    editor.execute(new Delete(Set.of(ORDERS_PORT)));
    assertFalse(snapshot().elements().containsKey(DELEGATION));
    assertTrue(
        snapshot().edges().values().stream().noneMatch(e -> e.elementId().equals(DELEGATION)));
    editor.execute(new Delete(Set.of(PAYMENT_GATEWAY)));
    assertFalse(snapshot().elements().containsKey(PAYMENT_ASSEMBLY));
    assertEquals(List.of(), editor.state().structuralDiagnostics());
  }

  @Test
  void duplicatingAComponentRemapsItsInternalConnectors() {
    var copyId = UUID.randomUUID();
    var result = editor.execute(new Duplicate(SHOP, COMPONENTS, copyId));
    assertEquals(List.of(copyId), result.created());
    var copy = snapshot().elements().get(copyId);
    assertEquals("Shop copy", copy.label());
    var copiedConnectors =
        snapshot().elements().values().stream()
            .filter(e -> e instanceof Connector && ModelSearch.isWithin(snapshot(), e.id(), copyId))
            .map(Connector.class::cast)
            .toList();
    assertEquals(3, copiedConnectors.size());
    for (var c : copiedConnectors)
      for (var end : List.of(c.ownerId(), c.targetId()))
        assertTrue(
            ModelSearch.isWithin(snapshot(), end, copyId), "copied connectors join the copies");
    assertEquals(List.of(), editor.state().structuralDiagnostics());
    assertEquals("DUPLICATE_ID", rejection(new Duplicate(SHOP, COMPONENTS, copyId)));
  }

  @Test
  void movingAComponentMovesItsAttachedPortsInOneStep() {
    var api = snapshot().nodes().get(STRUCTURE_API).bounds();
    var ordersPort = snapshot().nodes().get(STRUCTURE_ORDERS_PORT).bounds();
    editor.execute(MoveViews.of(List.of(STRUCTURE_SHOP), 10, 20));
    assertEquals(
        api.translate(Geometry.of("10"), Geometry.of("20")),
        snapshot().nodes().get(STRUCTURE_API).bounds());
    assertEquals(
        ordersPort,
        snapshot().nodes().get(STRUCTURE_ORDERS_PORT).bounds(),
        "only ports of the moved shape move");
    editor.execute(MoveViews.of(List.of(STRUCTURE_ORDERS), -10, 0));
    assertEquals(
        ordersPort.translate(Geometry.of("-10"), Geometry.of("0")),
        snapshot().nodes().get(STRUCTURE_ORDERS_PORT).bounds());
    editor.undo();
    editor.undo();
    assertEquals(api, snapshot().nodes().get(STRUCTURE_API).bounds());
  }

  @Test
  void removingAComponentViewRemovesItsPortViewsAndTheirEdges() {
    var portEdges =
        snapshot().edges().values().stream()
            .filter(e -> List.of(e.sourceId(), e.targetId()).contains(STRUCTURE_API))
            .map(DiagramEdge::id)
            .toList();
    assertFalse(portEdges.isEmpty());
    var impact = editor.previewDelete(List.of(STRUCTURE_SHOP));
    assertTrue(impact.views().contains(STRUCTURE_API));
    assertTrue(impact.views().containsAll(portEdges));
    assertEquals(Set.of(), impact.elements(), "removing a view keeps the model elements");
    editor.execute(new Delete(Set.of(STRUCTURE_SHOP)));
    assertFalse(snapshot().nodes().containsKey(STRUCTURE_API));
    portEdges.forEach(id -> assertFalse(snapshot().edges().containsKey(id)));
    assertTrue(snapshot().elements().containsKey(API_PORT));
    assertTrue(
        snapshot().nodes().containsKey(STRUCTURE_ORDERS_PORT), "other components keep their ports");
    editor.undo();
    assertTrue(snapshot().nodes().containsKey(STRUCTURE_API));
  }

  @Test
  void resizingAComponentKeepsItsPortsOnTheSameSide() {
    // The api port sits on the Shop's left side at 100 of 340 (y 130..150, center 140).
    editor.execute(new SetBounds(STRUCTURE_SHOP, Bounds.of(0, 40, 700, 680)));
    var api = snapshot().nodes().get(STRUCTURE_API).bounds();
    assertEquals(Bounds.of(-10, 230, 20, 20), api, "same side, same relative position");
    editor.undo();
    assertEquals(Bounds.of(30, 130, 20, 20), snapshot().nodes().get(STRUCTURE_API).bounds());
  }

  @Test
  void aDefaultSizedPortIsPlacedOnItsComponentsBoundary() {
    var port =
        editor
            .execute(CreateElement.named(ElementKind.PORT, PAYMENT_GATEWAY, "admin"))
            .created()
            .getFirst();
    // PaymentGateway is drawn at 460,80 180×100 on the structure diagram; ask near its right side.
    var node =
        editor
            .execute(AddNode.defaultSize(null, STRUCTURE_DIAGRAM, port, Point.of(650, 120)))
            .created()
            .getFirst();
    assertEquals(Bounds.of(630, 110, 20, 20), snapshot().nodes().get(node).bounds());
    // Without a view of its component the port stays where it was asked to be.
    var elsewhere =
        editor
            .execute(AddNode.defaultSize(null, DOMAIN_DIAGRAM, port, Point.of(5, 5)))
            .created()
            .getFirst();
    assertEquals(Bounds.of(5, 5, 20, 20), snapshot().nodes().get(elsewhere).bounds());
  }

  @Test
  void aConnectorSavesAsOneFile() throws Exception {
    var dir = temp.resolve("shop");
    try (var store = ModelStore.create(dir, MODEL, "Shop")) {
      store.save(ShopModel.snapshot());
    }
    try (var session = ModelSession.open(dir, Ids.seeded(3), 100)) {
      var before = DirectoryContents.read(dir);
      session.execute(
          new CreateElement(
              null, ElementKind.CONNECTOR, API_PORT, Map.of("targetId", INVENTORY), null));
      session.save();
      var changed = DirectoryContents.changedPaths(before, DirectoryContents.read(dir));
      assertEquals(1, changed.size(), changed.toString());
    }
  }
}
