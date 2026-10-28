package dev.architect.profile.uml;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.OrderKey;
import dev.architect.model.generic.Item;
import dev.architect.model.generic.Value;
import dev.architect.model.generic.Value.*;
import dev.architect.profiles.model.Snapshot;
import dev.architect.testkit.Ids;
import java.util.*;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.Test;

/**
 * Milestone 4c evidence for UML clause 13: behaviors with parameters and specifications, opaque and
 * function behaviors, events and triggers; states own their entry, do and exit behaviors and
 * transitions their triggers and effect. The constraints are rules or checks; the queries are
 * {@link UmlBehaviors}.
 */
class UmlBehaviorsTest {
  static final UUID MODEL = Ids.of("behaviors:model");
  static final OrderKey FIRST = UmlMetamodelTest.FIRST;
  static final OrderKey SECOND = UmlMetamodelTest.SECOND;

  private static UUID id(String label) {
    return Ids.of("behaviors:" + label);
  }

  private static Many bodies(String... bodies) {
    return new Many(Arrays.stream(bodies).map(b -> (Value) new Text(b)).toList());
  }

  /**
   * Order's operation pay has the method charge; Order's classifier behavior is its lifecycle, in
   * which A (entry / open) goes to B on the signal Paid with the effect notify. The model's events
   * are one of each kind.
   */
  static UmlModels base() {
    return UmlModels.create(MODEL, "Shop")
        .add(id("integer"), MODEL, "PrimitiveType", "name", "Integer")
        .add(
            id("order"),
            MODEL,
            "Class",
            "name",
            "Order",
            "isActive",
            true,
            "classifierBehavior",
            id("lifecycle"))
        .add(id("p"), id("order"), "Port", "name", "p")
        .add(id("pay"), id("order"), "Operation", FIRST, "name", "pay")
        .add(id("amount"), id("pay"), "Parameter", FIRST, "name", "amount", "type", id("integer"))
        .add(
            id("charge"),
            id("order"),
            "OpaqueBehavior",
            "name",
            "charge",
            "specification",
            id("pay"),
            "body",
            bodies("debit(amount)"))
        .add(id("charge-amount"), id("charge"), "Parameter", FIRST, "name", "amount")
        .add(id("lifecycle"), id("order"), "StateMachine", "name", "Lifecycle")
        .add(id("region"), id("lifecycle"), "Region")
        .add(id("a"), id("region"), "State", "name", "A")
        .part(id("open"), id("a"), "entry", "OpaqueBehavior", "body", bodies("open"))
        .add(id("b"), id("region"), "State", "name", "B")
        .add(id("t"), id("a"), "Transition", "target", id("b"))
        .add(id("t-paid"), id("t"), "Trigger", "event", id("paid-event"))
        .add(id("notify"), id("t"), "OpaqueBehavior", "body", bodies("notify"))
        .add(id("paid"), MODEL, "Signal", "name", "Paid")
        .add(id("paid-event"), MODEL, "SignalEvent", "signal", id("paid"))
        .add(id("pay-event"), MODEL, "CallEvent", "operation", id("pay"))
        .add(id("any-event"), MODEL, "AnyReceiveEvent")
        .add(id("change-event"), MODEL, "ChangeEvent")
        .add(
            id("change"),
            id("change-event"),
            "OpaqueExpression",
            FIRST,
            "body",
            bodies("total > 0"))
        .add(id("time-event"), MODEL, "TimeEvent", "isRelative", true)
        .add(id("when"), id("time-event"), "TimeExpression", FIRST)
        .add(id("five"), id("when"), "LiteralInteger", FIRST, "value", 5);
  }

  static List<String> codes(Snapshot s) {
    return UmlNamespacesTest.codes(s);
  }

  static List<String> added(Supplier<UmlModels> before, UnaryOperator<UmlModels> edit) {
    return UmlNamespacesTest.added(before, edit);
  }

  static Value value(Snapshot s, UUID item, String key) {
    return UmlNamespacesTest.value(s, item, key);
  }

  @Test
  void theBaseModelHasNoFindings() {
    assertEquals(List.of(), codes(base().build()));
  }

  @Test
  void behaviorsHaveContextsAndFeaturesMethods() {
    var s = base().build();
    var uml = Uml.of(s.environment(), s);
    var behaviors = UmlBehaviors.of(uml);
    var item = (java.util.function.Function<String, Item>) l -> s.item(id(l)).orElseThrow();
    assertEquals(id("order"), behaviors.context(item.apply("charge")).id());
    assertEquals(id("order"), behaviors.context(item.apply("lifecycle")).id());
    // An entry behavior's nearest behaviored classifier is the state machine, whose context is
    // Order.
    assertEquals(id("lifecycle"), behaviors.behavioredClassifier(item.apply("a")).id());
    assertEquals(id("order"), behaviors.context(item.apply("open")).id());
    assertEquals(new Ref(id("order")), value(s, id("open"), "context"));
    assertEquals(new Many(List.of(new Ref(id("charge")))), value(s, id("pay"), "method"));
    assertEquals(
        List.of(item.apply("charge-amount")), behaviors.inputParameters(item.apply("charge")));
    assertEquals(List.of(), behaviors.outputParameters(item.apply("charge")));
    assertTrue(behaviors.hasAllDataTypeAttributes(id("integer")));
  }

  @Test
  void statesAndTransitionsShowTheirBehaviorsAndTriggers() {
    var s = base().build();
    assertEquals(new Text("Paid / notify"), value(s, id("t"), "label"));
    assertEquals(new Many(List.of(new Text("entry / open"))), value(s, id("a"), "behaviors"));
    var b =
        base()
            .add(id("t-call"), id("t"), "Trigger", "event", id("pay-event"))
            .add(id("t-change"), id("t"), "Trigger", "event", id("change-event"))
            .add(id("t-time"), id("t"), "Trigger", "event", id("time-event"))
            .add(id("t-any"), id("t"), "Trigger", "event", id("any-event"))
            .build();
    assertEquals(new Text("pay"), value(b, id("t-call"), "label"));
    assertEquals(new Text("when total > 0"), value(b, id("t-change"), "label"));
    assertEquals(new Text("after 5"), value(b, id("t-time"), "label"));
    assertEquals(new Text("all"), value(b, id("t-any"), "label"));
    var label = ((Text) value(b, id("t"), "label")).value();
    for (var t : List.of("Paid", "pay", "when total > 0", "after 5", "all"))
      assertTrue(label.contains(t), label);
    assertTrue(label.endsWith(" / notify"), label);
  }

  @Test
  void methodsMatchTheirSpecifications() {
    assertEquals(
        List.of("BEHAVIOR_PARAMETERS_MISMATCH"),
        added(
            UmlBehaviorsTest::base,
            b -> b.add(id("x"), id("charge"), "Parameter", SECOND, "name", "x")));
    assertEquals(
        List.of("METHOD_OF_ABSTRACT_FEATURE"),
        added(
            UmlBehaviorsTest::base,
            b ->
                b.add(
                    id("pay"),
                    id("order"),
                    "Operation",
                    FIRST,
                    "name",
                    "pay",
                    "isAbstract",
                    true)));
    assertEquals(
        List.of("CLASSIFIER_BEHAVIOR_SPECIFICATION"),
        added(
            UmlBehaviorsTest::base,
            b ->
                b.add(
                    id("order"),
                    MODEL,
                    "Class",
                    "name",
                    "Order",
                    "isActive",
                    true,
                    "classifierBehavior",
                    id("charge"))));
    var twice =
        added(
            UmlBehaviorsTest::base,
            b ->
                b.add(
                        id("charge2"),
                        id("order"),
                        "OpaqueBehavior",
                        "name",
                        "charge2",
                        "specification",
                        id("pay"))
                    .add(
                        id("charge2-amount"), id("charge2"), "Parameter", FIRST, "name", "amount"));
    assertEquals(
        List.of("BEHAVIOR_SPECIFICATION_NOT_UNIQUE", "BEHAVIOR_SPECIFICATION_NOT_UNIQUE"), twice);
    assertEquals(
        List.of("BEHAVIOR_SPECIFICATION_NOT_FEATURE"),
        added(
            UmlBehaviorsTest::base,
            b ->
                b.add(id("other"), MODEL, "Class", "name", "Other")
                    .add(
                        id("misplaced"),
                        id("other"),
                        "OpaqueBehavior",
                        "name",
                        "misplaced",
                        "specification",
                        id("pay"))
                    .add(
                        id("misplaced-amount"), id("misplaced"), "Parameter", FIRST, "name", "a")));
  }

  @Test
  void behaviorParametersFollowTheirKind() {
    assertTrue(
        added(
                UmlBehaviorsTest::base,
                b ->
                    b.add(
                        id("charge-amount"),
                        id("charge"),
                        "Parameter",
                        FIRST,
                        "name",
                        "amount",
                        "isStream",
                        true))
            .contains("STREAM_PARAMETER_OF_REENTRANT_BEHAVIOR"));
    var function =
        added(
            UmlBehaviorsTest::base,
            b ->
                b.add(id("f"), MODEL, "FunctionBehavior", "name", "f")
                    .add(
                        id("f-in"), id("f"), "Parameter", FIRST, "name", "o", "type", id("order")));
    assertEquals(
        Set.of("FUNCTION_WITHOUT_OUTPUT", "FUNCTION_PARAMETER_TYPES"), new HashSet<>(function));
    assertEquals(
        List.of(),
        added(
            UmlBehaviorsTest::base,
            b ->
                b.add(id("f"), MODEL, "FunctionBehavior", "name", "f")
                    .add(
                        id("f-in"), id("f"), "Parameter", FIRST, "name", "i", "type", id("integer"))
                    .add(
                        id("f-out"),
                        id("f"),
                        "Parameter",
                        SECOND,
                        "direction",
                        "return",
                        "type",
                        id("integer"))));
    // An opaque expression's behavior has in parameters and one return parameter, its result.
    var expression =
        added(
            UmlBehaviorsTest::base,
            b ->
                b.add(id("calc"), MODEL, "OpaqueBehavior", "name", "calc")
                    .add(
                        id("calc-x"),
                        id("calc"),
                        "Parameter",
                        FIRST,
                        "name",
                        "x",
                        "direction",
                        "out")
                    .add(id("e"), MODEL, "OpaqueExpression", FIRST, "behavior", id("calc")));
    assertEquals(
        Set.of("OPAQUE_EXPRESSION_RESULT", "OPAQUE_EXPRESSION_PARAMETERS"),
        new HashSet<>(expression));
    var s =
        base()
            .add(id("calc"), MODEL, "OpaqueBehavior", "name", "calc")
            .add(id("calc-r"), id("calc"), "Parameter", FIRST, "direction", "return")
            .add(id("e"), MODEL, "OpaqueExpression", FIRST, "behavior", id("calc"))
            .build();
    assertEquals(List.of(), codes(s));
    assertEquals(new Ref(id("calc-r")), value(s, id("e"), "result"));
  }

  @Test
  void eventsAndTriggersAreChecked() {
    assertEquals(
        List.of("TRIGGER_PORTS_NOT_MESSAGE_EVENT"),
        added(
            UmlBehaviorsTest::base,
            b ->
                b.add(
                    id("t-change"),
                    id("t"),
                    "Trigger",
                    "event",
                    id("change-event"),
                    "port",
                    List.of(id("p")))));
    assertEquals(
        List.of(),
        added(
            UmlBehaviorsTest::base,
            b ->
                b.add(
                    id("t-paid"),
                    id("t"),
                    "Trigger",
                    "event",
                    id("paid-event"),
                    "port",
                    List.of(id("p")))));
    assertEquals(
        List.of("TIME_EVENT_NEGATIVE"),
        added(
            UmlBehaviorsTest::base,
            b -> b.add(id("five"), id("when"), "LiteralInteger", FIRST, "value", -5)));
    // UML Transition::outgoing_pseudostates: only an initial pseudostate's transition is triggered.
    assertEquals(
        List.of("TRIGGER_ON_PSEUDOSTATE_TRANSITION"),
        added(
            UmlBehaviorsTest::base,
            b ->
                b.add(id("j"), id("region"), "Pseudostate", "kind", "junction")
                    .add(id("a-j"), id("a"), "Transition", "target", id("j"))
                    .add(id("j-b"), id("j"), "Transition", "target", id("b"))
                    .add(id("j-b-paid"), id("j-b"), "Trigger", "event", id("paid-event"))));
    // A trigger needs an event.
    assertTrue(
        added(UmlBehaviorsTest::base, b -> b.add(id("t-none"), id("t"), "Trigger"))
            .contains("MISSING_VALUE"));
  }

  @Test
  void onlyBehaviorsAmongClassesMayBeUnnamed() {
    assertEquals(
        List.of("CLASS_NAME_REQUIRED"),
        added(UmlBehaviorsTest::base, b -> b.add(id("anonymous"), MODEL, "Class")));
    assertEquals(
        List.of(),
        added(UmlBehaviorsTest::base, b -> b.add(id("anonymous"), MODEL, "OpaqueBehavior")));
    assertEquals(
        List.of("MISSING_VALUE"),
        added(UmlBehaviorsTest::base, b -> b.add(id("anonymous"), MODEL, "Activity")));
  }
}
