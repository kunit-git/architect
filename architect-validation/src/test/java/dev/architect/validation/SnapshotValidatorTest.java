package dev.architect.validation;

import static dev.architect.testkit.ServicesModel.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.Bounds;
import dev.architect.model.OrderKey;
import dev.architect.model.generic.Diagram;
import dev.architect.model.generic.DiagramTypeId;
import dev.architect.model.generic.EdgeView;
import dev.architect.model.generic.Item;
import dev.architect.model.generic.NodeView;
import dev.architect.model.generic.StereotypeId;
import dev.architect.model.generic.Value.*;
import dev.architect.profiles.*;
import dev.architect.profiles.model.*;
import dev.architect.testkit.*;
import java.util.*;
import org.junit.jupiter.api.Test;

/** Generic structural checks of format-2 snapshots, driven by the profile only. */
class SnapshotValidatorTest {
  final SnapshotValidator validator = new SnapshotValidator();
  final Snapshot model = ServicesModel.build();

  List<String> codes(Snapshot s) {
    return validator.structural(s).stream()
        .map(f -> f.code() + " " + f.diagnostic().ids())
        .toList();
  }

  @Test
  void theFixtureIsStructurallyCleanAndHasOnlySemanticWarnings() {
    assertEquals(List.of(), validator.structural(model));
    var semantic = validator.all(model).stream().map(Finding::code).distinct().toList();
    assertEquals(List.of("SERVICE_WITHOUT_ON_CALL"), semantic, "profile rules still run");
  }

  @Test
  void viewsMustShowExistingItemsWithAllowedPresentations() {
    var s =
        model
            .edit()
            .put(
                model
                    .nodes()
                    .get(LEDGER_NODE)
                    .withParent(Ids.of("nowhere"), Bounds.of(0, 0, 10, 10)))
            .put(
                new NodeView(
                    Ids.of("ghost"),
                    MAP,
                    Ids.of("missing"),
                    presentation("Service.box"),
                    null,
                    Bounds.of(0, 0, 10, 10),
                    null,
                    null))
            .put(
                new NodeView(
                    Ids.of("wrong"),
                    MAP,
                    INVOICES,
                    presentation("Service.box"),
                    null,
                    Bounds.of(0, 0, 10, 10),
                    null,
                    null))
            .put(
                new NodeView(
                    Ids.of("unknown"),
                    MAP,
                    INVOICES,
                    "x:Nope",
                    null,
                    Bounds.of(0, 0, 10, 10),
                    null,
                    null))
            .build();
    var codes = codes(s);
    assertTrue(codes.contains("INVALID_PARENT [" + LEDGER_NODE + "]"), codes.toString());
    assertTrue(codes.contains("VIEW_ITEM_MISSING [" + Ids.of("ghost") + "]"));
    assertTrue(codes.contains("PRESENTATION_MISMATCH [" + Ids.of("wrong") + ", " + INVOICES + "]"));
    assertTrue(codes.contains("UNKNOWN_PRESENTATION [" + Ids.of("unknown") + "]"));
  }

  @Test
  void edgeEndsMustShowTheirResolvedEndpointsInRoleOrder() {
    var edge = model.edges().get(DEPENDENCY_EDGE);
    var swapped = edge.withEnds(List.of(edge.ends().get(1), edge.ends().get(0)));
    var codes = codes(model.edit().put(swapped).build());
    assertTrue(codes.stream().anyMatch(c -> c.startsWith("EDGE_ROLE")), codes.toString());
    var elsewhere =
        edge.withEnds(
            List.of(edge.ends().get(0), new EdgeView.End(GATEWAY_NODE, "supplier", null)));
    assertTrue(
        codes(model.edit().put(elsewhere).build()).stream()
            .anyMatch(c -> c.startsWith("EDGE_ENDPOINT_MISMATCH")));
    var notOnDiagram =
        edge.withEnds(List.of(edge.ends().get(0), new EdgeView.End(Ids.of("x"), "supplier", null)));
    assertTrue(
        codes(model.edit().put(notOnDiagram).build()).stream()
            .anyMatch(c -> c.startsWith("EDGE_ENDPOINT_MISSING")));
    var unknownMember =
        model
            .edges()
            .get(EVENTS_HUB)
            .withEnds(List.of(new EdgeView.End(BILLING_NODE, "member", Ids.of("no-member"))));
    assertTrue(
        codes(model.edit().put(unknownMember).build()).stream()
            .anyMatch(c -> c.startsWith("EDGE_ROLE")));
  }

  @Test
  void attachmentCyclesAndViewCyclesAreStructural() {
    var a =
        new EdgeView(
            Ids.of("a"),
            MAP,
            BILLING_TO_LEDGER,
            presentation("DependsOn.line"),
            List.of(
                new EdgeView.End(Ids.of("b"), "client", null),
                new EdgeView.End(LEDGER_NODE, "supplier", null)),
            List.of(),
            null,
            null,
            null);
    var b =
        new EdgeView(
            Ids.of("b"),
            MAP,
            BILLING_TO_LEDGER,
            presentation("DependsOn.line"),
            List.of(
                new EdgeView.End(Ids.of("a"), "client", null),
                new EdgeView.End(LEDGER_NODE, "supplier", null)),
            List.of(),
            null,
            null,
            null);
    assertTrue(
        codes(model.edit().put(a).put(b).build()).stream()
            .anyMatch(c -> c.startsWith("ATTACHMENT_CYCLE")));
    var p = model.nodes().get(PAYMENTS_NODE).withParent(BILLING_NODE, Bounds.of(0, 0, 10, 10));
    assertTrue(
        codes(model.edit().put(p).build()).stream().anyMatch(c -> c.startsWith("VIEW_CYCLE")));
  }

  @Test
  void diagramsNeedAKnownTypeAndAPermittedOwner() {
    var wrongOwner =
        new Diagram(
            Ids.of("d"),
            PAYMENTS,
            new DiagramTypeId(TestProfiles.SERVICES, "ServiceMap"),
            "Team map",
            null);
    var unknown =
        new Diagram(
            Ids.of("e"), MODEL, new DiagramTypeId(TestProfiles.SERVICES, "Nope"), "X", null);
    var codes = codes(model.edit().put(wrongOwner).put(unknown).build());
    assertTrue(codes.contains("DIAGRAM_OWNER_NOT_ALLOWED [" + Ids.of("d") + "]"), codes.toString());
    assertTrue(codes.contains("UNKNOWN_DIAGRAM_TYPE [" + Ids.of("e") + "]"));
  }

  @Test
  void orderKeysAreRequiredAndUniquePerDeclaredGroup() {
    var env = TestProfiles.sequences();
    var id = Ids.of("seq");
    var s = Snapshot.create(id, "M", env);
    StereotypeId cls = new StereotypeId(TestProfiles.SEQUENCES, "Class");
    StereotypeId attr = new StereotypeId(TestProfiles.SEQUENCES, "Attribute");
    var c =
        new Item(
            Ids.of("c"), id, cls, Map.of("name", new Text("C"), "isAbstract", new Bool(false)));
    var a1 =
        new Item(Ids.of("a1"), c.id(), attr, Map.of("name", new Text("a")))
            .withOrder(new OrderKey("V"));
    var a2 =
        new Item(Ids.of("a2"), c.id(), attr, Map.of("name", new Text("b")))
            .withOrder(new OrderKey("V"));
    var a3 = new Item(Ids.of("a3"), c.id(), attr, Map.of("name", new Text("c")));
    var bad = s.edit().put(c).put(a1).put(a2).put(a3).put(c.withOrder(new OrderKey("k"))).build();
    var codes = validator.structural(bad).stream().map(Finding::code).toList();
    assertTrue(codes.contains("DUPLICATE_ORDER_KEY"), codes.toString());
    assertTrue(codes.contains("ORDER_REQUIRED"));
    assertTrue(codes.contains("ORDER_NOT_ALLOWED"));
  }
}
