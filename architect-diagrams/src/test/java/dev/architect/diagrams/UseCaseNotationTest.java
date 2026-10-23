package dev.architect.diagrams;

import static dev.architect.testkit.ShopModel.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.diagrams.EdgeNotation.Decoration;
import dev.architect.model.*;
import dev.architect.testkit.*;
import java.util.*;
import org.junit.jupiter.api.Test;

/** Use case diagram notation: actors, use case ellipses, include and extend (ADR 0008). */
class UseCaseNotationTest {
  static final UUID U_CUSTOMER = Ids.of("shop:node:u/Customer");
  static final UUID U_PLACE = Ids.of("shop:node:u/PlaceOrder");
  static final UUID U_PAY = Ids.of("shop:node:u/Pay");
  static final UUID U_ORDERS_EDGE = Ids.of("shop:edge:u/orders");
  static final UUID U_INCLUDE_EDGE = Ids.of("shop:edge:u/include");

  final ModelSnapshot snapshot = ShopModel.snapshot();
  final ModelIndex index = ModelIndex.of(snapshot);

  NodeContent content(UUID id) {
    return Notation.node(snapshot, index, snapshot.elements().get(id));
  }

  @Test
  void actorsAreStickFiguresNamedBelow() {
    var customer = content(CUSTOMER);
    assertEquals(NodeContent.Shape.ACTOR, customer.shape());
    assertEquals("Customer", customer.name());
    assertEquals(new Rect(0, 0, 80, 90), Notation.defaultSize(customer));
    assertEquals(
        new Rect(0, 0, Notation.ACTOR_WIDTH, 90),
        Notation.defaultSize(
            new NodeContent(NodeContent.Shape.ACTOR, List.of(), "Al", false, List.of())),
        "short names keep the minimum width");

    var scene = DiagramScene.of(snapshot, index, USE_CASE_DIAGRAM);
    var node = scene.node(U_CUSTOMER).orElseThrow();
    var layout = scene.layout(node);
    assertEquals(1, layout.texts().size());
    assertEquals(node.bounds().maxY() - 4, layout.texts().getFirst().baseline(), 1e-9);
    var glyphs = scene.glyphs(U_CUSTOMER);
    assertEquals(1, glyphs.stream().filter(g -> g instanceof Glyph.Circle).count(), "a head");
    assertEquals(3, glyphs.stream().filter(g -> g instanceof Glyph.Polyline).count());
    for (var glyph : glyphs)
      assertTrue(node.bounds().grow(0.001).contains(Glyph.extent(glyph)), "inside its bounds");
  }

  @Test
  void useCasesAreEllipsesWithAnExtensionPointsCompartment() {
    var place = content(PLACE_ORDER);
    assertEquals(NodeContent.Shape.USE_CASE, place.shape());
    assertEquals(
        List.of(List.of("extension points", "payment")),
        place.compartments().stream()
            .map(c -> c.stream().map(NodeContent.Line::text).toList())
            .toList());
    assertEquals(List.of(), content(PAY).compartments());
    // The ellipse is √2 larger than its text so the text fits its inscribed rectangle.
    assertEquals(new Rect(0, 0, 180, 90), Notation.defaultSize(place));
    assertEquals(new Rect(0, 0, 120, 50), Notation.defaultSize(content(PAY)));

    var bounds = new Rect(0, 0, 180, 90);
    var layout = NodeLayout.of(bounds, place);
    assertEquals(
        List.of("Place order", "extension points", "payment"),
        layout.texts().stream().map(NodeLayout.Text::text).toList());
    assertTrue(
        layout.texts().stream()
            .allMatch(t -> t.anchor() == NodeLayout.Anchor.MIDDLE && t.x() == 90));
    assertEquals(1, layout.separators().size());
    // The separator is a chord of the ellipse, not the full width of the bounds.
    var span =
        NodeLayout.separatorSpan(
            bounds, NodeContent.Shape.USE_CASE, layout.separators().getFirst());
    assertTrue(span[0] > 0 && span[1] < 180 && Math.abs(span[0] + span[1] - 180) < 1e-9);
    assertArrayEquals(
        new double[] {0, 180},
        NodeLayout.separatorSpan(bounds, NodeContent.Shape.CLASSIFIER, 40),
        1e-9);
  }

  @Test
  void includeAndExtendAreDashedArrowsWithKeywords() {
    var lookup = Notation.lookup(snapshot, index);
    var include = Notation.edge(lookup, snapshot.elements().get(PAY_INCLUDE), false);
    assertTrue(include.dashed());
    assertEquals(Decoration.NONE, include.source());
    assertEquals(Decoration.OPEN_ARROW, include.target(), "the arrow points at the addition");
    assertEquals("«include»", include.label());

    var extend = Notation.edge(lookup, snapshot.elements().get(VOUCHER_EXTEND), false);
    assertTrue(extend.dashed());
    assertEquals(Decoration.OPEN_ARROW, extend.target(), "the arrow points at the extended case");
    assertEquals("«extend» (payment) [voucher code entered]", extend.label());
    assertEquals(
        "«extend» [voucher code entered]",
        Notation.edge(snapshot.elements().get(VOUCHER_EXTEND), false).label(),
        "without a model the extension point is not named");
    var bare =
        new Extend(UUID.randomUUID(), BROWSE, PAY, null, "first\nsecond", "", Extensions.NONE);
    assertEquals("«extend» [first…]", Notation.edge(lookup, bare, false).label());
  }

  @Test
  void edgesEndOnTheUseCaseEllipse() {
    var scene = DiagramScene.of(snapshot, index, USE_CASE_DIAGRAM);
    var include = scene.edge(U_INCLUDE_EDGE).orElseThrow();
    for (var end :
        List.of(
            Map.entry(include.path().getFirst(), scene.node(U_PLACE).orElseThrow().bounds()),
            Map.entry(include.path().getLast(), scene.node(U_PAY).orElseThrow().bounds()))) {
      var r = end.getValue();
      double dx = (end.getKey().x() - r.center().x()) / (r.width() / 2);
      double dy = (end.getKey().y() - r.center().y()) / (r.height() / 2);
      assertEquals(1, dx * dx + dy * dy, 1e-6, "on the ellipse");
    }
    // An actor's association ends on its bounds (the figure has no outline to reach).
    var orders = scene.edge(U_ORDERS_EDGE).orElseThrow();
    var actor = scene.node(U_CUSTOMER).orElseThrow().bounds();
    assertEquals(actor.maxX(), orders.path().getFirst().x(), 1e-9);
  }

  @Test
  void selfLoopsEndOnTheUseCaseEllipseWithAutomaticOrManualRoutes() {
    var relationshipId = Ids.of("usecase:self-dependency");
    var edgeId = Ids.of("usecase:self-edge");
    for (var bends :
        List.<List<Point>>of(
            List.of(), List.of(Point.of(530, 250), Point.of(620, 250), Point.of(620, 305)))) {
      var model =
          snapshot
              .edit()
              .put(new Dependency(relationshipId, REQUIREMENTS, "", PAY, PAY, "", Extensions.NONE))
              .put(
                  new DiagramEdge(
                      edgeId,
                      USE_CASE_DIAGRAM,
                      relationshipId,
                      U_PAY,
                      U_PAY,
                      bends,
                      Style.DEFAULT,
                      Extensions.NONE))
              .build();
      var scene = DiagramScene.of(model, USE_CASE_DIAGRAM);
      var edge = scene.edge(edgeId).orElseThrow();
      var bounds = scene.node(U_PAY).orElseThrow().bounds();
      var path = edge.path();
      assertTrue(path.size() > 2, "a loop has an exterior route");
      for (var end : List.of(path.getFirst(), path.getLast())) {
        double dx = (end.x() - bounds.center().x()) / (bounds.width() / 2);
        double dy = (end.y() - bounds.center().y()) / (bounds.height() / 2);
        assertEquals(1, dx * dx + dy * dy, 1e-6, "loop endpoint lies on the ellipse");
      }
      if (!bends.isEmpty())
        assertEquals(
            bends.stream().map(Pt::of).toList(),
            path.subList(1, path.size() - 1),
            "manual bends stay unchanged");
    }
  }

  @Test
  void ontoEllipseKeepsPointsItCannotImprove() {
    var r = new Rect(0, 0, 100, 50);
    var end = new Pt(100, 25);
    assertEquals(new Pt(100, 25), Routing.ontoEllipse(r, new Pt(200, 25), end));
    var corner = new Pt(100, 0);
    var onEllipse = Routing.ontoEllipse(r, new Pt(200, -100), corner);
    double dx = (onEllipse.x() - 50) / 50, dy = (onEllipse.y() - 25) / 25;
    assertEquals(1, dx * dx + dy * dy, 1e-9);
    // From inside the ellipse, or along a line that misses it, the point stays.
    assertEquals(corner, Routing.ontoEllipse(r, new Pt(50, 25), corner));
    assertEquals(new Pt(100, -10), Routing.ontoEllipse(r, new Pt(200, -10), new Pt(100, -10)));
  }

  @Test
  void theSvgExportDrawsEllipsesAndStickFiguresWithoutOutlines() {
    var svg = SvgExport.write(DiagramScene.of(snapshot, index, USE_CASE_DIAGRAM));
    assertEquals(4, count(svg, "<ellipse "), "one per use case");
    assertTrue(svg.contains("«include»"));
    assertTrue(svg.contains("«extend» (payment) [voucher code entered]"));
    var customer = svg.substring(svg.indexOf("<g id=\"" + U_CUSTOMER + "\">"));
    customer = customer.substring(0, customer.indexOf("</g>"));
    assertEquals(0, count(customer, "\n    <rect "), "no outline for an actor");
    assertEquals(1, count(customer, "<circle "));
    assertEquals(3, count(customer, "<polyline "));
    assertFalse(customer.contains("clip-path=\"url"), "the name may be wider than the figure");
    assertEquals(svg, SvgExport.write(DiagramScene.of(snapshot, index, USE_CASE_DIAGRAM)));
  }

  private static int count(String text, String part) {
    int n = 0;
    for (int i = text.indexOf(part); i >= 0; i = text.indexOf(part, i + 1)) n++;
    return n;
  }
}
