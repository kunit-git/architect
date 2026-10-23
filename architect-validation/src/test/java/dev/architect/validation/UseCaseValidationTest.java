package dev.architect.validation;

import static dev.architect.testkit.ShopModel.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.*;
import dev.architect.testkit.ShopModel;
import java.util.*;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.Test;

/** Use case structural and semantic rules (ADR 0008). */
class UseCaseValidationTest {
  private static final Extensions NONE = Extensions.NONE;

  private static List<Diagnostic> validate(UnaryOperator<ModelSnapshot.Builder> edit) {
    return ModelValidator.validate(edit.apply(ShopModel.snapshot().edit()).build());
  }

  private static List<String> codes(UnaryOperator<ModelSnapshot.Builder> edit) {
    return validate(edit).stream().map(Diagnostic::code).toList();
  }

  @Test
  void anExtendMayOnlyNameAnExtensionPointOfTheExtendedCase() {
    var foreign = UUID.randomUUID();
    var findings =
        validate(
            b ->
                b.put(new ExtensionPoint(foreign, PAY, "confirm", "", NONE))
                    .put(
                        new Extend(
                            VOUCHER_EXTEND,
                            APPLY_VOUCHER,
                            PLACE_ORDER,
                            foreign,
                            "voucher code entered",
                            "",
                            NONE)));
    assertEquals(
        List.of("EXTENSION_POINT_OUT_OF_SCOPE"), findings.stream().map(Diagnostic::code).toList());
    assertTrue(ModelValidator.isStructural(findings.getFirst()));
    assertEquals(List.of(VOUCHER_EXTEND, foreign), findings.getFirst().ids());
    // The point moved to another use case (for example by a merge) breaks the extend too.
    assertEquals(
        List.of("EXTENSION_POINT_OUT_OF_SCOPE"),
        codes(b -> b.put(new ExtensionPoint(PAYMENT_POINT, PAY, "payment", "", NONE))));
  }

  @Test
  void referencesAndOwnersOfTheNewKindsAreChecked() {
    assertEquals(
        List.of("INVALID_REFERENCE_KIND"),
        codes(b -> b.put(new Include(UUID.randomUUID(), PLACE_ORDER, CUSTOMER, "", NONE))));
    assertEquals(
        List.of("INVALID_REFERENCE_KIND"),
        codes(
            b -> b.put(new Extend(VOUCHER_EXTEND, APPLY_VOUCHER, PLACE_ORDER, PAY, "", "", NONE))));
    assertEquals(
        List.of("INVALID_OWNER_KIND"),
        codes(
            b ->
                b.put(
                    new UmlActor(CUSTOMER, SHOP, "Customer", Visibility.PUBLIC, false, "", NONE))));
    assertEquals(
        List.of("INVALID_OWNER_KIND"),
        codes(b -> b.put(new ExtensionPoint(UUID.randomUUID(), CUSTOMER, "on actor", "", NONE))));
    var dangling = UUID.randomUUID();
    assertEquals(
        List.of("DANGLING_REFERENCE"),
        codes(
            b ->
                b.put(
                    new Extend(
                        VOUCHER_EXTEND, APPLY_VOUCHER, PLACE_ORDER, dangling, "", "", NONE))));
    // Edge views of include and extend must show their ends in direction.
    assertEquals(
        List.of("EDGE_ENDPOINT_MISMATCH"),
        codes(
            b ->
                b.put(
                    new DiagramEdge(
                        Ids("shop:edge:u/include"),
                        USE_CASE_DIAGRAM,
                        PAY_INCLUDE,
                        Ids("shop:node:u/Pay"),
                        Ids("shop:node:u/PlaceOrder"),
                        List.of(),
                        Style.DEFAULT,
                        NONE))));
  }

  @Test
  void includeCyclesAndSelfExtensionAreSemanticErrors() {
    var back = UUID.randomUUID();
    var findings = validate(b -> b.put(new Include(back, PAY, PLACE_ORDER, "", NONE)));
    assertEquals(List.of("INCLUDE_CYCLE"), findings.stream().map(Diagnostic::code).toList());
    assertEquals(Severity.ERROR, findings.getFirst().severity());
    assertFalse(ModelValidator.isStructural(findings.getFirst()));
    assertEquals(
        new TreeSet<>(List.of(PAY, PLACE_ORDER)), new TreeSet<>(findings.getFirst().ids()));
    assertEquals(
        List.of("INCLUDE_CYCLE"),
        codes(b -> b.put(new Include(UUID.randomUUID(), BROWSE, BROWSE, "", NONE))));
    var self = UUID.randomUUID();
    assertEquals(
        List.of("SELF_EXTEND"),
        codes(b -> b.put(new Extend(self, BROWSE, BROWSE, null, "", "", NONE))));
  }

  @Test
  void actorsMayOnlyBeAssociatedWithUseCasesClassesAndComponents() {
    var ok = UUID.randomUUID();
    var toInterface = UUID.randomUUID();
    var betweenActors = UUID.randomUUID();
    var findings =
        validate(
            b ->
                b.put(association(ok, CUSTOMER, ORDER))
                    .put(association(toInterface, I_ORDERS, CUSTOMER))
                    .put(association(betweenActors, CUSTOMER, PAYMENT_PROVIDER)));
    assertEquals(
        List.of("INVALID_ACTOR_ASSOCIATION", "INVALID_ACTOR_ASSOCIATION"),
        findings.stream().map(Diagnostic::code).toList());
    assertTrue(findings.stream().allMatch(d -> d.severity() == Severity.WARNING));
    assertEquals(
        Set.of(toInterface, betweenActors),
        Set.of(findings.get(0).ids().getFirst(), findings.get(1).ids().getFirst()));
  }

  private static UUID Ids(String label) {
    return dev.architect.testkit.Ids.of(label);
  }

  private static Association association(UUID id, UUID end0, UUID end1) {
    return new Association(
        id,
        REQUIREMENTS,
        "",
        List.of(
            new AssociationEnd(
                UUID.randomUUID(), end0, "", Multiplicity.ONE, Aggregation.NONE, false),
            new AssociationEnd(
                UUID.randomUUID(), end1, "", Multiplicity.ONE, Aggregation.NONE, false)),
        "",
        NONE);
  }
}
