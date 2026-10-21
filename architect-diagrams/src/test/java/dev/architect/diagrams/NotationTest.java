package dev.architect.diagrams;

import static dev.architect.testkit.SampleModels.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.diagrams.EdgeNotation.Decoration;
import dev.architect.diagrams.NodeContent.Line;
import dev.architect.diagrams.NodeContent.Shape;
import dev.architect.model.*;
import dev.architect.testkit.*;
import java.util.*;
import org.junit.jupiter.api.*;

class NotationTest {
  final ModelSnapshot orders = SampleModels.orders();
  final ModelIndex index = ModelIndex.of(orders);

  NodeContent content(UUID id) {
    return Notation.node(orders, index, orders.elements().get(id));
  }

  @Test
  void classesShowNameAndOrderedAttributeAndOperationCompartments() {
    var order = content(ORDER);
    assertEquals(Shape.CLASSIFIER, order.shape());
    assertEquals("Order", order.name());
    assertEquals(List.of(), order.keywords());
    assertFalse(order.italicName());
    assertEquals(
        List.of(
            new Line("- number : String", false, false),
            new Line("- status : String = \"NEW\"", false, false),
            new Line("- total : Decimal", false, false),
            new Line("# instances : Integer [0..1] = 0", true, false)),
        order.compartments().get(0));
    assertEquals(
        List.of(
            new Line(
                "+ addLine(product : String, quantity : Integer [1..*]) : LineItem", false, false),
            new Line("+ cancel()", false, false)),
        order.compartments().get(1));

    var priced = content(PRICED);
    assertEquals(List.of("«interface»"), priced.keywords());
    assertEquals(
        List.of(new Line("+ total() : Decimal", false, true)), priced.compartments().get(1));
    assertTrue(content(CUSTOMER).italicName(), "abstract classes have italic names");
    assertEquals(List.of("«primitive»"), content(STRING).keywords());
    assertEquals(Shape.PACKAGE, content(ORDERING).shape());
    var port = content(Ids.of("port:OrderService.api"));
    assertEquals(Shape.PORT, port.shape());
    assertEquals("api : Priced", port.name());
    assertEquals(Shape.MISSING, Notation.node(orders, index, null).shape());
  }

  @Test
  void defaultSizesAreDeterministicGridMultiplesThatFitTheEstimatedText() {
    var order = Notation.defaultSize(content(ORDER));
    // The longest line has 65 characters: 65 × 7 + 24 = 479, capped at 400.
    assertEquals(400, order.width());
    // Header 6 + 18 + 6, attributes 4 + 4×16 + 4, operations 4 + 2×16 + 4 = 142 → 150.
    assertEquals(150, order.height());
    assertEquals(order, Notation.defaultSize(content(ORDER)));
    var lineItem = Notation.defaultSize(content(LINE_ITEM));
    // Header 30, one attribute 24, empty operations 10 = 64 → 70.
    assertEquals(new Rect(0, 0, 200, 70), lineItem);
    var empty =
        Notation.defaultSize(
            new NodeContent(
                Shape.CLASSIFIER, List.of(), "A", false, List.of(List.of(), List.of())));
    assertEquals(new Rect(0, 0, 100, 50), empty);
    // Wide characters count more than Latin ones.
    var wide =
        Notation.defaultSize(
            new NodeContent(Shape.CLASSIFIER, List.of(), "顧客顧客顧客顧客顧客", false, List.of()));
    var latin =
        Notation.defaultSize(
            new NodeContent(Shape.CLASSIFIER, List.of(), "CCCCCCCCCC", false, List.of()));
    assertTrue(wide.width() > latin.width());
    assertEquals(
        new Rect(0, 0, 20, 20), Notation.defaultSize(content(Ids.of("port:OrderService.api"))));
    assertEquals(100, Notation.defaultSize(content(ORDERING)).height());
  }

  @Test
  void relationshipsUseTheirUmlNotation() {
    var e = orders.elements();
    var generalization = Notation.edge(e.get(Ids.of("generalization:PriorityOrder->Order")), false);
    assertFalse(generalization.dashed());
    assertEquals(Decoration.HOLLOW_TRIANGLE, generalization.target());
    var realization = Notation.edge(e.get(Ids.of("realization:Order->Priced")), false);
    assertTrue(realization.dashed());
    assertEquals(Decoration.HOLLOW_TRIANGLE, realization.target());
    var dependency = Notation.edge(e.get(Ids.of("dependency:Order->Customer")), false);
    assertTrue(dependency.dashed());
    assertEquals(Decoration.OPEN_ARROW, dependency.target());
    assertEquals(Decoration.NONE, dependency.source());

    // End 0 (Order) is composite: the filled diamond is at Order; end 1 is navigable.
    var lines = Notation.edge(e.get(Ids.of("association:Order-LineItem")), false);
    assertFalse(lines.dashed());
    assertEquals("lines", lines.label());
    assertEquals(Decoration.FILLED_DIAMOND, lines.source());
    assertEquals(Decoration.OPEN_ARROW, lines.target());
    assertEquals(List.of("order", "1"), lines.sourceLabels());
    assertEquals(List.of("lines", "0..*"), lines.targetLabels());
    var reversed = Notation.edge(e.get(Ids.of("association:Order-LineItem")), true);
    assertEquals(Decoration.FILLED_DIAMOND, reversed.target());
    assertEquals(List.of("order", "1"), reversed.targetLabels());
  }

  @Test
  void layoutPlacesTextsAndSeparatorsInsideTheNode() {
    var bounds = new Rect(40, 40, 200, 140.5);
    var layout = NodeLayout.of(bounds, content(ORDER));
    assertEquals(List.of(70.0, 142.0), layout.separators());
    var name = layout.texts().getFirst();
    assertEquals("Order", name.text());
    assertEquals(NodeLayout.Anchor.MIDDLE, name.anchor());
    assertTrue(name.bold());
    assertEquals(140, name.x());
    var instances = layout.texts().get(4);
    assertTrue(instances.underline());
    assertEquals(46, instances.x());
    // The operations compartment starts below the node; its texts are clipped when drawn.
    assertEquals(7, layout.texts().size());
    var pkg = NodeLayout.of(new Rect(0, 0, 140, 100), content(ORDERING));
    assertTrue(pkg.isPackage());
    assertEquals(new Rect(0, 0, 56, 16), pkg.tab());
    assertEquals(new Rect(0, 16, 140, 84), pkg.body());
  }
}
