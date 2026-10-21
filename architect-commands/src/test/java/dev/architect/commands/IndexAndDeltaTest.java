package dev.architect.commands;

import static dev.architect.testkit.SampleModels.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.*;
import dev.architect.testkit.*;
import java.util.*;
import org.junit.jupiter.api.Test;

class IndexAndDeltaTest {
  private final ModelSnapshot orders = SampleModels.orders();
  private final ModelIndex index = ModelIndex.of(orders);

  @Test
  void containmentNamesReferencesAndDiagramUsageAreIndexed() {
    assertEquals(
        Set.of(ORDER, LINE_ITEM, PRIORITY_ORDER, Ids.of("association:Order-LineItem")),
        index.children(ORDERING));
    assertEquals(Set.of(OVERVIEW), index.diagrams(ORDERING));
    assertEquals(Set.of(ORDER), index.named("Order"));
    assertEquals(Set.of(), index.named("order"));
    assertTrue(
        index.search("ORDER").containsAll(List.of(ORDER, PRIORITY_ORDER, ORDERING, OVERVIEW)));
    assertTrue(
        index.search("支払").contains(PAYMENTS) || index.search("Zahlungen").contains(PAYMENTS));
    assertEquals(
        Set.of(
            new ModelIndex.Usage(Ids.of("generalization:PriorityOrder->Order"), "generalId"),
            new ModelIndex.Usage(Ids.of("association:Order-LineItem"), "ends[0].typeId"),
            new ModelIndex.Usage(Ids.of("dependency:Order->Customer"), "clientId")),
        index.incoming(ORDER));
    assertEquals(Set.of(ORDER_NODE, Ids.of("node:customer/Order")), index.views(ORDER));
    assertEquals(4 + 3, index.diagramViews(OVERVIEW).size());
    assertEquals(3, index.edgesAt(ORDER_NODE).size());
  }

  @Test
  void deltasInvertComposeAndRefuseStaleApplication() {
    var renamed =
        orders.edit().put(ElementEdits.renamed(orders.elements().get(ORDER), "Bestellung")).build();
    var moved =
        renamed
            .edit()
            .put(ElementEdits.moved(renamed.elements().get(CUSTOMER), ORDERING))
            .removeDiagram(CUSTOMER_VIEW)
            .build();
    var first = ModelDelta.between(orders, renamed);
    var second = ModelDelta.between(renamed, moved);
    assertEquals(1, first.size());
    assertEquals(Set.of(ORDER), first.changedIds());
    var both = first.then(second);
    assertEquals(sameContent(moved), sameContent(both.applyTo(orders)));
    assertEquals(sameContent(orders), sameContent(both.inverse().applyTo(moved)));
    assertTrue(first.then(first.inverse()).isEmpty());
    // Applying against content whose records changed in the meantime fails without a result.
    assertEquals(Set.of(ORDER), first.conflictsWith(renamed));
    assertThrows(IllegalStateException.class, () -> first.applyTo(renamed));
  }

  @Test
  void incrementalIndexUpdatesEqualAFullRebuild() {
    var editor = new ModelEditor(orders, Ids.seeded(5), 100);
    editor.execute(CreateElement.named(ElementKind.CLASS, SALES, "Invoice"));
    editor.execute(Move.to(ORDER, PAYMENTS));
    editor.execute(new Rename(ORDERING, "Order"));
    editor.execute(Delete.of(CUSTOMER));
    editor.execute(new Duplicate(SALES, null));
    var state = editor.state();
    assertEquals(ModelIndex.of(state.snapshot()), state.index());
  }

  /** Snapshot content as comparable maps (snapshots themselves use identity equality). */
  static List<Object> sameContent(ModelSnapshot s) {
    return List.of(s.manifest(), s.elements(), s.diagrams(), s.nodes(), s.edges());
  }
}
