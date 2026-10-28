package dev.architect.profile.uml;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.OrderKey;
import dev.architect.model.generic.Item;
import dev.architect.testkit.Ids;
import java.util.*;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.Test;

/**
 * Milestone 4c evidence for UML clause 17 (UB-S8): message signatures and arguments, lost and found
 * messages, gates, interaction uses, state invariants, continuations, general orderings, execution
 * specifications and interaction constraints. The constraints are rules or checks; the queries are
 * {@link UmlInteractions}.
 */
class UmlInteractionsTest {
  static final UUID MODEL = Ids.of("interactions:model");
  static final OrderKey K1 = new OrderKey("G");
  static final OrderKey K2 = new OrderKey("M");
  static final OrderKey K3 = new OrderKey("S");
  static final OrderKey K4 = new OrderKey("V");
  static final OrderKey K5 = new OrderKey("Y");
  static final OrderKey K6 = new OrderKey("b");

  private static UUID id(String label) {
    return Ids.of("interactions:" + label);
  }

  /**
   * Shop's interaction Checkout (parameter amount): shop calls Bank::charge(amount) and bank
   * replies; an alt fragment's first operand, guarded [ok], pings the bank, the second ends in a
   * continuation; bank's invariant holds, Checkout uses Audit on shop, the charge's reception is
   * ordered before the ping, and bank executes from the call to the reply.
   */
  static UmlModels base() {
    return UmlModels.create(MODEL, "Shop")
        .add(id("integer"), MODEL, "PrimitiveType", "name", "Integer")
        .add(id("boolean"), MODEL, "PrimitiveType", "name", "Boolean")
        .add(id("shop"), MODEL, "Class", "name", "Shop")
        .add(id("total"), id("shop"), "Property", K1, "name", "total", "type", id("integer"))
        .add(id("bank"), MODEL, "Class", "name", "Bank")
        .add(id("charge"), id("bank"), "Operation", K1, "name", "charge")
        .add(id("charge-x"), id("charge"), "Parameter", K1, "name", "x", "type", id("integer"))
        .add(
            id("charge-r"),
            id("charge"),
            "Parameter",
            K2,
            "direction",
            "return",
            "type",
            id("boolean"))
        .add(id("ping"), MODEL, "Signal", "name", "Ping")
        .add(id("ping-n"), id("ping"), "Property", K1, "name", "n", "type", id("integer"))
        .add(id("audit"), id("shop"), "Interaction", "name", "Audit")
        .add(id("audit-shop"), id("audit"), "Lifeline", "name", "shop", "type", id("shop"))
        .add(id("checkout"), id("shop"), "Interaction", "name", "Checkout")
        .add(id("amount"), id("checkout"), "Parameter", K1, "name", "amount", "type", id("integer"))
        .add(id("l-shop"), id("checkout"), "Lifeline", "name", "shop", "type", id("shop"))
        .add(id("l-bank"), id("checkout"), "Lifeline", "name", "bank", "type", id("bank"))
        .add(
            id("m-charge"),
            id("l-shop"),
            "Message",
            K1,
            "name",
            "charge",
            "messageSort",
            "synchCall",
            "receiver",
            id("l-bank"),
            "enclosing",
            id("checkout"),
            "signature",
            id("charge"))
        .add(id("m-charge-a"), id("m-charge"), "OpaqueExpression", K1, "body", List.of("amount"))
        .add(
            id("m-reply"),
            id("l-bank"),
            "Message",
            K2,
            "name",
            "charge",
            "messageSort",
            "reply",
            "receiver",
            id("l-shop"),
            "enclosing",
            id("checkout"),
            "signature",
            id("charge"))
        .add(id("m-reply-a"), id("m-reply"), "LiteralBoolean", K1, "value", true)
        .add(id("alt"), id("checkout"), "CombinedFragment", K3, "interactionOperator", "alt")
        .add(id("op1"), id("alt"), "InteractionOperand", K1)
        .add(id("op1-guard"), id("op1"), "InteractionConstraint")
        .part(
            id("op1-guard-spec"),
            id("op1-guard"),
            "specification",
            "OpaqueExpression",
            K1,
            "body",
            List.of("ok"))
        .add(
            id("m-ping"),
            id("l-shop"),
            "Message",
            K1,
            "name",
            "Ping",
            "messageSort",
            "asynchSignal",
            "receiver",
            id("l-bank"),
            "enclosing",
            id("op1"),
            "signature",
            id("ping"))
        .add(id("m-ping-a"), id("m-ping"), "OpaqueExpression", K1, "body", List.of("total"))
        .add(id("op2"), id("alt"), "InteractionOperand", K2)
        .add(
            id("done"),
            id("op2"),
            "Continuation",
            K1,
            "name",
            "done",
            "covered",
            List.of(id("l-shop"), id("l-bank")))
        .add(id("inv"), id("checkout"), "StateInvariant", K4, "covered", id("l-bank"))
        .add(id("inv-c"), id("inv"), "Constraint")
        .add(id("inv-c-spec"), id("inv-c"), "OpaqueExpression", K1, "body", List.of("ready"))
        .add(
            id("use"),
            id("checkout"),
            "InteractionUse",
            K5,
            "refersTo",
            id("audit"),
            "covered",
            List.of(id("l-shop")))
        .add(
            id("order"),
            id("checkout"),
            "GeneralOrdering",
            "before",
            id("m-charge"),
            "after",
            id("m-ping"))
        .add(
            id("exec"),
            id("checkout"),
            "BehaviorExecutionSpecification",
            K6,
            "covered",
            id("l-bank"),
            "start",
            id("m-charge"),
            "finish",
            id("m-reply"));
  }

  static List<String> added(UnaryOperator<UmlModels> edit) {
    return UmlActivitiesTest.added(UmlInteractionsTest::base, edit);
  }

  @Test
  void theBaseModelHasNoFindings() {
    assertEquals(List.of(), UmlActivitiesTest.codes(base().build()));
  }

  @Test
  void messagesGatesAndFragmentsAnswerTheQueries() {
    var s =
        UmlModels.edit(base().build())
            .add(id("g-in"), id("audit"), "Gate", "name", "in")
            .add(
                id("m-lost"),
                id("l-shop"),
                "Message",
                K3,
                "name",
                "log",
                "messageSort",
                "asynchSignal",
                "enclosing",
                id("checkout"))
            .add(
                id("m-found"),
                id("checkout"),
                "Message",
                K4,
                "name",
                "tick",
                "messageSort",
                "asynchSignal",
                "receiver",
                id("l-bank"),
                "enclosing",
                id("checkout"))
            .build();
    var uml = Uml.of(s.environment(), s);
    var i = UmlInteractions.of(uml);
    Function<String, Item> item = l -> s.item(id(l)).orElseThrow();
    assertEquals("complete", i.messageKind(item.apply("m-charge")));
    assertEquals("lost", i.messageKind(item.apply("m-lost")));
    assertEquals("found", i.messageKind(item.apply("m-found")));
    assertTrue(i.isFormal(item.apply("g-in")));
    assertEquals("in", i.getName(item.apply("g-in")));
    assertEquals(Set.of(id("l-shop"), id("l-bank")), i.covered(item.apply("alt")));
    assertEquals(id("checkout"), i.interaction(item.apply("op1-guard")).id());
    assertEquals(
        List.of(item.apply("order")), i.generalOrderings(id("m-charge"), "receive", false));
    assertTrue(i.coveredBy(item.apply("l-bank")).contains(item.apply("inv")));
  }

  @Test
  void signaturesAndArgumentsFitTheMessage() {
    assertEquals(
        List.of("MESSAGE_SIGNATURE"),
        added(b -> b.add(id("m-charge-b"), id("m-charge"), "LiteralInteger", K2, "value", 2)));
    assertEquals(
        List.of("MESSAGE_SIGNATURE"),
        added(
            b ->
                b.add(
                    id("m-charge-a"),
                    id("m-charge"),
                    "OpaqueExpression",
                    K1,
                    "body",
                    List.of("nothing"))));
    // A signal is the signature of an asynchronous signal only.
    assertEquals(
        List.of("MESSAGE_SIGNATURE"),
        added(
            b ->
                b.add(
                    id("m-ping"),
                    id("l-shop"),
                    "Message",
                    K1,
                    "name",
                    "Ping",
                    "messageSort",
                    "asynchCall",
                    "receiver",
                    id("l-bank"),
                    "enclosing",
                    id("op1"),
                    "signature",
                    id("ping"))));
    assertEquals(
        List.of("MESSAGE_RECEIVER_REQUIRED"),
        added(
            b ->
                b.add(
                    id("m-new"),
                    id("l-shop"),
                    "Message",
                    new OrderKey("e"),
                    "messageSort",
                    "createMessage",
                    "enclosing",
                    id("checkout"))));
    assertEquals(
        List.of("LOST_FOUND_MESSAGE"),
        added(
            b ->
                b.add(
                    id("m-found"),
                    id("checkout"),
                    "Message",
                    K3,
                    "name",
                    "tick",
                    "receiver",
                    id("l-bank"),
                    "enclosing",
                    id("op1"))));
  }

  @Test
  void gatesMatchAcrossInteractionUses() {
    UnaryOperator<UmlModels> gates =
        b ->
            b.add(id("g-formal"), id("audit"), "Gate")
                .add(
                    id("m-formal"),
                    id("g-formal"),
                    "Message",
                    K1,
                    "name",
                    "check",
                    "messageSort",
                    "asynchCall",
                    "receiver",
                    id("audit-shop"),
                    "enclosing",
                    id("audit"))
                .add(id("g-actual"), id("use"), "Gate")
                .add(
                    id("m-actual"),
                    id("l-shop"),
                    "Message",
                    new OrderKey("e"),
                    "name",
                    "check",
                    "messageSort",
                    "asynchCall",
                    "receiver",
                    id("g-actual"),
                    "enclosing",
                    id("checkout"));
    assertEquals(List.of(), added(gates));
    assertEquals(
        List.of("GATE_MATCHING", "INTERACTION_USE_MISMATCH"),
        added(
            b ->
                gates
                    .apply(b)
                    .add(
                        id("m-actual"),
                        id("l-shop"),
                        "Message",
                        new OrderKey("e"),
                        "name",
                        "verify",
                        "messageSort",
                        "asynchCall",
                        "receiver",
                        id("g-actual"),
                        "enclosing",
                        id("checkout"))));
  }

  @Test
  void fragmentsCoverWhatUmlRequires() {
    assertEquals(
        List.of("INTERACTION_USE_MISMATCH"),
        added(
            b -> b.add(id("use"), id("checkout"), "InteractionUse", K5, "refersTo", id("audit"))));
    assertEquals(
        List.of("INTERACTION_REFERENCE_MISSING"),
        added(b -> b.add(id("use2"), id("checkout"), "InteractionUse", new OrderKey("e"))));
    assertEquals(
        List.of("CONTINUATION_PLACEMENT"),
        added(
            b ->
                b.add(
                    id("done"),
                    id("op2"),
                    "Continuation",
                    K1,
                    "name",
                    "done",
                    "covered",
                    List.of(id("l-shop")))));
    assertEquals(
        List.of("CONTINUATION_PLACEMENT"),
        added(
            b ->
                b.add(
                    id("late"),
                    id("checkout"),
                    "Continuation",
                    new OrderKey("e"),
                    "name",
                    "late")));
    assertEquals(
        List.of("COMBINED_FRAGMENT_BREAK"),
        added(
            b ->
                b.add(
                        id("brk"),
                        id("checkout"),
                        "CombinedFragment",
                        new OrderKey("e"),
                        "interactionOperator",
                        "break")
                    .add(id("brk-op"), id("brk"), "InteractionOperand", K1)
                    .add(
                        id("m-brk"),
                        id("l-shop"),
                        "Message",
                        K1,
                        "name",
                        "self",
                        "messageSort",
                        "asynchCall",
                        "receiver",
                        id("l-shop"),
                        "enclosing",
                        id("brk-op"))));
    assertEquals(
        List.of("CONSIDER_IGNORE_OPERATOR"),
        added(
            b ->
                b.add(
                    id("alt"),
                    id("checkout"),
                    "CombinedFragment",
                    K3,
                    "interactionOperator",
                    "ignore")));
  }

  @Test
  void orderingsExecutionsAndConstraintsAreConsistent() {
    assertEquals(
        List.of("GENERAL_ORDERING_CYCLE", "GENERAL_ORDERING_CYCLE"),
        added(
            b ->
                b.add(
                    id("back"),
                    id("checkout"),
                    "GeneralOrdering",
                    "before",
                    id("m-ping"),
                    "beforeEnd",
                    "send",
                    "after",
                    id("m-charge"),
                    "afterEnd",
                    "receive")));
    assertEquals(
        List.of("EXECUTION_SAME_LIFELINE"),
        added(
            b ->
                b.add(
                        id("exec"),
                        id("checkout"),
                        "BehaviorExecutionSpecification",
                        new OrderKey("e"),
                        "covered",
                        id("l-shop"),
                        "start",
                        id("m-ping"),
                        "finish",
                        id("m-alone"))
                    .add(
                        id("m-alone"),
                        id("l-bank"),
                        "Message",
                        new OrderKey("d"),
                        "name",
                        "x",
                        "messageSort",
                        "asynchCall",
                        "receiver",
                        id("l-bank"),
                        "enclosing",
                        id("checkout"))));
    assertEquals(
        List.of("INTERACTION_CONSTRAINT_BOUNDS"),
        added(
            b ->
                b.part(
                    id("op1-min"), id("op1-guard"), "minint", "LiteralInteger", K2, "value", 2)));
    assertEquals(
        List.of("LIFELINE_SELECTOR"),
        added(b -> b.add(id("l-sel"), id("l-bank"), "LiteralString", K1, "value", "first")));
  }
}
