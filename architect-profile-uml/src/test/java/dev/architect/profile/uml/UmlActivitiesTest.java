package dev.architect.profile.uml;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.OrderKey;
import dev.architect.model.generic.Item;
import dev.architect.model.generic.Value;
import dev.architect.model.generic.Value.*;
import dev.architect.profiles.model.Snapshot;
import dev.architect.testkit.Ids;
import java.util.*;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.Test;

/**
 * Milestone 4c evidence for UML clause 15 and the pins and calls of clause 16: activity parameter
 * nodes, control and object nodes, object flows, partitions and interruptible regions, exception
 * handlers, variables, pins and call actions. The constraints are rules or checks; the queries are
 * {@link UmlActivities}.
 */
class UmlActivitiesTest {
  static final UUID MODEL = Ids.of("activities:model");
  static final OrderKey FIRST = UmlMetamodelTest.FIRST;

  private static UUID id(String label) {
    return Ids.of("activities:" + label);
  }

  /**
   * Shop's Checkout activity: the order parameter's node flows to the argument pin of Place, which
   * calls Shop::place on its target pin and yields ok to the log buffer; Place forks into Notify
   * (in the interruptible region urgent) and Ship, which join before the final node. Place is in
   * partition front, Ship in back.
   */
  static UmlModels base() {
    return UmlModels.create(MODEL, "Shop")
        .add(id("order"), MODEL, "Class", "name", "Order")
        .add(id("boolean"), MODEL, "PrimitiveType", "name", "Boolean")
        .add(id("shop"), MODEL, "Class", "name", "Shop")
        .add(id("place-op"), id("shop"), "Operation", FIRST, "name", "place")
        .add(id("place-in"), id("place-op"), "Parameter", FIRST, "name", "o", "type", id("order"))
        .add(
            id("place-ret"),
            id("place-op"),
            "Parameter",
            UmlMetamodelTest.SECOND,
            "direction",
            "return",
            "type",
            id("boolean"))
        .add(id("checkout"), id("shop"), "Activity", "name", "Checkout")
        .add(id("param"), id("checkout"), "Parameter", FIRST, "name", "order", "type", id("order"))
        .add(
            id("param-node"),
            id("checkout"),
            "ActivityParameterNode",
            "name",
            "order",
            "parameter",
            id("param"),
            "type",
            id("order"))
        .add(id("front"), id("checkout"), "ActivityPartition", "name", "front")
        .add(id("back"), id("checkout"), "ActivityPartition", "name", "back")
        .add(id("urgent"), id("checkout"), "InterruptibleActivityRegion", "name", "urgent")
        .add(id("init"), id("checkout"), "InitialNode")
        .add(
            id("place"),
            id("checkout"),
            "CallOperationAction",
            "name",
            "Place",
            "operation",
            id("place-op"),
            "partition",
            List.of(id("front")))
        .part(
            id("target"),
            id("place"),
            "target",
            "InputPin",
            new OrderKey("G"),
            "name",
            "shop",
            "type",
            id("shop"))
        .part(
            id("arg"),
            id("place"),
            "argument",
            "InputPin",
            new OrderKey("V"),
            "name",
            "o",
            "type",
            id("order"))
        .add(
            id("ok"),
            id("place"),
            "OutputPin",
            new OrderKey("k"),
            "name",
            "ok",
            "type",
            id("boolean"))
        .add(id("log"), id("checkout"), "CentralBufferNode", "name", "log", "type", id("boolean"))
        .add(id("fork"), id("checkout"), "ForkNode")
        .add(
            id("notify"),
            id("checkout"),
            "OpaqueAction",
            "name",
            "Notify",
            "inInterruptibleRegion",
            List.of(id("urgent")))
        .add(
            id("ship"),
            id("checkout"),
            "OpaqueAction",
            "name",
            "Ship",
            "partition",
            List.of(id("back")))
        .add(id("join"), id("checkout"), "JoinNode")
        .add(id("done"), id("checkout"), "ActivityFinalNode")
        .add(id("v"), id("checkout"), "Variable", "name", "count", "type", id("boolean"))
        .add(id("param-arg"), id("param-node"), "ObjectFlow", "target", id("arg"))
        .add(id("init-place"), id("init"), "ControlFlow", "target", id("place"))
        .add(id("ok-log"), id("ok"), "ObjectFlow", "target", id("log"))
        .add(id("place-fork"), id("place"), "ControlFlow", "target", id("fork"))
        .add(id("fork-notify"), id("fork"), "ControlFlow", "target", id("notify"))
        .add(id("fork-ship"), id("fork"), "ControlFlow", "target", id("ship"))
        .add(id("notify-join"), id("notify"), "ControlFlow", "target", id("join"))
        .add(id("ship-join"), id("ship"), "ControlFlow", "target", id("join"))
        .add(id("join-done"), id("join"), "ControlFlow", "target", id("done"));
  }

  static List<String> codes(Snapshot s) {
    return UmlNamespacesTest.codes(s);
  }

  static List<String> added(Supplier<UmlModels> before, UnaryOperator<UmlModels> edit) {
    return UmlNamespacesTest.added(before, edit);
  }

  static List<String> added(UnaryOperator<UmlModels> edit) {
    return added(UmlActivitiesTest::base, edit);
  }

  /** The codes {@code edit} adds to the base model changed by {@code first}. */
  static List<String> after(UnaryOperator<UmlModels> first, UnaryOperator<UmlModels> edit) {
    return added(() -> first.apply(base()), edit);
  }

  static Value value(Snapshot s, UUID item, String key) {
    return UmlNamespacesTest.value(s, item, key);
  }

  @Test
  void theBaseModelHasNoFindings() {
    assertEquals(List.of(), codes(base().build()));
  }

  @Test
  void nodesFlowsAndGroupsAnswerTheQueries() {
    var s = base().build();
    var uml = Uml.of(s.environment(), s);
    var a = UmlActivities.of(uml);
    Function<String, Item> item = l -> s.item(id(l)).orElseThrow();
    assertEquals(id("checkout"), a.containingActivity(item.apply("arg")).id());
    assertEquals(id("checkout"), a.containingActivity(item.apply("ok-log")).id());
    assertEquals(List.of(item.apply("place-fork")), a.outgoing(item.apply("place")));
    assertEquals(List.of(item.apply("param-arg")), a.incoming(item.apply("arg")));
    assertEquals(9, a.edges(item.apply("checkout")).size());
    assertEquals(
        List.of(id("target"), id("arg")),
        a.input(item.apply("place")).stream().map(Item::id).toList());
    assertEquals(List.of(item.apply("ok")), a.output(item.apply("place")));
    assertEquals(3, a.allOwnedNodes(item.apply("place")).size());
    assertEquals(id("shop"), a.context(item.apply("place")).id());
    assertEquals(List.of(item.apply("place-in")), a.inputParameters(item.apply("place")));
    assertEquals(List.of(item.apply("place-ret")), a.outputParameters(item.apply("place")));
    assertEquals(List.of(item.apply("place")), a.containedNodes(item.apply("front")));
    assertEquals(List.of(item.apply("notify")), a.containedNodes(item.apply("urgent")));
    assertEquals(List.of(id("back")), a.groups(item.apply("ship")));
    assertTrue(a.isAccessibleBy(item.apply("v"), item.apply("ship")));
    assertEquals(new Ref(id("shop")), value(s, id("place"), "context"));
    assertEquals(new Text("ok : Boolean"), value(s, id("ok"), "label"));
  }

  @Test
  void activityParameterNodesMatchTheirParameters() {
    assertEquals(
        List.of("ACTIVITY_PARAMETER_NODE_MISSING"),
        added(b -> b.remove(id("param-node")).remove(id("param-arg"))));
    assertEquals(
        List.of("ACTIVITY_PARAMETER_NODES"),
        added(
            b ->
                b.add(
                    id("param-node-2"),
                    id("checkout"),
                    "ActivityParameterNode",
                    "parameter",
                    id("param"),
                    "type",
                    id("order"))));
    assertEquals(
        List.of("ACTIVITY_PARAMETER_NODE_MISSING", "ACTIVITY_PARAMETER_NODE_PARAMETER"),
        added(
            b ->
                b.add(
                    id("param-node"),
                    id("checkout"),
                    "ActivityParameterNode",
                    "parameter",
                    id("place-in"),
                    "type",
                    id("order"))));
    assertEquals(
        List.of("ACTIVITY_PARAMETER_NODE_TYPE", "OBJECT_FLOW_ENDS"),
        added(
            b ->
                b.add(
                    id("param-node"),
                    id("checkout"),
                    "ActivityParameterNode",
                    "parameter",
                    id("param"),
                    "type",
                    id("shop"))));
    assertEquals(
        List.of("ACTIVITY_PARAMETER_NODE_EDGES"),
        added(
            b ->
                b.add(
                        id("buf"),
                        id("checkout"),
                        "CentralBufferNode",
                        "name",
                        "buf",
                        "type",
                        id("order"))
                    .add(id("buf-param"), id("buf"), "ObjectFlow", "target", id("param-node"))));
    assertEquals(
        List.of("ACTIVITY_PARAMETER_NODE_DIRECTION"),
        added(
            b ->
                b.remove(id("param-arg"))
                    .add(
                        id("buf"),
                        id("checkout"),
                        "CentralBufferNode",
                        "name",
                        "buf",
                        "type",
                        id("order"))
                    .add(id("buf-param"), id("buf"), "ObjectFlow", "target", id("param-node"))));
  }

  @Test
  void controlNodesHaveTheirFlows() {
    assertEquals(
        List.of("INVALID_CONTROL_NODE_EDGES"),
        added(b -> b.add(id("init-fork"), id("init"), "ControlFlow", "target", id("fork"))));
    assertEquals(List.of("CONTROL_NODE_INCOMPLETE"), added(b -> b.remove(id("join-done"))));
    assertEquals(
        List.of("CONTROL_NODE_MIXED_FLOWS", "OBJECT_FLOW_AT_EXECUTABLE_NODE"),
        added(b -> b.add(id("fork-ship"), id("fork"), "ObjectFlow", "target", id("ship"))));
    assertEquals(
        List.of("INITIAL_NODE_OBJECT_FLOW", "OBJECT_FLOW_AT_EXECUTABLE_NODE"),
        added(b -> b.add(id("init-place"), id("init"), "ObjectFlow", "target", id("place"))));
    // A decision node's input flow is one more incoming flow and must enter it.
    UnaryOperator<UmlModels> decision =
        b ->
            b.add(id("d"), id("checkout"), "DecisionNode", "decisionInputFlow", id("log-d"))
                .add(id("log-d"), id("log"), "ObjectFlow", "target", id("d"))
                .add(id("ship-join"), id("ship"), "ControlFlow", "target", id("d"))
                .add(id("d-join"), id("d"), "ControlFlow", "target", id("join"));
    assertEquals(List.of(), added(decision));
    assertEquals(
        List.of(
            "CONTROL_NODE_MIXED_FLOWS",
            "DECISION_INPUT_FLOW_NOT_INCOMING",
            "INVALID_CONTROL_NODE_EDGES"),
        after(
            decision,
            b ->
                b.add(id("d"), id("checkout"), "DecisionNode", "decisionInputFlow", id("ok-log"))));
    assertEquals(
        List.of("DECISION_INPUT_PARAMETERS", "DECISION_INPUT_PARAMETERS"),
        after(
            decision,
            b ->
                b.add(id("pick"), id("shop"), "OpaqueBehavior", "name", "pick")
                    .add(
                        id("d"),
                        id("checkout"),
                        "DecisionNode",
                        "decisionInputFlow",
                        id("log-d"),
                        "decisionInput",
                        id("pick"))));
  }

  @Test
  void objectNodesAndFlowsAreChecked() {
    assertEquals(
        List.of("INVALID_CONTROL_FLOW", "OBJECT_NODE_CONTROL_FLOW", "OBJECT_NODE_CONTROL_FLOW"),
        added(b -> b.add(id("ok-log"), id("ok"), "ControlFlow", "target", id("log"))));
    assertEquals(
        List.of(),
        added(
            b ->
                b.add(id("ok-log"), id("ok"), "ControlFlow", "target", id("log"))
                    .add(
                        id("ok"),
                        id("place"),
                        "OutputPin",
                        new OrderKey("k"),
                        "name",
                        "ok",
                        "type",
                        id("boolean"),
                        "isControlType",
                        true)
                    .add(
                        id("log"),
                        id("checkout"),
                        "CentralBufferNode",
                        "name",
                        "log",
                        "type",
                        id("boolean"),
                        "isControlType",
                        true)));
    assertEquals(
        List.of("OBJECT_FLOW_MULTICAST"),
        added(
            b ->
                b.add(
                    id("ok-log"),
                    id("ok"),
                    "ObjectFlow",
                    "target",
                    id("log"),
                    "isMulticast",
                    true,
                    "isMultireceive",
                    true)));
    assertEquals(
        List.of("OBJECT_FLOW_ENDS"),
        added(
            b ->
                b.add(
                    id("log"),
                    id("checkout"),
                    "CentralBufferNode",
                    "name",
                    "log",
                    "type",
                    id("order"))));
    assertEquals(
        List.of("OBJECT_NODE_SELECTION_ORDERING"),
        added(
            b ->
                b.add(
                    id("log"),
                    id("checkout"),
                    "CentralBufferNode",
                    "name",
                    "log",
                    "type",
                    id("boolean"),
                    "ordering",
                    "ordered")));
    assertEquals(
        List.of(
            "OBJECT_FLOW_AT_EXECUTABLE_NODE",
            "OBJECT_FLOW_AT_EXECUTABLE_NODE",
            "OBJECT_FLOW_AT_EXECUTABLE_NODE",
            "OBJECT_FLOW_BEHAVIOR_PARAMETERS",
            "OBJECT_FLOW_SELECTION_SOURCE"),
        added(
            b ->
                b.add(id("pick"), id("shop"), "OpaqueBehavior", "name", "pick")
                    .add(
                        id("place-fork"),
                        id("place"),
                        "ObjectFlow",
                        "target",
                        id("fork"),
                        "selection",
                        id("pick"))
                    .remove(id("fork-notify"))
                    .remove(id("fork-ship"))
                    .add(id("fork-notify"), id("fork"), "ObjectFlow", "target", id("notify"))
                    .add(id("fork-ship"), id("fork"), "ObjectFlow", "target", id("ship"))));
  }

  @Test
  void groupsHoldNodesOfTheirActivity() {
    assertEquals(
        List.of("PARTITION_DIMENSION_NESTED"),
        added(
            b ->
                b.add(
                    id("inner"),
                    id("front"),
                    "ActivityPartition",
                    "name",
                    "inner",
                    "isDimension",
                    true)));
    assertEquals(
        List.of("NESTED_GROUP_OVERLAP"),
        added(
            b ->
                b.add(id("inner"), id("front"), "ActivityPartition", "name", "inner")
                    .add(
                        id("place"),
                        id("checkout"),
                        "CallOperationAction",
                        "name",
                        "Place",
                        "operation",
                        id("place-op"),
                        "partition",
                        List.of(id("front"), id("inner")))));
    UnaryOperator<UmlModels> other =
        b ->
            b.add(id("other"), id("shop"), "Activity", "name", "Other")
                .add(id("elsewhere"), id("other"), "ActivityPartition", "name", "elsewhere")
                .add(id("elsewhere-region"), id("other"), "InterruptibleActivityRegion");
    assertEquals(
        List.of("PARTITION_OUT_OF_SCOPE"),
        after(
            other,
            b ->
                b.add(
                    id("ship"),
                    id("checkout"),
                    "OpaqueAction",
                    "name",
                    "Ship",
                    "partition",
                    List.of(id("elsewhere")))));
    assertEquals(
        List.of("GROUP_OUT_OF_SCOPE"),
        after(
            other,
            b ->
                b.add(
                    id("ship"),
                    id("checkout"),
                    "OpaqueAction",
                    "name",
                    "Ship",
                    "inInterruptibleRegion",
                    List.of(id("elsewhere-region")))));
    assertEquals(
        List.of(),
        added(
            b ->
                b.add(
                    id("notify-join"),
                    id("notify"),
                    "ControlFlow",
                    "target",
                    id("join"),
                    "interrupts",
                    id("urgent"))));
    assertEquals(
        List.of("INTERRUPTING_EDGE"),
        added(
            b ->
                b.add(
                    id("ship-join"),
                    id("ship"),
                    "ControlFlow",
                    "target",
                    id("join"),
                    "interrupts",
                    id("urgent"))));
    assertEquals(
        List.of("PARTITION_REPRESENTS"),
        added(
            b ->
                b.add(
                        id("front"),
                        id("checkout"),
                        "ActivityPartition",
                        "name",
                        "front",
                        "represents",
                        id("shop"))
                    .add(
                        id("inner"),
                        id("front"),
                        "ActivityPartition",
                        "name",
                        "inner",
                        "represents",
                        id("order"))));
  }

  @Test
  void pinsAndCallsMatchTheCalledParameters() {
    assertEquals(List.of("ACTION_PIN_MISSING"), added(b -> b.remove(id("target"))));
    assertEquals(
        List.of("CALL_PINS_MISMATCH"),
        added(
            b ->
                b.part(
                    id("arg2"),
                    id("place"),
                    "argument",
                    "InputPin",
                    new OrderKey("W"),
                    "name",
                    "p",
                    "type",
                    id("order"))));
    assertEquals(
        List.of("CALL_PINS_MISMATCH", "OBJECT_FLOW_ENDS"),
        added(
            b ->
                b.part(
                    id("arg"),
                    id("place"),
                    "argument",
                    "InputPin",
                    new OrderKey("V"),
                    "name",
                    "o",
                    "type",
                    id("shop"))));
    assertEquals(
        List.of("CALL_OPERATION_TARGET"),
        added(
            b ->
                b.part(
                    id("target"),
                    id("place"),
                    "target",
                    "InputPin",
                    new OrderKey("G"),
                    "name",
                    "shop",
                    "type",
                    id("order"))));
    assertEquals(
        List.of("ASYNCHRONOUS_CALL_RESULT"),
        added(
            b ->
                b.add(
                    id("place"),
                    id("checkout"),
                    "CallOperationAction",
                    "name",
                    "Place",
                    "operation",
                    id("place-op"),
                    "partition",
                    List.of(id("front")),
                    "isSynchronous",
                    false)));
    assertEquals(
        List.of("PIN_UNIQUE"),
        added(
            b ->
                b.add(
                    id("ok"),
                    id("place"),
                    "OutputPin",
                    new OrderKey("k"),
                    "name",
                    "ok",
                    "type",
                    id("boolean"),
                    "isUnique",
                    true)));
    assertEquals(
        List.of("PIN_CONTROL_TYPE"),
        added(
            b ->
                b.add(
                    id("ok"),
                    id("place"),
                    "OutputPin",
                    new OrderKey("k"),
                    "name",
                    "ok",
                    "type",
                    id("boolean"),
                    "isControl",
                    true)));
    assertEquals(
        List.of("PIN_OWNER"),
        added(
            b ->
                b.add(
                    id("stray"), id("checkout"), "InputPin", new OrderKey("V"), "name", "stray")));
    assertEquals(
        List.of("INPUT_PIN_OUTGOING", "OBJECT_FLOW_ENDS"),
        added(b -> b.add(id("arg-log"), id("arg"), "ObjectFlow", "target", id("log"))));
    assertEquals(
        List.of("VALUE_PIN_INCOMING"),
        added(
            b ->
                b.part(
                        id("arg"),
                        id("place"),
                        "argument",
                        "ValuePin",
                        new OrderKey("V"),
                        "name",
                        "o",
                        "type",
                        id("order"))
                    .part(id("arg-value"), id("arg"), "value", "LiteralNull", FIRST)));
    assertEquals(
        List.of("OPAQUE_ACTION_LANGUAGES"),
        added(
            b ->
                b.add(
                    id("ship"),
                    id("checkout"),
                    "OpaqueAction",
                    "name",
                    "Ship",
                    "partition",
                    List.of(id("back")),
                    "language",
                    List.of("Java"))));
    assertEquals(
        List.of("ACTION_PIN_MISSING", "CALL_BEHAVIOR_ACTION_ON_PORT"),
        added(
            b ->
                b.add(id("port"), id("shop"), "Port", "name", "p")
                    .add(
                        id("call"),
                        id("checkout"),
                        "CallBehaviorAction",
                        "name",
                        "Call",
                        "behavior",
                        id("checkout"),
                        "onPort",
                        id("port"))));
  }

  @Test
  void exceptionHandlersCatchIntoTheirBody() {
    UnaryOperator<UmlModels> handler =
        b ->
            b.add(id("recover"), id("checkout"), "OpaqueAction", "name", "Recover")
                .add(
                    id("caught"),
                    id("recover"),
                    "InputPin",
                    new OrderKey("V"),
                    "name",
                    "e",
                    "type",
                    id("order"))
                .add(
                    id("h"),
                    id("ship"),
                    "ExceptionHandler",
                    "handlerBody",
                    id("recover"),
                    "exceptionInput",
                    id("caught"),
                    "exceptionType",
                    List.of(id("order")));
    assertEquals(List.of(), added(handler));
    assertEquals(
        List.of("EXCEPTION_HANDLER_EDGES"),
        after(
            handler,
            b -> b.add(id("recover-done"), id("recover"), "ControlFlow", "target", id("done"))));
    assertEquals(
        List.of("EXCEPTION_HANDLER_TYPE"),
        after(
            handler,
            b ->
                b.add(
                    id("h"),
                    id("ship"),
                    "ExceptionHandler",
                    "handlerBody",
                    id("recover"),
                    "exceptionInput",
                    id("caught"),
                    "exceptionType",
                    List.of(id("shop")))));
    assertEquals(
        List.of("EXCEPTION_HANDLER_BODY"),
        after(
            handler,
            b -> b.add(id("extra"), id("recover"), "InputPin", new OrderKey("W"), "name", "x")));
  }
}
