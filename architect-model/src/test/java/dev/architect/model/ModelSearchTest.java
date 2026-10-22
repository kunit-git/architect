package dev.architect.model;

import static org.junit.jupiter.api.Assertions.*;

import java.util.*;
import org.junit.jupiter.api.Test;

class ModelSearchTest {
  private static UUID id(int n) {
    return new UUID(0x4000L, 0x8000000000000000L | n);
  }

  private final UUID model = id(1);
  private final UUID sales = id(2);
  private final UUID billing = id(3);
  private final UUID order = id(4);
  private final UUID invoice = id(5);
  private final UUID orderDiagram = id(6);
  private final UUID total = id(7);
  private final ModelSnapshot snapshot;
  private final ModelIndex index;

  ModelSearchTest() {
    var none = Extensions.NONE;
    var pub = Visibility.PUBLIC;
    snapshot =
        ModelSnapshot.builder(ModelManifest.current(model))
            .put(new UmlModel(model, "Shop", "", none))
            .put(new UmlPackage(sales, model, "Sales", pub, "", none))
            .put(new UmlPackage(billing, model, "Billing", pub, "Invoices for ORDERS.", none))
            .put(new UmlClass(order, sales, "Order", pub, false, "", none))
            .put(
                new UmlClass(
                    invoice,
                    billing,
                    "Invoice",
                    pub,
                    false,
                    "First line.\nIssued once per order, never changed afterwards.",
                    none))
            .put(
                new UmlAttribute(
                    total,
                    order,
                    OrderKey.between(null, null),
                    "orderTotal",
                    pub,
                    null,
                    Multiplicity.ONE,
                    false,
                    null,
                    "",
                    none))
            .put(
                new Diagram(
                    orderDiagram, sales, DiagramKind.CLASS_DIAGRAM, "Orders", "", Extensions.NONE))
            .build();
    index = ModelIndex.of(snapshot);
  }

  private List<UUID> ids(ModelSearch.Query query) {
    return ModelSearch.search(snapshot, index, query).stream().map(ModelSearch.Hit::id).toList();
  }

  @Test
  void namesMatchCaseInsensitivelyAndResultsAreSortedByName() {
    var hits =
        ModelSearch.search(
            snapshot, index, new ModelSearch.Query("ORDER", null, Set.of(), true, false));
    assertEquals(
        List.of(order, orderDiagram, total), hits.stream().map(ModelSearch.Hit::id).toList());
    assertTrue(hits.getFirst().field().equals("name"));
    assertTrue(hits.get(1).diagram());
  }

  @Test
  void documentationMatchesReportTheMatchingLine() {
    var hits = ModelSearch.search(snapshot, index, ModelSearch.Query.everywhere("order"));
    var byId = new HashMap<UUID, ModelSearch.Hit>();
    hits.forEach(h -> byId.put(h.id(), h));
    assertEquals("documentation", byId.get(invoice).field());
    assertEquals("Issued once per order, never changed afterwards.", byId.get(invoice).excerpt());
    assertEquals("Invoices for ORDERS.", byId.get(billing).excerpt());
    assertEquals("name", byId.get(order).field());
  }

  @Test
  void scopeKindsAndDiagramsLimitResults() {
    assertEquals(
        List.of(order, orderDiagram, total),
        ids(new ModelSearch.Query("order", sales, Set.of(), true, true)),
        "the scope includes the scope element's subtree and its diagrams");
    assertEquals(
        List.of(invoice), ids(new ModelSearch.Query("order", invoice, Set.of(), true, true)));
    assertEquals(
        List.of(order),
        ids(new ModelSearch.Query("order", null, Set.of(ElementKind.CLASS), false, false)));
    assertEquals(
        List.of(order, total), ids(new ModelSearch.Query("order", null, Set.of(), false, false)));
    assertThrows(
        IllegalArgumentException.class,
        () -> new ModelSearch.Query(" ", null, Set.of(), true, true));
    assertThrows(
        IllegalArgumentException.class,
        () -> ids(new ModelSearch.Query("x", id(99), Set.of(), true, true)));
  }

  @Test
  void longDocumentationLinesAreShortenedAroundTheMatch() {
    var line = "x".repeat(200) + " needle " + "y".repeat(200);
    var excerpt = ModelSearch.excerpt(line, "needle").orElseThrow();
    assertTrue(excerpt.contains("needle"), excerpt);
    assertTrue(excerpt.startsWith("…") && excerpt.endsWith("…"), excerpt);
    assertTrue(excerpt.length() <= ModelSearch.EXCERPT_LENGTH + 2);
    assertEquals(Optional.empty(), ModelSearch.excerpt("", "needle"));
  }
}
