package dev.architect.validation;

import static dev.architect.testkit.ShopModel.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.*;
import dev.architect.testkit.ShopModel;
import java.util.*;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.Test;

/** State machine rules (ADR 0008 §10). */
class StateMachineValidationTest {
  private static final Extensions NONE = Extensions.NONE;

  private static List<Diagnostic> validate(UnaryOperator<ModelSnapshot.Builder> edit) {
    return ModelValidator.validate(edit.apply(ShopModel.snapshot().edit()).build());
  }

  private static List<String> codes(UnaryOperator<ModelSnapshot.Builder> edit) {
    return validate(edit).stream().map(Diagnostic::code).sorted().toList();
  }

  private static Transition transition(UUID region, UUID source, UUID target, String trigger) {
    return new Transition(UUID.randomUUID(), region, "", source, target, trigger, "", "", "", NONE);
  }

  private static Pseudostate pseudostate(PseudostateKind kind) {
    return new Pseudostate(UUID.randomUUID(), LIFECYCLE_REGION, "", kind, "", NONE);
  }

  @Test
  void theSampleStateMachineHasNoFindings() {
    assertEquals(List.of(), ModelValidator.validate(ShopModel.snapshot()));
  }

  @Test
  void ownersEndsAndScopesAreStructural() {
    var other =
        new UmlStateMachine(UUID.randomUUID(), DOMAIN, "Other", Visibility.PUBLIC, "", NONE);
    var region = new Region(UUID.randomUUID(), other.id(), "", "", NONE);
    var foreign = new UmlState(UUID.randomUUID(), region.id(), "Foreign", "", "", "", "", NONE);
    var findings =
        validate(
            b ->
                b.put(other)
                    .put(region)
                    .put(foreign)
                    .put(transition(LIFECYCLE_REGION, PAID, foreign.id(), "")));
    assertEquals(
        List.of("TRANSITION_OUT_OF_SCOPE"), findings.stream().map(Diagnostic::code).toList());
    assertTrue(ModelValidator.isStructural(findings.getFirst()));
    assertTrue(
        findings
            .getFirst()
            .message()
            .contains("'Foreign', which is not a vertex of that state machine"),
        findings.getFirst().message());
    assertEquals(
        List.of("INVALID_OWNER_KIND"),
        codes(
            b ->
                b.put(
                    new UmlState(
                        UUID.randomUUID(), ORDER_LIFECYCLE, "Loose", "", "", "", "", NONE))));
    assertEquals(
        List.of("INVALID_OWNER_KIND"),
        codes(b -> b.put(new Region(UUID.randomUUID(), DOMAIN, "", "", NONE))));
    assertEquals(
        List.of("INVALID_REFERENCE_KIND"),
        codes(b -> b.put(transition(LIFECYCLE_REGION, PAID, SHIPPING_REGION, ""))));
    // A region nested in a state of its own region is an ownership cycle.
    assertTrue(
        codes(b -> b.put(new Region(SHIPPING_REGION, PACKING, "", "", NONE)))
            .contains("OWNERSHIP_CYCLE"));
    // Unnamed vertices and regions are not duplicate names; two named states are.
    assertEquals(
        List.of(),
        codes(
            b ->
                b.put(new Region(UUID.randomUUID(), SHIPPING, "", "", NONE))
                    .put(new FinalState(UUID.randomUUID(), LIFECYCLE_REGION, "", "", NONE))));
    assertEquals(
        List.of("DUPLICATE_NAME"),
        codes(
            b ->
                b.put(
                    new UmlState(
                        UUID.randomUUID(), LIFECYCLE_REGION, "Paid", "", "", "", "", NONE))));
  }

  @Test
  void initialPseudostatesFollowUml() {
    var second = pseudostate(PseudostateKind.INITIAL);
    var findings =
        validate(
            b ->
                b.put(second)
                    .put(transition(LIFECYCLE_REGION, PAID, ORDER_INITIAL, ""))
                    .put(transition(LIFECYCLE_REGION, second.id(), PAID, ""))
                    .put(transition(LIFECYCLE_REGION, second.id(), SHIPPING, "")));
    assertEquals(
        List.of(
            "INVALID_INITIAL_PSEUDOSTATE",
            "INVALID_INITIAL_PSEUDOSTATE",
            "MULTIPLE_INITIAL_PSEUDOSTATES"),
        findings.stream().map(Diagnostic::code).sorted().toList());
    assertTrue(findings.stream().allMatch(d -> d.severity() == Severity.ERROR));
    assertTrue(findings.stream().noneMatch(ModelValidator::isStructural));
    var messages = findings.stream().map(Diagnostic::message).toList();
    assertTrue(
        messages.contains("Initial pseudostate has incoming transitions"), messages.toString());
    assertTrue(
        messages.contains("Initial pseudostate has 2 outgoing transitions; at most one"),
        messages.toString());
    // The one transition from an initial pseudostate has no guard.
    assertEquals(
        List.of("INVALID_INITIAL_PSEUDOSTATE"),
        codes(
            b ->
                b.put(
                    new Transition(
                        of("shop:transition:initial-created"),
                        LIFECYCLE_REGION,
                        "",
                        ORDER_INITIAL,
                        CREATED,
                        "",
                        "first",
                        "",
                        "",
                        NONE))));
  }

  @Test
  void finalStatesForksJoinsHistoryAndPseudostateTriggersFollowUml() {
    var fork = pseudostate(PseudostateKind.FORK);
    var join = pseudostate(PseudostateKind.JOIN);
    var history = pseudostate(PseudostateKind.SHALLOW_HISTORY);
    var choice = pseudostate(PseudostateKind.CHOICE);
    var findings =
        validate(
            b ->
                b.put(fork)
                    .put(join)
                    .put(history)
                    .put(choice)
                    .put(transition(LIFECYCLE_REGION, ORDER_CLOSED, PAID, ""))
                    .put(transition(LIFECYCLE_REGION, CREATED, fork.id(), ""))
                    .put(transition(LIFECYCLE_REGION, PAID, fork.id(), ""))
                    .put(transition(LIFECYCLE_REGION, join.id(), PAID, ""))
                    .put(transition(LIFECYCLE_REGION, join.id(), SHIPPING, ""))
                    .put(transition(LIFECYCLE_REGION, history.id(), PAID, ""))
                    .put(transition(LIFECYCLE_REGION, history.id(), CREATED, ""))
                    .put(transition(LIFECYCLE_REGION, choice.id(), PAID, "timeout")));
    assertEquals(
        List.of(
            "FINAL_STATE_OUTGOING",
            "INVALID_PSEUDOSTATE_TRANSITIONS",
            "INVALID_PSEUDOSTATE_TRANSITIONS",
            "INVALID_PSEUDOSTATE_TRANSITIONS",
            "TRIGGER_ON_PSEUDOSTATE_TRANSITION"),
        findings.stream().map(Diagnostic::code).sorted().toList());
    assertTrue(findings.stream().allMatch(d -> d.severity() == Severity.ERROR));
    var messages = findings.stream().map(Diagnostic::message).toList();
    assertTrue(
        messages.contains("Fork has 2 incoming transitions; at most one"), messages.toString());
    assertTrue(
        messages.contains("Shallow history has 2 outgoing transitions; at most one"),
        messages.toString());
  }

  @Test
  void aStateMachineWithoutARegionIsReported() {
    var empty =
        new UmlStateMachine(UUID.randomUUID(), DOMAIN, "Empty", Visibility.PUBLIC, "", NONE);
    var findings = validate(b -> b.put(empty));
    assertEquals(
        List.of("STATE_MACHINE_WITHOUT_REGION"), findings.stream().map(Diagnostic::code).toList());
    assertEquals(Severity.WARNING, findings.getFirst().severity());
  }

  @Test
  void orphanedInitialPseudostatesStillProduceStructuralDiagnostics() {
    for (var owner : List.of(UUID.randomUUID(), DOMAIN)) {
      var b = ShopModel.snapshot().edit();
      for (int i = 0; i < 2; i++)
        b.put(new Pseudostate(UUID.randomUUID(), owner, "", PseudostateKind.INITIAL, "", NONE));
      var model = b.build();
      assertEquals(ModelValidator.validateStructure(model), ModelValidator.validate(model));
      assertEquals(List.of(), ModelValidator.validateSemantics(model));
      assertEquals(2, ModelValidator.validate(model).size());
    }
  }

  @Test
  void transitionsEnteringAJoinHaveNeitherTriggerNorGuard() {
    var join = pseudostate(PseudostateKind.JOIN);
    for (var trigger : List.of("", "done"))
      for (var guard : List.of("", "ready")) {
        var t =
            new Transition(
                UUID.randomUUID(),
                LIFECYCLE_REGION,
                "",
                PAID,
                join.id(),
                trigger,
                guard,
                "notify",
                "",
                NONE);
        var findings = validate(b -> b.put(join).put(t));
        if (trigger.isEmpty() && guard.isEmpty()) assertEquals(List.of(), findings);
        else {
          assertEquals(
              List.of("INVALID_JOIN_TRANSITION"), findings.stream().map(Diagnostic::code).toList());
          assertEquals(Severity.ERROR, findings.getFirst().severity());
          assertFalse(ModelValidator.isStructural(findings.getFirst()));
        }
      }
  }

  private static UUID of(String name) {
    return dev.architect.testkit.Ids.of(name);
  }
}
