package dev.architect.diagrams;

import static dev.architect.testkit.ShopModel.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.diagrams.EdgeNotation.Decoration;
import dev.architect.model.*;
import dev.architect.testkit.*;
import java.util.*;
import org.junit.jupiter.api.Test;

/** Object diagram notation: objects, slots and links; lifelines of objects (ADR 0008 §13). */
class ObjectNotationTest {
  final ModelSnapshot snapshot = ShopModel.snapshot();
  final ModelIndex index = ModelIndex.of(snapshot);

  @Test
  void anObjectShowsItsUnderlinedNameAndClassifierOverItsSlots() {
    var content = Notation.node(snapshot, index, snapshot.elements().get(ORDER_42));
    assertEquals(NodeContent.Shape.OBJECT, content.shape());
    assertEquals("order42 : Order", content.name());
    assertEquals(
        List.of(List.of("number = 42", "total = 99.90")),
        content.compartments().stream()
            .map(c -> c.stream().map(NodeContent.Line::text).toList())
            .toList(),
        "slots follow the classifier's attribute order");
    var layout = NodeLayout.of(new Rect(0, 0, 160, 70), content);
    var name = layout.texts().stream().filter(t -> t.text().equals(content.name())).findFirst();
    assertTrue(name.orElseThrow().underline());
    assertFalse(name.orElseThrow().bold());

    var anonymous =
        new InstanceSpecification(UUID.randomUUID(), DOMAIN, "", ORDER_LINE, "", Extensions.NONE);
    assertEquals(":OrderLine", Notation.node(snapshot, index, anonymous).name());
    assertEquals(
        List.of(), Notation.node(snapshot, index, anonymous).compartments(), "no slots, no box");
    var unclassified =
        new InstanceSpecification(UUID.randomUUID(), DOMAIN, "x", null, "", Extensions.NONE);
    assertEquals("x", Notation.node(snapshot, index, unclassified).name());
    var size = Notation.defaultSize(content);
    assertTrue(size.width() >= Notation.MIN_CLASSIFIER_WIDTH);
    assertTrue(size.height() >= NodeLayout.contentHeight(content));
  }

  @Test
  void aLinkShowsItsAssociationsEndsAtTheObjectsPlayingThem() {
    var lookup = Notation.lookup(snapshot, index);
    var link = (Link) snapshot.elements().get(ORDER_42_LINE_1);
    var notation = Notation.edge(lookup, link, false);
    assertFalse(notation.dashed());
    assertEquals(Decoration.FILLED_DIAMOND, notation.source(), "order42 is the whole");
    assertEquals(Decoration.OPEN_ARROW, notation.target(), "lines is navigable");
    assertEquals(List.of("order"), notation.sourceLabels());
    assertEquals(List.of("lines"), notation.targetLabels(), "no multiplicities on links");

    // Drawn from the line to the order, the ends follow the objects.
    var reversed =
        new Link(link.id(), LINE_1, "contains", ORDER_LINES, ORDER_42, "", Extensions.NONE);
    var other = Notation.edge(lookup, reversed, false);
    assertEquals(Decoration.FILLED_DIAMOND, other.target());
    assertEquals(List.of("lines"), other.sourceLabels());
    assertEquals("contains", other.label());

    var plain = new Link(link.id(), ORDER_42, "", null, LINE_1, "", Extensions.NONE);
    var bare = Notation.edge(lookup, plain, false);
    assertEquals(Decoration.NONE, bare.source());
    assertEquals(Decoration.NONE, bare.target());
    assertEquals(List.of(), bare.sourceLabels());
  }

  @Test
  void aLifelineRepresentingAnObjectShowsTheObjectUnlessItHasItsOwnName() {
    var lookup = Notation.lookup(snapshot, index);
    var lifeline =
        new Lifeline(UUID.randomUUID(), CHECKOUT, "", null, ORDER_42, "", Extensions.NONE);
    assertEquals("order42 : Order", Notation.lifelineLabel(lookup, lifeline));
    var named = new Lifeline(lifeline.id(), CHECKOUT, "o", null, ORDER_42, "", Extensions.NONE);
    assertEquals("o : Order", Notation.lifelineLabel(lookup, named));
    var anonymous =
        new InstanceSpecification(UUID.randomUUID(), DOMAIN, "", ORDER_LINE, "", Extensions.NONE);
    var model = snapshot.edit().put(anonymous).build();
    var line = new Lifeline(lifeline.id(), CHECKOUT, "", null, anonymous.id(), "", Extensions.NONE);
    assertEquals(
        ":OrderLine", Notation.lifelineLabel(Notation.lookup(model, ModelIndex.of(model)), line));
  }

  @Test
  void theObjectDiagramIsFramedAndExportsToSvg() {
    var scene = DiagramScene.of(snapshot, index, OBJECT_DIAGRAM);
    assertEquals(2, scene.nodes().size());
    assertEquals(1, scene.edges().size());
    assertEquals("object Order example", scene.frame().orElseThrow().content().name());
    var svg = SvgExport.write(scene);
    assertTrue(svg.contains("order42 : Order"));
    assertTrue(svg.contains("text-decoration=\"underline\""));
    assertTrue(svg.contains("quantity = 2"));
    assertEquals(svg, SvgExport.write(DiagramScene.of(snapshot, index, OBJECT_DIAGRAM)));
  }
}
