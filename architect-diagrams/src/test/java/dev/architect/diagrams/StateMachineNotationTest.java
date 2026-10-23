package dev.architect.diagrams;

import static dev.architect.testkit.ShopModel.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.diagrams.EdgeNotation.Decoration;
import dev.architect.diagrams.NodeContent.Shape;
import dev.architect.model.*;
import dev.architect.testkit.*;
import java.util.*;
import org.junit.jupiter.api.Test;

/** State machine diagram notation (ADR 0008 §10). */
class StateMachineNotationTest {
  final ModelSnapshot snapshot = ShopModel.snapshot();
  final ModelIndex index = ModelIndex.of(snapshot);

  NodeContent content(UUID id) {
    return Notation.node(snapshot, index, snapshot.elements().get(id));
  }

  NodeContent content(Element e) {
    return Notation.node(snapshot, index, e);
  }

  @Test
  void eachStateMachineKindHasItsShape() {
    assertEquals(Shape.STATE_MACHINE, content(ORDER_LIFECYCLE).shape());
    assertEquals(Shape.REGION, content(SHIPPING_REGION).shape());
    assertEquals(Shape.STATE, content(PAID).shape());
    assertEquals(Shape.ACTIVITY_FINAL, content(ORDER_CLOSED).shape());
    assertEquals(Shape.INITIAL, content(ORDER_INITIAL).shape());
    var expected =
        Map.of(
            PseudostateKind.INITIAL, Shape.INITIAL,
            PseudostateKind.CHOICE, Shape.DIAMOND,
            PseudostateKind.FORK, Shape.BAR,
            PseudostateKind.JOIN, Shape.BAR,
            PseudostateKind.JUNCTION, Shape.JUNCTION,
            PseudostateKind.SHALLOW_HISTORY, Shape.SHALLOW_HISTORY,
            PseudostateKind.DEEP_HISTORY, Shape.DEEP_HISTORY,
            PseudostateKind.TERMINATE, Shape.TERMINATE);
    for (var kind : PseudostateKind.values())
      assertEquals(
          expected.get(kind),
          content(
                  new Pseudostate(
                      UUID.randomUUID(), LIFECYCLE_REGION, "", kind, "", Extensions.NONE))
              .shape(),
          kind.jsonName());

    // A simple state shows only its name; behaviors are listed in a compartment; a composite
    // state ends with an empty compartment for its regions.
    assertEquals(List.of(), content(PAID).compartments());
    assertEquals(
        List.of(List.of(new NodeContent.Line("entry / assign order number", false, false))),
        content(CREATED).compartments());
    assertEquals(List.of(List.of()), content(SHIPPING).compartments());
    var busy =
        new UmlState(
            UUID.randomUUID(),
            SHIPPING_REGION,
            "Busy",
            "start",
            "work\nhard",
            "stop",
            "",
            Extensions.NONE);
    assertEquals(
        List.of("entry / start", "do / work…", "exit / stop"),
        content(busy).compartments().getFirst().stream().map(NodeContent.Line::text).toList());

    // Default sizes: pseudostates are small, a simple state fits its name, a composite state has
    // room for its substates.
    assertEquals(new Rect(0, 0, 20, 20), Notation.defaultSize(content(ORDER_INITIAL)));
    var simple = Notation.defaultSize(content(PAID));
    assertTrue(simple.width() >= Notation.MIN_ACTION_WIDTH);
    assertEquals(Notation.MIN_ACTION_HEIGHT, simple.height());
    assertTrue(Notation.defaultSize(content(SHIPPING)).width() >= 240);
    assertTrue(
        Notation.defaultSize(content(CREATED)).width()
            >= Notation.textWidth("entry / assign order number"));
  }

  @Test
  void transitionsAreSolidArrowsLabelledTriggerGuardEffect() {
    var lookup = Notation.lookup(snapshot, index);
    var paid =
        Notation.edge(
            lookup, snapshot.elements().get(Ids.of("shop:transition:created-paid")), false);
    assertFalse(paid.dashed());
    assertEquals(Decoration.NONE, paid.source());
    assertEquals(Decoration.OPEN_ARROW, paid.target());
    assertEquals("pay [total > 0] / send receipt", paid.label());
    var completion =
        Notation.edge(
            lookup, snapshot.elements().get(Ids.of("shop:transition:initial-created")), false);
    assertEquals("", completion.label());
    var named =
        new Transition(
            UUID.randomUUID(),
            LIFECYCLE_REGION,
            "retry",
            PAID,
            PAID,
            "",
            "",
            "",
            "",
            Extensions.NONE);
    assertEquals("retry", Notation.edge(lookup, named, false).label());
  }

  @Test
  void pseudostatesAreGlyphsAndTransitionsEndOnTheirOutlines() {
    var scene = DiagramScene.of(snapshot, index, STATE_MACHINE_DIAGRAM);
    assertEquals(9, scene.nodes().size());
    assertEquals(7, scene.edges().size());
    var initial = node(scene, ORDER_INITIAL);
    assertEquals(List.of(Glyph.Disc.class), classes(scene.glyphs(initial.id())));
    var closed = node(scene, ORDER_CLOSED);
    assertEquals(List.of(Glyph.Circle.class, Glyph.Disc.class), classes(scene.glyphs(closed.id())));

    // The transition from the initial pseudostate starts on its circle.
    var first = edge(scene, "initial-created").path().getFirst();
    var center = initial.bounds().center();
    assertEquals(10, Math.hypot(first.x() - center.x(), first.y() - center.y()), 0.01);
    // Into the final state it ends on its circle.
    var last = edge(scene, "created-closed").path().getLast();
    var closedCenter = closed.bounds().center();
    assertEquals(12, Math.hypot(last.x() - closedCenter.x(), last.y() - closedCenter.y()), 0.01);

    var svg = SvgExport.write(scene);
    assertTrue(svg.contains(" rx=\"10\""), "states are rounded");
    assertTrue(svg.contains("entry / assign order number"));
    assertTrue(svg.contains("pay [total &gt; 0] / send receipt"));
    assertEquals(svg, SvgExport.write(DiagramScene.of(snapshot, index, STATE_MACHINE_DIAGRAM)));
  }

  @Test
  void historyJunctionAndTerminateGlyphs() {
    var b = new Rect(0, 0, 26, 26);
    assertEquals(
        List.of(Glyph.Circle.class, Glyph.Text.class),
        classes(Symbols.control(Shape.DEEP_HISTORY, b)));
    assertEquals("H*", ((Glyph.Text) Symbols.control(Shape.DEEP_HISTORY, b).getLast()).text());
    assertEquals("H", ((Glyph.Text) Symbols.control(Shape.SHALLOW_HISTORY, b).getLast()).text());
    assertEquals(List.of(Glyph.Disc.class), classes(Symbols.control(Shape.JUNCTION, b)));
    assertEquals(
        List.of(Glyph.Polyline.class, Glyph.Polyline.class),
        classes(Symbols.control(Shape.TERMINATE, b)));
    assertTrue(Shape.REGION.isDashed());
    assertTrue(Shape.TERMINATE.labelledOutside());
  }

  private static DiagramScene.NodeShape node(DiagramScene scene, UUID element) {
    return scene.nodes().stream().filter(n -> n.elementId().equals(element)).findFirst().get();
  }

  @Test
  void transitionsBetweenACompositeStateAndItsVerticesReachTheirBoundaries() {
    for (boolean concentric : List.of(false, true)) {
      var b = snapshot.edit();
      if (concentric)
        b.put(snapshot.nodes().get(view(PACKING)).withBounds(Bounds.of(430, 310, 120, 40)));
      addTransition(b, "in", SHIPPING, PACKING, List.of());
      addTransition(b, "in-again", SHIPPING, PACKING, List.of());
      addTransition(b, "out", PACKING, SHIPPING, List.of());
      var bends = List.of(Point.of(600, 410));
      addTransition(b, "manual-in", SHIPPING, PACKING, bends);
      addTransition(b, "manual-out", PACKING, SHIPPING, bends);
      addTransition(b, "nested-circle", SHIPPING, SHIPPING_INITIAL, List.of());
      var scene = DiagramScene.of(b.build(), STATE_MACHINE_DIAGRAM);
      for (var key : List.of("in", "in-again", "out", "manual-in", "manual-out")) {
        var e = scene.edge(Ids.of("review:edge:" + key)).orElseThrow();
        assertOnBoundary(scene.node(e.sourceId()).orElseThrow().bounds(), e.path().getFirst());
        assertOnBoundary(scene.node(e.targetId()).orElseThrow().bounds(), e.path().getLast());
        assertTrue(e.path().getFirst().distance(e.path().getLast()) > 0);
        if (key.startsWith("manual"))
          assertEquals(
              bends.stream().map(Pt::of).toList(), e.path().subList(1, e.path().size() - 1));
      }
      assertNotEquals(
          scene.edge(Ids.of("review:edge:in")).orElseThrow().path(),
          scene.edge(Ids.of("review:edge:in-again")).orElseThrow().path());
      var e = scene.edge(Ids.of("review:edge:nested-circle")).orElseThrow();
      assertOnBoundary(node(scene, SHIPPING).bounds(), e.path().getFirst());
      assertEquals(
          10, e.path().getLast().distance(node(scene, SHIPPING_INITIAL).bounds().center()), 0.001);
    }
  }

  @Test
  void transitionsToTerminateTouchTheCrossForAutomaticAndManualRoutes() {
    for (var position : List.of(new Pt(200, 0), new Pt(350, -100), new Pt(200, -150))) {
      var b =
          snapshot
              .edit()
              .put(
                  new Pseudostate(
                      ORDER_CLOSED,
                      LIFECYCLE_REGION,
                      "",
                      PseudostateKind.TERMINATE,
                      "",
                      Extensions.NONE))
              .put(
                  snapshot
                      .nodes()
                      .get(view(PAID))
                      .withBounds(Bounds.of(position.x(), position.y(), 120, 40)))
              .put(snapshot.nodes().get(view(ORDER_CLOSED)).withBounds(Bounds.of(400, 10, 20, 20)));
      addTransition(b, "terminate", PAID, ORDER_CLOSED, List.of());
      addTransition(b, "terminate-parallel", PAID, ORDER_CLOSED, List.of());
      addTransition(b, "terminate-manual", PAID, ORDER_CLOSED, List.of(Point.of(450, 10)));
      var scene = DiagramScene.of(b.build(), STATE_MACHINE_DIAGRAM);
      var strokes =
          scene.glyphs(view(ORDER_CLOSED)).stream().map(Glyph.Polyline.class::cast).toList();
      for (var e : scene.edges()) {
        if (!e.targetId().equals(view(ORDER_CLOSED))) continue;
        var tip = e.path().getLast();
        assertEquals(
            0,
            strokes.stream()
                .mapToDouble(s -> Routing.distance(s.points(), tip))
                .min()
                .orElseThrow(),
            0.001,
            e.toString());
        assertEquals(e.bends(), e.path().subList(1, e.path().size() - 1));
      }
    }
  }

  private static UUID view(UUID element) {
    return Ids.of("shop:node:s/" + element);
  }

  private static void addTransition(
      ModelSnapshot.Builder b, String key, UUID source, UUID target, List<Point> bends) {
    var id = Ids.of("review:transition:" + key);
    b.put(
        new Transition(id, LIFECYCLE_REGION, "", source, target, "", "", "", "", Extensions.NONE));
    b.put(
        new DiagramEdge(
            Ids.of("review:edge:" + key),
            STATE_MACHINE_DIAGRAM,
            id,
            view(source),
            view(target),
            bends,
            Style.DEFAULT,
            Extensions.NONE));
  }

  private static void assertOnBoundary(Rect bounds, Pt point) {
    assertTrue(bounds.contains(point), point.toString());
    var distance =
        Math.min(
            Math.min(Math.abs(point.x() - bounds.x()), Math.abs(point.x() - bounds.maxX())),
            Math.min(Math.abs(point.y() - bounds.y()), Math.abs(point.y() - bounds.maxY())));
    assertEquals(0, distance, 0.001, point.toString());
  }

  private static DiagramScene.EdgeShape edge(DiagramScene scene, String name) {
    var id = Ids.of("shop:transition:" + name);
    return scene.edges().stream().filter(e -> e.elementId().equals(id)).findFirst().get();
  }

  private static List<Class<?>> classes(List<Glyph> glyphs) {
    return glyphs.stream().<Class<?>>map(Object::getClass).toList();
  }
}
