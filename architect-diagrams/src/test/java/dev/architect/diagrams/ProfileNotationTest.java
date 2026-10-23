package dev.architect.diagrams;

import static dev.architect.testkit.ShopModel.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.*;
import dev.architect.testkit.*;
import java.util.*;
import org.junit.jupiter.api.Test;

/** Stereotype keywords and tagged value compartments on nodes and edges (ADR 0008 §5). */
class ProfileNotationTest {
  static final UUID D_ORDER = Ids.of("shop:node:d/Order");
  static final UUID KEY = Ids.of("test:stereotype:Key");
  static final UUID LEVEL = Ids.of("test:tag:Key.level");
  static final Extensions NONE = Extensions.NONE;

  /** The sample plus a «Key» stereotype (with a "level" tag) that extends every kind. */
  static ModelSnapshot.Builder model() {
    return ShopModel.snapshot()
        .edit()
        .put(new UmlStereotype(KEY, PROFILE, "Key", UmlRules.STEREOTYPABLE, "", NONE))
        .put(
            new UmlAttribute(
                LEVEL,
                KEY,
                OrderKey.between(null, null),
                "level",
                Visibility.PUBLIC,
                null,
                Multiplicity.ONE,
                false,
                null,
                "",
                NONE));
  }

  static StereotypeApplication key(UUID element, Map<UUID, String> values) {
    return new StereotypeApplication(Ids.of("test:key:" + element), element, KEY, values, "", NONE);
  }

  static NodeContent content(ModelSnapshot snapshot, UUID id) {
    return Notation.node(snapshot, ModelIndex.of(snapshot), snapshot.elements().get(id));
  }

  static List<String> texts(NodeLayout layout) {
    return layout.texts().stream().map(NodeLayout.Text::text).toList();
  }

  @Test
  void classifiersShowStereotypeKeywordsAndATaggedValuesCompartment() {
    var snapshot = ShopModel.snapshot();
    var order = content(snapshot, ORDER);
    assertEquals(List.of("«Entity»"), order.keywords());
    assertEquals(
        List.of("{table=orders}"),
        order.compartments().getLast().stream().map(NodeContent.Line::text).toList(),
        "only values that are set are shown");
    var scene = DiagramScene.of(snapshot, ModelIndex.of(snapshot), DOMAIN_DIAGRAM);
    var layout = scene.layout(scene.node(D_ORDER).orElseThrow());
    assertEquals(List.of("«Entity»", "Order"), texts(layout).subList(0, 2));
    assertTrue(texts(layout).contains("{table=orders}"));
    var svg = SvgExport.write(scene);
    assertTrue(svg.contains(">«Entity»</text>"));
    assertTrue(svg.contains(">{table=orders}</text>"));

    // Several stereotypes share one keyword line, by name, after a built-in keyword; tags follow
    // their stereotype's tag definition order, multi-line values show their first line.
    var edited =
        model()
            .put(
                new UmlStereotype(
                    ENTITY,
                    PROFILE,
                    "Entity",
                    Set.of(ElementKind.CLASS, ElementKind.INTERFACE),
                    "",
                    NONE))
            .put(key(I_ORDERS, Map.of(LEVEL, "high\nand more")))
            .put(
                new StereotypeApplication(
                    Ids.of("test:entity:IOrders"),
                    I_ORDERS,
                    ENTITY,
                    Map.of(AUDITED_TAG, "true", TABLE_TAG, "orders"),
                    "",
                    NONE))
            .build();
    var orders = content(edited, I_ORDERS);
    assertEquals(List.of("«interface»", "«Entity, Key»"), orders.keywords());
    assertEquals(
        List.of("{table=orders}", "{audited=true}", "{level=high…}"),
        orders.compartments().getLast().stream().map(NodeContent.Line::text).toList());
    assertEquals(
        NodeLayout.contentHeight(content(snapshot, I_ORDERS))
            + Notation.LINE_HEIGHT
            + 4
            + 3 * 16
            + 4,
        NodeLayout.contentHeight(orders),
        1e-9,
        "the default size grows by the keyword line and the compartment");
  }

  @Test
  void useCasesActorsPackagesAndPortsShowKeywordsInTheirOwnShapes() {
    var snapshot =
        model()
            .put(key(PAY, Map.of(LEVEL, "1")))
            .put(key(CUSTOMER, Map.of(LEVEL, "2")))
            .put(key(DOMAIN, Map.of()))
            .put(key(API_PORT, Map.of()))
            .build();
    var pay = content(snapshot, PAY);
    assertEquals(List.of("«Key»"), pay.keywords());
    assertEquals("{level=1}", pay.compartments().getLast().getFirst().text());
    var payLayout = NodeLayout.of(Notation.defaultSize(pay), pay);
    assertEquals(List.of("«Key»", "Pay", "{level=1}"), texts(payLayout));
    assertTrue(
        payLayout.texts().get(0).baseline() < payLayout.texts().get(1).baseline(),
        "the keyword is above the name inside the ellipse");

    var customer = content(snapshot, CUSTOMER);
    assertEquals(List.of("«Key»"), customer.keywords());
    assertEquals(List.of(), customer.compartments(), "actors show no tagged values");
    var bounds = Notation.defaultSize(customer);
    assertEquals(90 + Notation.LINE_HEIGHT, bounds.height(), 1e-9);
    var actorLayout = NodeLayout.of(bounds, customer);
    assertEquals(List.of("«Key»", "Customer"), texts(actorLayout));
    var figure = Symbols.stickFigure(bounds, 1);
    for (var glyph : figure)
      assertTrue(
          Glyph.extent(glyph).maxY()
              <= actorLayout.texts().getFirst().baseline() - Notation.LINE_HEIGHT + 4,
          "the figure stays above the keyword");

    var domain = content(snapshot, DOMAIN);
    assertEquals(
        List.of("«Key»", "Domain"), texts(NodeLayout.of(new Rect(0, 0, 140, 100), domain)));
    assertEquals("«Key» api : IOrders", content(snapshot, API_PORT).name());
  }

  @Test
  void stereotypedEdgesPrefixTheirLabelAndDanglingStereotypesAreNotShown() {
    var orders = Ids.of("shop:association:Customer-PlaceOrder");
    var snapshot =
        model()
            .put(key(PAY_INCLUDE, Map.of()))
            .put(key(orders, Map.of()))
            .put(
                new StereotypeApplication(
                    Ids.of("test:dangling"), PAY, UUID.randomUUID(), Map.of(), "", NONE))
            .build();
    var lookup = Notation.lookup(snapshot, ModelIndex.of(snapshot));
    assertEquals(
        "«Key» «include»",
        Notation.edge(lookup, snapshot.elements().get(PAY_INCLUDE), false).label());
    assertEquals("«Key»", Notation.edge(lookup, snapshot.elements().get(orders), false).label());
    assertEquals(
        "«include»",
        Notation.edge(snapshot.elements().get(PAY_INCLUDE), false).label(),
        "without a model there are no stereotypes");
    assertEquals(List.of(), content(snapshot, PAY).keywords());
    var svg = SvgExport.write(DiagramScene.of(snapshot, ModelIndex.of(snapshot), USE_CASE_DIAGRAM));
    assertTrue(svg.contains("«Key» «include»"));
  }
}
