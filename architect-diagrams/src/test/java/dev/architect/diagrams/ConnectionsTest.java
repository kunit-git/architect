package dev.architect.diagrams;

import static dev.architect.testkit.SampleModels.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.*;
import dev.architect.testkit.*;
import java.util.*;
import org.junit.jupiter.api.*;

class ConnectionsTest {
  final ModelSnapshot orders = SampleModels.orders();
  final ModelIndex index = ModelIndex.of(orders);

  Map<UUID, DiagramNode> nodes(UUID diagram, DiagramNode... extra) {
    var out = new HashMap<UUID, DiagramNode>();
    for (var n : orders.nodes().values()) if (n.diagramId().equals(diagram)) out.put(n.id(), n);
    for (var n : extra) out.put(n.id(), n);
    return out;
  }

  Set<UUID> edgeRelationships(UUID diagram) {
    var out = new HashSet<UUID>();
    for (var e : orders.edges().values()) if (e.diagramId().equals(diagram)) out.add(e.elementId());
    return out;
  }

  @Test
  void addingAnElementProposesItsRelationshipsToShownElements() {
    // Customer joins the overview: the dependency Order → Customer can be drawn.
    var customer =
        SampleModels.node(Ids.of("node:new"), OVERVIEW, CUSTOMER, 600, 40, 160, 80, Style.DEFAULT);
    var proposals =
        Connections.missingEdges(
            orders,
            index,
            nodes(OVERVIEW, customer),
            List.of(customer.id()),
            edgeRelationships(OVERVIEW));
    assertEquals(
        List.of(
            new Connections.Proposal(
                Ids.of("dependency:Order->Customer"), ORDER_NODE, customer.id())),
        proposals);
  }

  @Test
  void relationshipsAlreadyDrawnOrWithoutBothEndsAreNotProposed() {
    // Order's relationships on the overview are all drawn already.
    assertEquals(
        List.of(),
        Connections.missingEdges(
            orders, index, nodes(OVERVIEW), List.of(ORDER_NODE), edgeRelationships(OVERVIEW)));
    // On an empty diagram, nothing connects to a lone Order.
    var lone =
        SampleModels.node(Ids.of("node:lone"), SERVICES, ORDER, 0, 0, 100, 60, Style.DEFAULT);
    assertEquals(
        List.of(),
        Connections.missingEdges(
            orders, index, Map.of(lone.id(), lone), List.of(lone.id()), Set.of()));
    // Without the existing edges, all three are proposed, ordered by relationship ID.
    var all =
        Connections.missingEdges(orders, index, nodes(OVERVIEW), List.of(ORDER_NODE), Set.of());
    assertEquals(3, all.size());
    assertEquals(
        all.stream().map(Connections.Proposal::relationshipId).sorted().toList(),
        all.stream().map(Connections.Proposal::relationshipId).toList());
    var generalization =
        all.stream()
            .filter(p -> p.relationshipId().equals(Ids.of("generalization:PriorityOrder->Order")))
            .findFirst()
            .orElseThrow();
    assertEquals(Ids.of("node:overview/PriorityOrder"), generalization.sourceNodeId());
    assertEquals(ORDER_NODE, generalization.targetNodeId());
  }
}
