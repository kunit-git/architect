package dev.architect.validation;

import static dev.architect.testkit.ShopModel.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.*;
import dev.architect.testkit.ShopModel;
import java.util.*;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.Test;

/** Connector scope, usage targets and interface checks (ADR 0006). */
class ComponentValidationTest {
  private static final Extensions NONE = Extensions.NONE;

  private static List<Diagnostic> validate(UnaryOperator<ModelSnapshot.Builder> edit) {
    return ModelValidator.validate(edit.apply(ShopModel.snapshot().edit()).build());
  }

  private static List<String> codes(UnaryOperator<ModelSnapshot.Builder> edit) {
    return validate(edit).stream().map(Diagnostic::code).toList();
  }

  @Test
  void theSampleProjectIsValid() {
    assertEquals(List.of(), ModelValidator.validate(ShopModel.snapshot()));
  }

  @Test
  void connectorEndsMustBePortsOrPartsOfTheOwner() {
    var outside = UUID.randomUUID();
    var outsidePort = UUID.randomUUID();
    var bad = UUID.randomUUID();
    var findings =
        validate(
            b ->
                b.put(
                        new UmlComponent(
                            outside, COMPONENTS, "Outside", Visibility.PUBLIC, false, "", NONE))
                    .put(
                        new UmlPort(
                            outsidePort,
                            outside,
                            "o",
                            Visibility.PUBLIC,
                            null,
                            Multiplicity.ONE,
                            "",
                            NONE))
                    .put(new Connector(bad, SHOP, "", ORDER_SERVICE, outsidePort, "", NONE)));
    assertEquals(
        List.of("CONNECTOR_END_OUT_OF_SCOPE"), findings.stream().map(Diagnostic::code).toList());
    assertTrue(ModelValidator.isStructural(findings.getFirst()));
    assertTrue(findings.getFirst().ids().containsAll(List.of(bad, outsidePort)));
    // A part moved out of the component (for example by a merge) breaks its connectors.
    var moved =
        codes(
            b ->
                b.put(
                    ElementEdits.moved(
                        ShopModel.snapshot().elements().get(INVENTORY), COMPONENTS)));
    assertEquals(List.of("CONNECTOR_END_OUT_OF_SCOPE"), moved);
  }

  @Test
  void aConnectorJoinsTwoDifferentEndsNotBothOnTheBoundary() {
    var secondPort = UUID.randomUUID();
    assertEquals(
        List.of("INVALID_CONNECTOR"),
        codes(
            b ->
                b.put(
                        new UmlPort(
                            secondPort,
                            SHOP,
                            "admin",
                            Visibility.PUBLIC,
                            null,
                            Multiplicity.ONE,
                            "",
                            NONE))
                    .put(
                        new Connector(
                            UUID.randomUUID(), SHOP, "", API_PORT, secondPort, "", NONE))));
    assertEquals(
        List.of("INVALID_CONNECTOR"),
        codes(
            b ->
                b.put(
                    new Connector(
                        UUID.randomUUID(), SHOP, "", ORDER_SERVICE, ORDER_SERVICE, "", NONE))));
  }

  @Test
  void ownersAndReferenceKindsOfUsagesAndConnectorsAreChecked() {
    assertEquals(
        List.of("INVALID_REFERENCE_KIND"),
        codes(b -> b.put(new Usage(UUID.randomUUID(), ORDER_SERVICE, ORDER, "", NONE))));
    assertEquals(
        List.of("INVALID_OWNER_KIND"),
        codes(b -> b.put(new Usage(UUID.randomUUID(), INTERFACES, I_ORDERS, "", NONE))));
    assertEquals(
        List.of("INVALID_OWNER_KIND"),
        codes(
            b ->
                b.put(
                    new Connector(
                        UUID.randomUUID(), COMPONENTS, "", ORDER_SERVICE, INVENTORY, "", NONE))));
    assertEquals(
        List.of("INVALID_REFERENCE_KIND"),
        codes(
            b ->
                b.put(
                    new Connector(
                        UUID.randomUUID(), SHOP, "", ORDER_SERVICE, I_ORDERS, "", NONE))));
  }

  @Test
  void interfaceMismatchesAndRedundantInterfacesAreSemanticWarnings() {
    var mismatch =
        validate(
            b ->
                b.put(
                    new Connector(
                        UUID.randomUUID(), SHOP, "", PAYMENT_GATEWAY, INVENTORY, "", NONE)));
    assertEquals(
        List.of("CONNECTOR_INTERFACE_MISMATCH"), mismatch.stream().map(Diagnostic::code).toList());
    assertFalse(mismatch.getFirst().isError());
    assertFalse(ModelValidator.isStructural(mismatch.getFirst()));
    var redundant =
        validate(b -> b.put(new Usage(UUID.randomUUID(), INVENTORY, I_INVENTORY, "", NONE)));
    assertEquals(List.of("REDUNDANT_INTERFACE"), redundant.stream().map(Diagnostic::code).toList());
    assertFalse(redundant.getFirst().isError());
  }

  @Test
  void connectorEdgesMayBeDrawnEitherWay() {
    var reversed =
        ShopModel.snapshot().edges().values().stream()
            .filter(e -> e.elementId().equals(PAYMENT_ASSEMBLY))
            .findFirst()
            .orElseThrow();
    assertEquals(
        List.of(),
        codes(
            b ->
                b.put(
                    new DiagramEdge(
                        reversed.id(),
                        reversed.diagramId(),
                        reversed.elementId(),
                        reversed.targetId(),
                        reversed.sourceId(),
                        List.of(),
                        Style.DEFAULT,
                        NONE))));
  }
}
