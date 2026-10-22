package dev.architect.diagrams;

import static dev.architect.testkit.ShopModel.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.diagrams.EdgeNotation.Decoration;
import dev.architect.model.*;
import dev.architect.testkit.*;
import java.util.*;
import org.junit.jupiter.api.Test;

/** Component diagram notation, port glyphs and port attachment (ADR 0006). */
class ComponentNotationTest {
  static final UUID S_SHOP = Ids.of("shop:node:s/Shop");
  static final UUID S_API = Ids.of("shop:node:s/api");
  static final UUID S_ORDERS = Ids.of("shop:node:s/OrderService");
  static final UUID S_ORDERS_PORT = Ids.of("shop:node:s/orders");

  final ModelSnapshot snapshot = ShopModel.snapshot();
  final ModelIndex index = ModelIndex.of(snapshot);

  @Test
  void componentsListTheirOwnProvidedAndRequiredInterfaces() {
    var content = Notation.node(snapshot, index, snapshot.elements().get(ORDER_SERVICE));
    assertEquals(List.of("«component»"), content.keywords());
    assertEquals(
        List.of(
            List.of("«provided interfaces»", "IOrders"),
            List.of("«required interfaces»", "IInventory", "IPayments")),
        content.compartments().stream()
            .map(c -> c.stream().map(NodeContent.Line::text).toList())
            .toList());
    var shop = Notation.node(snapshot, index, snapshot.elements().get(SHOP));
    assertEquals(List.of(), shop.compartments(), "port interfaces are drawn on the ports");
    // The default size makes room for the compartments.
    assertTrue(Notation.defaultSize(content).height() >= 140);
  }

  @Test
  void portsShowTheirDerivedInterfaces() {
    var api = Notation.node(snapshot, index, snapshot.elements().get(API_PORT));
    assertEquals("api : IOrders", api.name());
    assertEquals(List.of(new NodeContent.PortInterface("IOrders", true)), api.interfaces());
  }

  @Test
  void usagesAndConnectorsHaveTheirOwnNotation() {
    var lookup = Notation.lookup(snapshot, index);
    var usage =
        Notation.edge(
            lookup, snapshot.elements().get(Ids.of("shop:usage:OrderService-IPayments")), false);
    assertTrue(usage.dashed());
    assertEquals(Decoration.OPEN_ARROW, usage.target());
    assertEquals("«use»", usage.label());

    var delegation = Notation.edge(lookup, snapshot.elements().get(DELEGATION), false);
    assertFalse(delegation.dashed());
    assertEquals(Decoration.NONE, delegation.source());
    assertEquals(Decoration.OPEN_ARROW, delegation.target(), "the arrow points at the inner end");
    assertEquals("«delegate»", delegation.label());
    assertEquals(
        Decoration.OPEN_ARROW,
        Notation.edge(lookup, snapshot.elements().get(DELEGATION), true).source());

    var assembly = Notation.edge(lookup, snapshot.elements().get(PAYMENT_ASSEMBLY), false);
    assertEquals(EdgeNotation.Middle.SOCKET_AT_SOURCE, assembly.middle(), "OrderService requires");
    assertEquals("payments", assembly.label());
    assertEquals(
        EdgeNotation.Middle.SOCKET_AT_TARGET,
        Notation.edge(lookup, snapshot.elements().get(PAYMENT_ASSEMBLY), true).middle());
    // Without model access a connector is a plain line.
    assertEquals(
        EdgeNotation.Middle.NONE,
        Notation.edge(snapshot.elements().get(PAYMENT_ASSEMBLY), false).middle());
  }

  @Test
  void portsAttachToTheirComponentsBoundary() {
    var scene = DiagramScene.of(snapshot, index, STRUCTURE_DIAGRAM);
    assertEquals(Optional.of(S_SHOP), scene.host(S_API));
    assertEquals(Optional.of(S_ORDERS), scene.host(S_ORDERS_PORT));
    assertEquals(List.of(S_API), scene.attachedPorts(S_SHOP));
    assertEquals(List.of(S_SHOP), scene.hostCandidates(S_API));
    // Moving the shop moves its port in the preview; resizing keeps it on the left side.
    var moved = scene.translated(List.of(S_SHOP), 10, 0);
    assertEquals(40, moved.node(S_API).orElseThrow().bounds().x(), 1e-9);
    assertEquals(Set.of(S_SHOP, S_API), scene.withAttachedPorts(List.of(S_SHOP)));
    var resized = scene.withNodeBounds(S_SHOP, new Rect(0, 40, 640, 340));
    assertEquals(-10, resized.node(S_API).orElseThrow().bounds().x(), 1e-9);
    // A port pulled off the boundary is no longer attached.
    var detached = scene.translated(List.of(S_API), -50, 0);
    assertEquals(Optional.empty(), detached.host(S_API));
  }

  @Test
  void glyphsDrawTheComponentIconBallsSocketsAndBallAndSocket() {
    var scene = DiagramScene.of(snapshot, index, STRUCTURE_DIAGRAM);
    var icon = scene.glyphs(S_SHOP);
    assertEquals(3, icon.size());
    assertTrue(icon.stream().allMatch(g -> g instanceof Glyph.Box));
    // The api port provides IOrders: a stem and a ball pointing left, away from the shop.
    var api = scene.glyphs(S_API);
    var ball =
        api.stream()
            .filter(g -> g instanceof Glyph.Circle)
            .map(Glyph.Circle.class::cast)
            .findFirst()
            .orElseThrow();
    assertTrue(ball.center().x() < 30, "outward of the left side: " + ball);
    assertTrue(
        api.stream()
            .anyMatch(
                g ->
                    g instanceof Glyph.Text t
                        && t.text().equals("IOrders")
                        && t.anchor() == NodeLayout.Anchor.END));
    // The payments assembly has a ball-and-socket at its middle.
    var assembly =
        scene.edges().stream()
            .filter(e -> e.elementId().equals(PAYMENT_ASSEMBLY))
            .findFirst()
            .orElseThrow();
    var symbols = scene.glyphs(assembly.id());
    assertEquals(2, symbols.size());
    assertInstanceOf(Glyph.Polyline.class, symbols.get(0));
    assertInstanceOf(Glyph.Circle.class, symbols.get(1));
    // The extent includes the glyphs left of the shop.
    assertTrue(scene.extent().x() < ball.center().x() - Symbols.BALL + 0.001);
  }

  @Test
  void svgExportDrawsGlyphs() {
    var svg = SvgExport.write(DiagramScene.of(snapshot, index, STRUCTURE_DIAGRAM));
    assertTrue(svg.contains("<circle "), svg);
    assertTrue(svg.contains("text-anchor=\"end\">IOrders</text>"), svg);
    assertTrue(svg.contains("«delegate»"));
    assertEquals(
        svg, SvgExport.write(DiagramScene.of(snapshot, index, STRUCTURE_DIAGRAM)), "deterministic");
  }

  @Test
  void portGeometryHelpers() {
    var host = new Rect(0, 0, 100, 60);
    assertTrue(Ports.isAttached(host, new Rect(-10, 20, 20, 20)));
    assertFalse(Ports.isAttached(host, new Rect(-15, 20, 20, 20)));
    assertFalse(Ports.isAttached(host, new Rect(40, 20, 20, 20)), "inside is not on the boundary");
    assertEquals(Ports.Side.BOTTOM, Ports.side(host, new Pt(50, 58)));
    assertEquals(new Pt(100, 30), Ports.nearest(host, new Pt(130, 30)));
    assertEquals(
        new Rect(40, -10, 20, 20), Ports.attach(host, new Rect(0, 0, 20, 20), new Pt(50, -40)));
    assertEquals(new Pt(0, 30), Ports.slot(host, 0));
    assertEquals(new Pt(100, 30), Ports.slot(host, 1), "a full left side continues on the right");
    var reattached = Ports.reattach(host, new Rect(0, 0, 200, 120), new Rect(90, 20, 20, 20));
    assertEquals(new Rect(190, 50, 20, 20), reattached);
  }
}
