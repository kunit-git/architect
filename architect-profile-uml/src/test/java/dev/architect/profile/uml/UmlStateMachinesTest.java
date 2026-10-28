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
 * Milestone 4c evidence for UML clause 14: vertices, regions, pseudostates of every kind,
 * connection points and submachine states, transition kinds, redefinition of state machine parts
 * and protocol state machines. The constraints are rules or checks; the queries are {@link
 * UmlStateMachines}.
 */
class UmlStateMachinesTest {
  static final UUID MODEL = Ids.of("machines:model");
  static final OrderKey FIRST = UmlMetamodelTest.FIRST;

  private static UUID id(String label) {
    return Ids.of("machines:" + label);
  }

  private static Many bodies(String... bodies) {
    return new Many(Arrays.stream(bodies).map(b -> (Value) new Text(b)).toList());
  }

  /**
   * Order's lifecycle: init goes to Idle, Idle to a fork into the regions left (L1) and right (R1)
   * of the orthogonal state Busy, which a join leaves to the final state; Sub is a submachine state
   * of Checkout, entered through Checkout's entry point ep. Door's protocol: Closed goes to Open on
   * the call of open, from [locked = false] to [opened].
   */
  static UmlModels base() {
    return UmlModels.create(MODEL, "Shop")
        .add(id("order"), MODEL, "Class", "name", "Order", "isActive", true)
        .add(id("lifecycle"), id("order"), "StateMachine", "name", "Lifecycle")
        .add(id("region"), id("lifecycle"), "Region")
        .add(id("init"), id("region"), "Pseudostate", "kind", "initial")
        .add(id("idle"), id("region"), "State", "name", "Idle")
        .add(id("fork"), id("region"), "Pseudostate", "kind", "fork")
        .add(id("busy"), id("region"), "State", "name", "Busy")
        .add(id("left"), id("busy"), "Region", "name", "left")
        .add(id("l1"), id("left"), "State", "name", "L1")
        .add(id("right"), id("busy"), "Region", "name", "right")
        .add(id("r1"), id("right"), "State", "name", "R1")
        .add(id("join"), id("region"), "Pseudostate", "kind", "join")
        .add(id("done"), id("region"), "FinalState")
        .add(id("sub"), id("region"), "State", "name", "Sub", "submachine", id("checkout"))
        .add(id("cpr"), id("sub"), "ConnectionPointReference", "entry", List.of(id("ep")))
        .add(id("init-idle"), id("init"), "Transition", "target", id("idle"))
        .add(id("idle-fork"), id("idle"), "Transition", "target", id("fork"))
        .add(id("fork-l1"), id("fork"), "Transition", "target", id("l1"))
        .add(id("fork-r1"), id("fork"), "Transition", "target", id("r1"))
        .add(id("l1-join"), id("l1"), "Transition", "target", id("join"))
        .add(id("r1-join"), id("r1"), "Transition", "target", id("join"))
        .add(id("join-done"), id("join"), "Transition", "target", id("done"))
        .add(id("idle-sub"), id("idle"), "Transition", "target", id("cpr"))
        .add(id("checkout"), id("order"), "StateMachine", "name", "Checkout")
        .add(id("ep"), id("checkout"), "Pseudostate", "name", "ep", "kind", "entryPoint")
        .add(id("checkout-region"), id("checkout"), "Region")
        .add(id("paying"), id("checkout-region"), "State", "name", "Paying")
        .add(id("ep-paying"), id("ep"), "Transition", "kind", "local", "target", id("paying"))
        .add(id("door"), MODEL, "Interface", "name", "Door")
        .add(id("open"), id("door"), "Operation", FIRST, "name", "open")
        .add(id("open-event"), MODEL, "CallEvent", "operation", id("open"))
        .add(id("protocol"), id("door"), "ProtocolStateMachine", "name", "DoorProtocol")
        .add(id("door-region"), id("protocol"), "Region")
        .add(id("door-init"), id("door-region"), "Pseudostate", "kind", "initial")
        .add(id("closed"), id("door-region"), "State", "name", "Closed")
        .add(id("opened"), id("door-region"), "State", "name", "Opened")
        .add(id("door-start"), id("door-init"), "ProtocolTransition", "target", id("closed"))
        .add(id("closed-opened"), id("closed"), "ProtocolTransition", "target", id("opened"))
        .add(id("closed-opened-t"), id("closed-opened"), "Trigger", "event", id("open-event"))
        .part(id("pre"), id("closed-opened"), "guard", "Constraint")
        .add(id("pre-x"), id("pre"), "OpaqueExpression", FIRST, "body", bodies("locked = false"))
        .part(id("post"), id("closed-opened"), "postCondition", "Constraint")
        .add(id("post-x"), id("post"), "OpaqueExpression", FIRST, "body", bodies("opened"));
  }

  static List<String> codes(Snapshot s) {
    return UmlNamespacesTest.codes(s);
  }

  static List<String> added(Supplier<UmlModels> before, UnaryOperator<UmlModels> edit) {
    return UmlNamespacesTest.added(before, edit);
  }

  static List<String> added(UnaryOperator<UmlModels> edit) {
    return added(UmlStateMachinesTest::base, edit);
  }

  static Value value(Snapshot s, UUID item, String key) {
    return UmlNamespacesTest.value(s, item, key);
  }

  @Test
  void theBaseModelHasNoFindings() {
    assertEquals(List.of(), codes(base().build()));
  }

  @Test
  void verticesRegionsAndTransitionsAnswerTheQueries() {
    var s = base().build();
    var uml = Uml.of(s.environment(), s);
    var m = UmlStateMachines.of(uml);
    Function<String, Item> item = l -> s.item(id(l)).orElseThrow();
    assertEquals(id("lifecycle"), m.containingStateMachine(item.apply("l1")).id());
    assertEquals(id("checkout"), m.containingStateMachine(item.apply("ep")).id());
    assertEquals(id("left"), m.container(item.apply("l1")).id());
    assertNull(m.container(item.apply("ep")));
    assertEquals(List.of(item.apply("l1-join")), m.outgoing(item.apply("l1")));
    assertEquals(
        Set.of(id("l1-join"), id("r1-join")),
        new HashSet<>(m.incoming(item.apply("join")).stream().map(Item::id).toList()));
    // The fork's transitions cross into Busy: UML owns them in the outer region.
    assertEquals(id("region"), m.transitionContainer(item.apply("fork-l1")).id());
    assertTrue(m.transitions(item.apply("region")).contains(id("fork-l1")));
    assertTrue(m.transitions(item.apply("left")).isEmpty());
    assertTrue(m.isContainedInState(item.apply("l1"), item.apply("busy")));
    assertFalse(m.isContainedInState(item.apply("idle"), item.apply("busy")));
    assertTrue(m.isContainedInRegion(item.apply("l1"), item.apply("region")));
    assertTrue(m.ancestor(item.apply("l1"), item.apply("busy")));
    assertFalse(m.ancestor(item.apply("busy"), item.apply("l1")));
    assertEquals(id("region"), m.lca(item.apply("l1"), item.apply("r1")).id());
    assertEquals(id("busy"), m.lcaState(item.apply("l1"), item.apply("busy")).id());
    assertNull(m.lcaState(item.apply("l1"), item.apply("idle")));
    assertTrue(m.inOrthogonalRegions(List.of(item.apply("l1"), item.apply("r1"))));
    assertFalse(m.inOrthogonalRegions(List.of(item.apply("l1"), item.apply("idle"))));
    assertEquals(List.of(id("sub")), m.submachineStates(id("checkout")));
    assertTrue(m.belongsToPSM(item.apply("door-region")));
    assertFalse(m.belongsToPSM(item.apply("region")));
    assertEquals(List.of(id("open")), m.referred(item.apply("closed-opened")));
    assertEquals(10, m.vertices(item.apply("lifecycle")).size());
  }

  @Test
  void statesDeriveTheirKindAndLabels() {
    var s =
        base()
            .part(id("inv"), id("idle"), "stateInvariant", "Constraint")
            .add(id("inv-x"), id("inv"), "OpaqueExpression", FIRST, "body", bodies("ready"))
            .add(
                id("idle-self"), id("idle"), "Transition", "kind", "internal", "target", id("idle"))
            .add(id("idle-self-t"), id("idle-self"), "Trigger", "event", id("open-event"))
            .add(id("log"), id("idle-self"), "OpaqueBehavior", "body", bodies("log"))
            .add(id("defer"), id("idle"), "Trigger", "event", id("open-event"))
            .build();
    assertEquals(List.of(), codes(s));
    assertEquals(new Bool(true), value(s, id("busy"), "isComposite"));
    assertEquals(new Bool(true), value(s, id("busy"), "isOrthogonal"));
    assertEquals(new Bool(false), value(s, id("busy"), "isSimple"));
    assertEquals(new Bool(true), value(s, id("idle"), "isSimple"));
    assertEquals(new Bool(true), value(s, id("sub"), "isSubmachineState"));
    assertEquals(new Text("Sub : Checkout"), value(s, id("sub"), "label"));
    assertEquals(new Text("Idle"), value(s, id("idle"), "label"));
    assertEquals(
        new Many(List.of(new Text("[ready]"), new Text("open / log"), new Text("open / defer"))),
        value(s, id("idle"), "behaviors"));
    assertEquals(
        new Text("[locked = false] open / [opened]"), value(s, id("closed-opened"), "label"));
    assertEquals(new Many(List.of(new Ref(id("open")))), value(s, id("closed-opened"), "referred"));
  }

  @Test
  void pseudostatesHaveTheirTransitions() {
    assertEquals(List.of("FORK_INCOMPLETE"), added(b -> b.remove(id("fork-r1"))));
    assertEquals(List.of("JOIN_INCOMPLETE"), added(b -> b.remove(id("r1-join"))));
    assertEquals(
        List.of("BRANCH_INCOMPLETE"),
        added(
            b ->
                b.add(id("choice"), id("region"), "Pseudostate", "kind", "choice")
                    .add(id("idle-choice"), id("idle"), "Transition", "target", id("choice"))));
    // A fork enters, and a join leaves, different regions of one orthogonal state.
    assertEquals(
        List.of("FORK_TARGETS_NOT_ORTHOGONAL"),
        added(b -> b.add(id("fork-r1"), id("fork"), "Transition", "target", id("l1"))));
    assertEquals(
        List.of("JOIN_SOURCES_NOT_ORTHOGONAL"),
        added(
            b ->
                b.add(id("l2"), id("left"), "State", "name", "L2")
                    .add(id("r1-join"), id("l2"), "Transition", "target", id("join"))));
    assertEquals(
        List.of("FORK_SEGMENT_GUARD"),
        added(
            b ->
                b.part(id("g"), id("fork-l1"), "guard", "Constraint")
                    .add(id("g-x"), id("g"), "LiteralBoolean", FIRST, "value", true)));
    assertEquals(
        List.of(
            "FORK_SEGMENT_TARGET",
            "FORK_TARGETS_NOT_ORTHOGONAL",
            "JOIN_SEGMENT_SOURCE",
            "JOIN_SOURCES_NOT_ORTHOGONAL"),
        added(b -> b.add(id("fork-r1"), id("fork"), "Transition", "target", id("join"))));
    assertEquals(
        List.of("JOIN_SEGMENT_SOURCE", "JOIN_SOURCES_NOT_ORTHOGONAL"),
        added(
            b ->
                b.add(id("j"), id("region"), "Pseudostate", "kind", "junction")
                    .add(id("idle-j"), id("idle"), "Transition", "target", id("j"))
                    .add(id("r1-join"), id("j"), "Transition", "target", id("join"))));
    assertEquals(
        List.of("REGION_HISTORY_VERTICES"),
        added(
            b ->
                b.add(id("h1"), id("left"), "Pseudostate", "kind", "deepHistory")
                    .add(id("h2"), id("left"), "Pseudostate", "kind", "deepHistory")));
    assertEquals(
        List.of("CONNECTION_POINT_KIND"),
        added(b -> b.add(id("stop"), id("checkout"), "Pseudostate", "kind", "terminate")));
    // UML outgoing_pseudostates, outgoing_from_initial: no pseudostate's transition is triggered.
    assertEquals(
        List.of("TRIGGER_ON_PSEUDOSTATE_TRANSITION"),
        added(b -> b.add(id("init-t"), id("init-idle"), "Trigger", "event", id("open-event"))));
  }

  @Test
  void transitionKindsConstrainTheirEnds() {
    assertEquals(
        List.of("EXTERNAL_TRANSITION_FROM_ENTRY_POINT"),
        added(
            b ->
                b.add(
                    id("ep-paying"),
                    id("ep"),
                    "Transition",
                    "kind",
                    "external",
                    "target",
                    id("paying"))));
    assertEquals(
        List.of("INTERNAL_TRANSITION_NOT_SELF"),
        added(
            b ->
                b.add(
                    id("idle-fork"),
                    id("idle"),
                    "Transition",
                    "kind",
                    "internal",
                    "target",
                    id("fork"))));
    assertEquals(
        List.of("LOCAL_TRANSITION_SOURCE"),
        added(
            b ->
                b.add(
                    id("idle-fork"),
                    id("idle"),
                    "Transition",
                    "kind",
                    "local",
                    "target",
                    id("fork"))));
    assertEquals(
        List.of(),
        added(
            b ->
                b.add(
                    id("busy-l1"), id("busy"), "Transition", "kind", "local", "target", id("l1"))));
  }

  @Test
  void statesConnectionPointsAndSubmachinesAreChecked() {
    assertEquals(List.of("STATE_NAME_REQUIRED"), added(b -> b.add(id("x"), id("region"), "State")));
    assertEquals(
        List.of("SUBMACHINE_STATE_WITH_REGIONS"),
        added(b -> b.add(id("sub-region"), id("sub"), "Region")));
    assertEquals(
        List.of("CONNECTIONS_OF_NON_SUBMACHINE_STATE"),
        added(b -> b.add(id("idle-cpr"), id("idle"), "ConnectionPointReference")));
    assertEquals(
        List.of("CONNECTION_POINTS_OF_SIMPLE_STATE"),
        added(b -> b.add(id("idle-ep"), id("idle"), "Pseudostate", "kind", "entryPoint")));
    assertEquals(
        List.of(),
        added(b -> b.add(id("busy-ep"), id("busy"), "Pseudostate", "kind", "entryPoint")));
    assertEquals(
        List.of("CONNECTION_POINT_NOT_OF_SUBMACHINE"),
        added(
            b ->
                b.add(id("busy-ep"), id("busy"), "Pseudostate", "kind", "entryPoint")
                    .add(
                        id("cpr"),
                        id("sub"),
                        "ConnectionPointReference",
                        "entry",
                        List.of(id("busy-ep")))));
    assertEquals(
        List.of("CONNECTION_POINT_REFERENCE_KIND"),
        added(
            b ->
                b.add(
                    id("cpr"), id("sub"), "ConnectionPointReference", "exit", List.of(id("ep")))));
    assertEquals(
        List.of("FINAL_STATE_CONTENTS"),
        added(b -> b.part(id("done-entry"), id("done"), "entry", "OpaqueBehavior")));
    assertEquals(
        List.of("FINAL_STATE_OUTGOING"),
        added(b -> b.add(id("done-idle"), id("done"), "Transition", "target", id("idle"))));
    assertEquals(
        List.of("STATE_MACHINE_METHOD_CONNECTION_POINTS"),
        added(
            b ->
                b.add(id("pay"), id("order"), "Operation", FIRST, "name", "pay")
                    .add(
                        id("checkout"),
                        id("order"),
                        "StateMachine",
                        "name",
                        "Checkout",
                        "specification",
                        id("pay"))));
  }

  @Test
  void statesMachinePartsRedefineThoseOfExtendedMachines() {
    UnaryOperator<UmlModels> special =
        b ->
            b.add(id("special"), MODEL, "Class", "name", "Special", "isActive", true)
                .add(id("special-g"), id("special"), "Generalization", "general", id("order"))
                .add(
                    id("special-lifecycle"),
                    id("special"),
                    "StateMachine",
                    "name",
                    "Lifecycle",
                    "redefinedBehavior",
                    List.of(id("lifecycle")))
                .add(
                    id("special-region"),
                    id("special-lifecycle"),
                    "Region",
                    "extendedRegion",
                    id("region"))
                .add(
                    id("special-idle"),
                    id("special-region"),
                    "State",
                    "name",
                    "Idle",
                    "redefinedVertex",
                    id("idle"));
    var s = special.apply(base()).build();
    assertEquals(List.of(), codes(s));
    var uml = Uml.of(s.environment(), s);
    var classification = UmlClassification.of(uml);
    var region = s.item(id("special-region")).orElseThrow();
    assertEquals(List.of(id("region")), classification.redefinedElements(region));
    // The machine has a context and no generals: its parts' redefinition context is Special.
    assertEquals(id("special"), classification.redefinitionContext(region).id());
    assertEquals(
        List.of("REDEFINITION_OUT_OF_CONTEXT"),
        added(
            () -> special.apply(base()),
            b ->
                b.add(
                    id("special-region"),
                    id("special-lifecycle"),
                    "Region",
                    "extendedRegion",
                    id("door-region"))));
  }

  @Test
  void protocolStateMachinesAreChecked() {
    assertEquals(
        List.of("PROTOCOL_STATE_MACHINE_CONTENTS"),
        added(
            b -> b.add(id("door-h"), id("door-region"), "Pseudostate", "kind", "shallowHistory")));
    assertEquals(
        List.of("PROTOCOL_STATE_MACHINE_CONTENTS"),
        added(b -> b.part(id("closed-entry"), id("closed"), "entry", "OpaqueBehavior")));
    assertEquals(
        List.of("PROTOCOL_STATE_MACHINE_CONTENTS"),
        added(b -> b.add(id("door-start"), id("door-init"), "Transition", "target", id("closed"))));
    assertEquals(
        List.of("PROTOCOL_TRANSITION_EFFECT"),
        added(
            b -> b.add(id("slam"), id("closed-opened"), "OpaqueBehavior", "body", bodies("slam"))));
    assertEquals(
        List.of("PROTOCOL_TRANSITION_OUTSIDE_PROTOCOL"),
        added(b -> b.add(id("idle-fork"), id("idle"), "ProtocolTransition", "target", id("fork"))));
    assertEquals(
        List.of("PROTOCOL_TRANSITION_OPERATION"),
        added(
            b ->
                b.add(id("close"), id("order"), "Operation", FIRST, "name", "close")
                    .add(id("open-event"), MODEL, "CallEvent", "operation", id("close"))));
    // A protocol state machine is no method and has a context classifier.
    assertEquals(
        List.of("PROTOCOL_STATE_MACHINE_CONTEXT"),
        added(
            b ->
                b.add(id("loose"), MODEL, "ProtocolStateMachine", "name", "Loose")
                    .add(id("loose-region"), id("loose"), "Region")));
    assertEquals(
        List.of(),
        added(
            b ->
                b.add(
                    id("door-port"),
                    id("order"),
                    "Port",
                    "name",
                    "door",
                    "protocol",
                    id("protocol"))));
  }
}
