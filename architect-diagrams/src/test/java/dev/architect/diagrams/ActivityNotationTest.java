package dev.architect.diagrams;

import static dev.architect.testkit.ShopModel.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.diagrams.EdgeNotation.Decoration;
import dev.architect.diagrams.NodeContent.Shape;
import dev.architect.model.*;
import dev.architect.testkit.*;
import java.util.*;
import org.junit.jupiter.api.Test;

/** Activity diagram notation (ADR 0008 §9). */
class ActivityNotationTest {
  final ModelSnapshot snapshot = ShopModel.snapshot();
  final ModelIndex index = ModelIndex.of(snapshot);

  NodeContent content(UUID id) {
    return Notation.node(snapshot, index, snapshot.elements().get(id));
  }

  @Test
  void eachActivityKindHasItsShape() {
    assertEquals(Shape.ACTIVITY, content(PLACE_ORDER_ACTIVITY).shape());
    var lane =
        Notation.node(snapshot, index, snapshot.elements().get(SHOP), DiagramKind.ACTIVITY_DIAGRAM);
    assertEquals(Shape.PARTITION, lane.shape());
    assertEquals(Shape.ACTION, content(CHECK_OUT).shape());
    assertEquals(Shape.ACTION, content(PAY_CALL).shape());
    assertEquals(Shape.INITIAL, content(START).shape());
    assertEquals(Shape.ACTIVITY_FINAL, content(DONE).shape());
    assertEquals(Shape.DIAMOND, content(VOUCHER_DECISION).shape());
    assertEquals(Shape.DIAMOND, content(VOUCHER_MERGE).shape());
    assertEquals(Shape.BAR, content(FULFIL_FORK).shape());
    assertEquals(Shape.BAR, content(FULFIL_JOIN).shape());
    // An unnamed control node shows no name; an object node shows its type and kind keyword.
    assertEquals("", content(VOUCHER_DECISION).name());
    var order = content(ORDER_OBJECT);
    assertEquals(Shape.CLASSIFIER, order.shape());
    assertEquals(List.of("«centralBuffer»"), order.keywords());
    assertEquals("order : Order", order.name());
    var store =
        new ObjectNode(
            UUID.randomUUID(),
            ElementKind.DATA_STORE_NODE,
            PLACE_ORDER_ACTIVITY,
            "orders",
            null,
            null,
            null,
            "",
            Extensions.NONE);
    assertEquals(List.of("«datastore»"), Notation.node(snapshot, index, store).keywords());

    // Default sizes: control nodes are small, a bar is long and thin, actions fit their name.
    assertEquals(new Rect(0, 0, 20, 20), Notation.defaultSize(content(START)));
    assertEquals(new Rect(0, 0, 30, 30), Notation.defaultSize(content(VOUCHER_DECISION)));
    assertEquals(new Rect(0, 0, 80, 10), Notation.defaultSize(content(FULFIL_FORK)));
    var action = Notation.defaultSize(content(CHECK_OUT));
    assertTrue(action.width() >= Notation.MIN_ACTION_WIDTH);
    assertTrue(action.height() >= Notation.MIN_ACTION_HEIGHT);
  }

  @Test
  void onActivityDiagramsObjectsClassesComponentsAndActorsAreLanes() {
    var kind = DiagramKind.ACTIVITY_DIAGRAM;
    var shop = Notation.node(snapshot, index, snapshot.elements().get(SHOP), kind);
    assertEquals(Shape.PARTITION, shop.shape());
    assertEquals(List.of("«component»"), shop.keywords());
    assertEquals("Shop", shop.name());
    var customer = Notation.node(snapshot, index, snapshot.elements().get(CUSTOMER), kind);
    assertEquals(Shape.PARTITION, customer.shape());
    assertEquals("Customer", customer.name());
    var order = Notation.node(snapshot, index, snapshot.elements().get(ORDER), kind);
    assertEquals(Shape.PARTITION, order.shape());
    assertEquals(List.of(), order.compartments(), "a lane shows no members");
    var object = Notation.node(snapshot, index, snapshot.elements().get(ORDER_42), kind);
    assertEquals("order42 : Order", object.name());
    // Elsewhere they keep their own notation, and a lane is as wide as a partition was.
    assertEquals(Shape.CLASSIFIER, content(SHOP).shape());
    assertEquals(Shape.OBJECT, content(ORDER_42).shape());
    assertEquals(300, Notation.defaultSize(shop).height());
  }

  @Test
  void flowsAreSolidArrowsLabelledWithTheirGuard() {
    var lookup = Notation.lookup(snapshot, index);
    var guarded =
        Notation.edge(lookup, snapshot.elements().get(Ids.of("shop:flow:decision-voucher")), false);
    assertFalse(guarded.dashed());
    assertEquals(Decoration.NONE, guarded.source());
    assertEquals(Decoration.OPEN_ARROW, guarded.target());
    assertEquals("[voucher entered]", guarded.label());
    var named =
        new ActivityEdge(
            UUID.randomUUID(),
            ElementKind.OBJECT_FLOW,
            CONFIRM_ORDER,
            "receipt",
            ORDER_OBJECT,
            "paid\nand shipped",
            "",
            Extensions.NONE);
    assertEquals("receipt [paid…]", Notation.edge(lookup, named, false).label());
  }

  @Test
  void controlNodesAreGlyphsAndFlowsEndOnTheirOutlines() {
    var scene = DiagramScene.of(snapshot, index, ACTIVITY_DIAGRAM);
    assertEquals(15, scene.nodes().size());
    assertEquals(14, scene.edges().size());
    var start = node(scene, START);
    assertEquals(List.of(Glyph.Disc.class), classes(scene.glyphs(start.id())));
    var done = node(scene, DONE);
    assertEquals(List.of(Glyph.Circle.class, Glyph.Disc.class), classes(scene.glyphs(done.id())));
    var decision = node(scene, VOUCHER_DECISION);
    assertEquals(List.of(Glyph.Polygon.class), classes(scene.glyphs(decision.id())));
    var fork = node(scene, FULFIL_FORK);
    assertEquals(List.of(Glyph.Bar.class), classes(scene.glyphs(fork.id())));
    var call = node(scene, PAY_CALL);
    assertTrue(
        scene.glyphs(call.id()).stream().allMatch(Glyph.Polyline.class::isInstance)
            && !scene.glyphs(call.id()).isEmpty(),
        "a call behavior action shows the rake");

    // The flow from the initial node starts on its circle; the flow into the decision ends on the
    // diamond's top corner, straight below the action above it.
    var fromStart = edge(scene, "start-fill");
    var first = fromStart.path().getFirst();
    var center = start.bounds().center();
    assertEquals(10, Math.hypot(first.x() - center.x(), first.y() - center.y()), 0.01);
    var intoDecision = edge(scene, "checkout-decision").path().getLast();
    assertEquals(120, intoDecision.x(), 0.01);
    assertEquals(260, intoDecision.y(), 0.01);
    // Flows into the fork end on its bar.
    var intoFork = edge(scene, "merge-fork").path().getLast();
    assertTrue(Symbols.bar(fork.bounds()).grow(0.01).contains(intoFork), intoFork.toString());

    var svg = SvgExport.write(scene);
    assertTrue(svg.contains(" rx=\"10\""), "actions are rounded");
    assertTrue(svg.contains("«centralBuffer»"));
    assertTrue(svg.contains("[voucher entered]"));
    assertEquals(svg, SvgExport.write(DiagramScene.of(snapshot, index, ACTIVITY_DIAGRAM)));
  }

  @Test
  void parallelFlowsStayAttachedToHorizontalAndVerticalBars() {
    var original = DiagramScene.of(snapshot, index, ACTIVITY_DIAGRAM);
    var fork = node(original, FULFIL_FORK);
    var join = node(original, FULFIL_JOIN);
    for (boolean vertical : List.of(false, true)) {
      for (int count : List.of(2, 3)) {
        var builder = snapshot.edit();
        builder.put(
            snapshot
                .nodes()
                .get(fork.id())
                .withBounds(vertical ? Bounds.of(0, 0, 40, 80) : Bounds.of(0, 0, 80, 40)));
        builder.put(
            snapshot
                .nodes()
                .get(join.id())
                .withBounds(vertical ? Bounds.of(0, 200, 40, 80) : Bounds.of(200, 0, 80, 40)));
        var views = new ArrayList<UUID>();
        for (int i = 0; i < count; i++) {
          var flow = Ids.of("parallel-flow:" + i);
          var view = Ids.of("parallel-flow-view:" + i);
          views.add(view);
          builder.put(
              new ActivityEdge(
                  flow,
                  ElementKind.CONTROL_FLOW,
                  FULFIL_FORK,
                  "",
                  FULFIL_JOIN,
                  "",
                  "",
                  Extensions.NONE));
          builder.put(
              new DiagramEdge(
                  view,
                  ACTIVITY_DIAGRAM,
                  flow,
                  fork.id(),
                  join.id(),
                  List.of(),
                  Style.DEFAULT,
                  Extensions.NONE));
        }
        var model = builder.build();
        var scene = DiagramScene.of(model, ACTIVITY_DIAGRAM);
        var paths = new HashSet<List<Pt>>();
        for (var view : views) {
          var path = scene.edge(view).orElseThrow().path();
          assertOnBar(Symbols.bar(node(scene, FULFIL_FORK).bounds()), path.getFirst());
          assertOnBar(Symbols.bar(node(scene, FULFIL_JOIN).bounds()), path.getLast());
          paths.add(path);
        }
        assertEquals(count, paths.size(), "parallel flows remain distinct");
        assertEquals(
            SvgExport.write(scene), SvgExport.write(DiagramScene.of(model, ACTIVITY_DIAGRAM)));
      }
    }
  }

  private static void assertOnBar(Rect bar, Pt end) {
    assertTrue(bar.grow(0.0001).contains(end), "Flow endpoint " + end + " misses bar " + bar);
    double distance =
        Math.min(
            Math.min(Math.abs(end.x() - bar.x()), Math.abs(end.x() - bar.maxX())),
            Math.min(Math.abs(end.y() - bar.y()), Math.abs(end.y() - bar.maxY())));
    assertEquals(0, distance, 0.0001, "flow ends on the bar's outline");
  }

  @Test
  void ontoPolygonFindsTheFirstCrossingAndIgnoresPointsInside() {
    var diamond = Symbols.diamond(new Rect(0, 0, 40, 40));
    assertEquals(new Pt(20, 0), Routing.ontoPolygon(diamond, new Pt(20, -50), new Pt(20, 0)));
    assertEquals(new Pt(10, 10), Routing.ontoPolygon(diamond, new Pt(-10, -10), new Pt(0, 0)));
    assertEquals(new Pt(0, 0), Routing.ontoPolygon(diamond, new Pt(20, 20), new Pt(0, 0)));
    assertEquals(new Pt(50, 50), Routing.ontoPolygon(diamond, new Pt(50, 0), new Pt(50, 50)));
  }

  private static DiagramScene.NodeShape node(DiagramScene scene, UUID element) {
    return scene.nodes().stream().filter(n -> n.elementId().equals(element)).findFirst().get();
  }

  private static DiagramScene.EdgeShape edge(DiagramScene scene, String flow) {
    var id = Ids.of("shop:flow:" + flow);
    return scene.edges().stream().filter(e -> e.elementId().equals(id)).findFirst().get();
  }

  private static List<Class<?>> classes(List<Glyph> glyphs) {
    return glyphs.stream().<Class<?>>map(Object::getClass).toList();
  }

  @Test
  void aCallOperationActionShowsTheCalledOperationBelowItsName() {
    var reserve = content(RESERVE_STOCK);
    assertEquals(Shape.ACTION, reserve.shape());
    assertEquals("Reserve stock", reserve.name());
    assertEquals(
        List.of(List.of(new NodeContent.Line("(IInventory::reserve)", false, false))),
        reserve.compartments());
    // The line is centred below the name, without separators, and the default size fits it.
    var size = Notation.defaultSize(reserve);
    var layout = NodeLayout.of(size, reserve);
    var texts = layout.texts();
    assertEquals(
        List.of("Reserve stock", "(IInventory::reserve)"),
        texts.stream().map(NodeLayout.Text::text).toList());
    assertTrue(texts.get(0).baseline() < texts.get(1).baseline());
    assertEquals(texts.get(0).x(), texts.get(1).x());
    assertEquals(List.of(), layout.separators());
    assertTrue(size.width() >= Notation.textWidth("(IInventory::reserve)"));
    assertTrue(size.height() > Notation.defaultSize(content(CHECK_OUT)).height());

    // An unbound call shows only its name.
    var unbound =
        new CallOperationAction(
            UUID.randomUUID(),
            PLACE_ORDER_ACTIVITY,
            "Later",
            null,
            null,
            null,
            "",
            Extensions.NONE);
    assertEquals(List.of(), Notation.node(snapshot, index, unbound).compartments());
  }

  @Test
  void aDataTypeIsAKeywordedClassifierWithMemberCompartments() {
    var address = content(ADDRESS);
    assertEquals(Shape.CLASSIFIER, address.shape());
    assertEquals(List.of("«dataType»"), address.keywords());
    assertEquals(
        List.of(List.of("+ street : Text", "+ city : Text"), List.of("+ format() : Text")),
        address.compartments().stream()
            .map(c -> c.stream().map(NodeContent.Line::text).toList())
            .toList());
  }
}
