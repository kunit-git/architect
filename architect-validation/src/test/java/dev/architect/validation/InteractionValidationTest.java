package dev.architect.validation;

import static dev.architect.testkit.ShopModel.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.*;
import dev.architect.testkit.Ids;
import dev.architect.testkit.ShopModel;
import java.util.*;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.Test;

/** Interaction rules (ADR 0008 §11). */
class InteractionValidationTest {
  private static final Extensions NONE = Extensions.NONE;
  private static final UUID CREATE = Ids.of("shop:message:Checkout.create");
  private static final UUID STATUS = Ids.of("shop:message:Checkout.status");

  private static List<Diagnostic> validate(UnaryOperator<ModelSnapshot.Builder> edit) {
    return ModelValidator.validate(edit.apply(ShopModel.snapshot().edit()).build());
  }

  private static List<String> codes(UnaryOperator<ModelSnapshot.Builder> edit) {
    return validate(edit).stream().map(Diagnostic::code).sorted().toList();
  }

  /**
   * A message among the fragments of {@code owner}, ordered by {@code key} (one digit or letter).
   */
  private static Message message(
      UUID owner, String key, MessageSort sort, UUID source, UUID target) {
    return new Message(
        UUID.randomUUID(), source, owner, new OrderKey(key), "m" + key, sort, target, "", NONE);
  }

  private static Message order(Message m, String key) {
    return (Message) ElementProperties.withOrder(m, new OrderKey(key));
  }

  @Test
  void aSequenceDiagramCannotShowMoreThanOneInteraction() {
    var other =
        new UmlInteraction(UUID.randomUUID(), DOMAIN, "Refund", Visibility.PUBLIC, "", NONE);
    var clerk = new Lifeline(UUID.randomUUID(), other.id(), "clerk", null, null, "", NONE);
    var view =
        new DiagramNode(
            UUID.randomUUID(),
            SEQUENCE_DIAGRAM,
            clerk.id(),
            null,
            java.math.BigDecimal.ZERO,
            java.math.BigDecimal.ZERO,
            java.math.BigDecimal.TEN,
            java.math.BigDecimal.TEN,
            Style.DEFAULT,
            NONE);
    var findings = validate(b -> b.put(other).put(clerk).put(view));
    assertEquals(
        List.of("SEQUENCE_INTERACTION_MISMATCH"), findings.stream().map(Diagnostic::code).toList());
    assertTrue(ModelValidator.isStructural(findings.getFirst()));
  }

  @Test
  void theSampleInteractionHasNoFindings() {
    assertEquals(List.of(), ModelValidator.validate(ShopModel.snapshot()));
  }

  @Test
  void messageEndsAreLifelinesOfTheirInteraction() {
    var other =
        new UmlInteraction(UUID.randomUUID(), DOMAIN, "Refund", Visibility.PUBLIC, "", NONE);
    var clerk = new Lifeline(UUID.randomUUID(), other.id(), "clerk", null, null, "", NONE);
    var findings =
        validate(
            b ->
                b.put(other)
                    .put(clerk)
                    .put(
                        message(
                            PAID_OPERAND,
                            "z",
                            MessageSort.ASYNCH_CALL,
                            SERVICE_LIFELINE,
                            clerk.id())));
    assertEquals(List.of("MESSAGE_OUT_OF_SCOPE"), findings.stream().map(Diagnostic::code).toList());
    assertTrue(ModelValidator.isStructural(findings.getFirst()));
    assertTrue(
        findings
            .getFirst()
            .message()
            .contains("'clerk', which is not a lifeline of that interaction"),
        findings.getFirst().message());
    // Wrong kinds are reference findings, not scope findings.
    assertEquals(
        List.of("INVALID_REFERENCE_KIND"),
        codes(
            b ->
                b.put(message(CHECKOUT, "z", MessageSort.SYNCH_CALL, SERVICE_LIFELINE, CHECKOUT))));
  }

  @Test
  void combinedFragmentsHaveTheirOperands() {
    var empty =
        new CombinedFragment(
            UUID.randomUUID(), CHECKOUT, new OrderKey("y"), InteractionOperator.PAR, "", NONE);
    assertEquals(List.of("COMBINED_FRAGMENT_WITHOUT_OPERAND"), codes(b -> b.put(empty)));
    var loop =
        new CombinedFragment(
            UUID.randomUUID(), CHECKOUT, new OrderKey("y"), InteractionOperator.LOOP, "", NONE);
    var findings =
        validate(
            b ->
                b.put(loop)
                    .put(
                        new InteractionOperand(
                            UUID.randomUUID(), loop.id(), new OrderKey("1"), "", "", NONE))
                    .put(
                        new InteractionOperand(
                            UUID.randomUUID(), loop.id(), new OrderKey("2"), "", "", NONE)));
    assertEquals(
        List.of("INVALID_OPERAND_COUNT"), findings.stream().map(Diagnostic::code).toList());
    assertEquals(Severity.ERROR, findings.getFirst().severity());
    assertEquals(3, findings.getFirst().ids().size());
    // An alt fragment may have any number of operands.
    assertEquals(
        List.of(),
        codes(
            b ->
                b.put(
                    new InteractionOperand(
                        UUID.randomUUID(), PAYMENT_ALT, new OrderKey("3"), "", "", NONE))));
  }

  @Test
  void aCreatedLifelineTakesPartInNoEarlierMessage() {
    var model = ShopModel.snapshot();
    var create = (Message) model.elements().get(CREATE);
    // The order is created after the alt fragment that confirms or deletes it.
    var findings = validate(b -> b.put(order(create, "z")));
    assertEquals(
        List.of("MESSAGE_BEFORE_CREATION", "MESSAGE_BEFORE_CREATION"),
        findings.stream().map(Diagnostic::code).toList());
    assertTrue(findings.getFirst().message().contains("'order : Order'"));
    // A lifeline cannot create itself, and is created once.
    assertEquals(
        List.of("MESSAGE_BEFORE_CREATION"),
        codes(
            b ->
                b.put(
                    message(
                        CHECKOUT,
                        "1",
                        MessageSort.CREATE_MESSAGE,
                        ORDER_LIFELINE,
                        ORDER_LIFELINE))));
    assertEquals(
        List.of("MULTIPLE_CREATE_MESSAGES"),
        codes(
            b ->
                b.put(
                    message(
                        CHECKOUT,
                        "z",
                        MessageSort.CREATE_MESSAGE,
                        SERVICE_LIFELINE,
                        ORDER_LIFELINE))));
  }

  @Test
  void aDeletedLifelineTakesPartInNoLaterMessageOnEveryPath() {
    // The alt fragment may or may not delete the order: a later message to it is not an error.
    var later = message(CHECKOUT, "z", MessageSort.ASYNCH_CALL, SERVICE_LIFELINE, ORDER_LIFELINE);
    assertEquals(List.of(), codes(b -> b.put(later)));
    // Deleting it in every operand, or outside the fragment, is definite.
    var deleteToo =
        message(PAID_OPERAND, "z", MessageSort.DELETE_MESSAGE, SERVICE_LIFELINE, ORDER_LIFELINE);
    // An alt may still take no operand at all, so even deleting in each operand is not definite.
    assertEquals(List.of(), codes(b -> b.put(later).put(deleteToo)));
    var delete =
        message(CHECKOUT, "y", MessageSort.DELETE_MESSAGE, SERVICE_LIFELINE, ORDER_LIFELINE);
    var findings = validate(b -> b.put(delete).put(later));
    assertEquals(
        List.of("MESSAGE_AFTER_DESTRUCTION"), findings.stream().map(Diagnostic::code).toList());
    assertTrue(findings.getFirst().ids().containsAll(List.of(later.id(), ORDER_LIFELINE)));
    // Every parallel operand finishes before the continuation.
    var par =
        new CombinedFragment(
            UUID.randomUUID(), CHECKOUT, new OrderKey("x"), InteractionOperator.PAR, "", NONE);
    var first =
        new InteractionOperand(UUID.randomUUID(), par.id(), new OrderKey("1"), "", "", NONE);
    assertEquals(
        List.of("MESSAGE_AFTER_DESTRUCTION"),
        codes(
            b ->
                b.put(par)
                    .put(first)
                    .put(
                        message(
                            first.id(),
                            "1",
                            MessageSort.DELETE_MESSAGE,
                            SERVICE_LIFELINE,
                            ORDER_LIFELINE))
                    .put(later)));
  }

  @Test
  void parallelLifetimesDoNotDependOnOperandDisplayOrder() {
    var model = ShopModel.snapshot();
    var fragment = (CombinedFragment) model.elements().get(PAYMENT_ALT);
    var confirm = (Message) model.elements().get(Ids.of("shop:message:Checkout.confirm"));
    var delete = (Message) model.elements().get(Ids.of("shop:message:Checkout.delete"));
    var parallel =
        model
            .edit()
            .put(ElementProperties.with(fragment, "interactionOperator", InteractionOperator.PAR))
            .put(ElementProperties.with(delete, "enclosingId", PAID_OPERAND))
            .put(ElementProperties.with(confirm, "enclosingId", DECLINED_OPERAND))
            .build();
    assertEquals(List.of(), ModelValidator.validate(parallel));
    var first = (InteractionOperand) model.elements().get(PAID_OPERAND);
    var second = (InteractionOperand) model.elements().get(DECLINED_OPERAND);
    var swapped =
        parallel
            .edit()
            .put(ElementProperties.withOrder(first, second.order()))
            .put(ElementProperties.withOrder(second, first.order()))
            .build();
    assertEquals(List.of(), ModelValidator.validate(swapped));
    // All operands finish before the continuation; the deletion is then definite.
    var after = message(CHECKOUT, "z", MessageSort.ASYNCH_CALL, SERVICE_LIFELINE, ORDER_LIFELINE);
    assertEquals(
        List.of("MESSAGE_AFTER_DESTRUCTION"),
        ModelValidator.validate(parallel.edit().put(after).build()).stream()
            .map(Diagnostic::code)
            .toList());
    // A create in another parallel operand may run before this operand's message.
    var create = (Message) model.elements().get(CREATE);
    var creating =
        parallel
            .edit()
            .removeElement(delete.id())
            .removeView(Ids.of("shop:edge:q/" + delete.id()))
            .put(ElementProperties.with(create, "enclosingId", PAID_OPERAND))
            .build();
    assertEquals(List.of(), ModelValidator.validate(creating));
  }

  @Test
  void alternativeRepliesEachSeeTheIncomingCall() {
    var model = ShopModel.snapshot();
    var status = (Message) model.elements().get(STATUS);
    var other =
        message(DECLINED_OPERAND, "z", MessageSort.REPLY, SERVICE_LIFELINE, CUSTOMER_LIFELINE);
    var branched =
        model
            .edit()
            .put(ElementProperties.with(status, "enclosingId", PAID_OPERAND))
            .put(other)
            .build();
    assertEquals(List.of(), ModelValidator.validate(branched));
    // Two replies on the same path still consume the call only once.
    var duplicate =
        message(PAID_OPERAND, "z", MessageSort.REPLY, SERVICE_LIFELINE, CUSTOMER_LIFELINE);
    var findings = ModelValidator.validate(branched.edit().put(duplicate).build());
    assertEquals(List.of("REPLY_WITHOUT_CALL"), findings.stream().map(Diagnostic::code).toList());
    assertEquals(List.of(duplicate.id()), findings.getFirst().ids());
  }

  @Test
  void possibleCallsJoinAcrossAlternativesAndParallelOperands() {
    var model = ShopModel.snapshot();
    var call =
        message(PAID_OPERAND, "z", MessageSort.SYNCH_CALL, SERVICE_LIFELINE, GATEWAY_LIFELINE);
    var reply = message(CHECKOUT, "y", MessageSort.REPLY, GATEWAY_LIFELINE, SERVICE_LIFELINE);
    var secondReply = message(CHECKOUT, "z", MessageSort.REPLY, GATEWAY_LIFELINE, SERVICE_LIFELINE);
    var branched = model.edit().put(call).put(reply).build();
    assertEquals(List.of(), ModelValidator.validate(branched));
    var findings = ModelValidator.validate(branched.edit().put(secondReply).build());
    assertEquals(List.of("REPLY_WITHOUT_CALL"), findings.stream().map(Diagnostic::code).toList());
    assertEquals(List.of(secondReply.id()), findings.getFirst().ids());
    // Sibling parallel calls may precede a reply, regardless of operand display order.
    var fragment = model.elements().get(PAYMENT_ALT);
    var parallel =
        model
            .edit()
            .put(ElementProperties.with(fragment, "interactionOperator", InteractionOperator.PAR))
            .put(ElementProperties.with(call, "enclosingId", DECLINED_OPERAND))
            .put(ElementProperties.with(reply, "enclosingId", PAID_OPERAND))
            .build();
    assertEquals(List.of(), ModelValidator.validate(parallel));
  }

  @Test
  void repliesAnswerUnansweredSynchronousCalls() {
    var model = ShopModel.snapshot();
    var status = (Message) model.elements().get(STATUS);
    // A second answer to the customer's call is a warning.
    var findings =
        validate(
            b ->
                b.put(
                    message(
                        CHECKOUT, "z", MessageSort.REPLY, SERVICE_LIFELINE, CUSTOMER_LIFELINE)));
    assertEquals(List.of("REPLY_WITHOUT_CALL"), findings.stream().map(Diagnostic::code).toList());
    assertEquals(Severity.WARNING, findings.getFirst().severity());
    // Moved ahead of the call it answers, the final reply answers nothing.
    assertEquals(List.of("REPLY_WITHOUT_CALL"), codes(b -> b.put(order(status, "4"))));
    // Asynchronous calls expect no reply.
    assertEquals(
        List.of("REPLY_WITHOUT_CALL"),
        codes(
            b ->
                b.put(
                    message(
                        PAID_OPERAND, "z", MessageSort.REPLY, ORDER_LIFELINE, SERVICE_LIFELINE))));
  }
}
