package dev.architect.profile.uml;

import static dev.architect.profile.uml.UmlModels.end;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.OrderKey;
import dev.architect.model.generic.Item;
import dev.architect.testkit.Ids;
import java.util.*;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.Test;

/**
 * Milestone 4c evidence for the actions of UML clause 16 other than calls: structural feature,
 * variable, link, object and event actions, and conditional, loop, sequence and expansion nodes.
 * The constraints are rules or checks ({@link UmlActionChecks}).
 */
class UmlActionsTest {
  static final UUID MODEL = Ids.of("actions:model");
  static final OrderKey FIRST = UmlMetamodelTest.FIRST;
  static final OrderKey SECOND = UmlMetamodelTest.SECOND;
  static final OrderKey P1 = new OrderKey("G");
  static final OrderKey P2 = new OrderKey("V");
  static final OrderKey P3 = new OrderKey("k");

  private static UUID id(String label) {
    return Ids.of("actions:" + label);
  }

  /**
   * Order's activity Work reads and adds to its total, reads a variable, creates a line and links
   * it to the order, accepts and sends a Ping, tests identity, yields a value, and has a
   * conditional node, a loop node, a sequence node and an expansion region.
   */
  static UmlModels base() {
    return UmlModels.create(MODEL, "Shop")
        .add(id("boolean"), MODEL, "PrimitiveType", "name", "Boolean")
        .add(id("integer"), MODEL, "PrimitiveType", "name", "Integer")
        .add(id("natural"), MODEL, "PrimitiveType", "name", "UnlimitedNatural")
        .add(id("order"), MODEL, "Class", "name", "Order")
        .add(id("total"), id("order"), "Property", FIRST, "name", "total", "type", id("integer"))
        .add(
            id("secret"),
            id("order"),
            "Property",
            SECOND,
            "name",
            "secret",
            "type",
            id("integer"),
            "visibility",
            "private")
        .add(id("line"), MODEL, "Class", "name", "Line")
        .association(
            id("owns"),
            id("order"),
            "owns",
            end(id("owns-0")),
            end(id("owns-1")).type(id("line")).multiplicity("0..*").asNavigable())
        .add(id("ping"), MODEL, "Signal", "name", "Ping")
        .add(id("n"), id("ping"), "Property", FIRST, "name", "n", "type", id("integer"))
        .add(id("ping-event"), MODEL, "SignalEvent", "name", "ping", "signal", id("ping"))
        .add(id("work"), id("order"), "Activity", "name", "Work")
        .add(id("v"), id("work"), "Variable", "name", "count", "type", id("integer"))
        // Structural features and variables.
        .add(
            id("read"),
            id("work"),
            "ReadStructuralFeatureAction",
            "name",
            "Read total",
            "structuralFeature",
            id("total"))
        .add(id("read-o"), id("read"), "InputPin", P1, "type", id("order"))
        .add(id("read-r"), id("read"), "OutputPin", P2, "type", id("integer"))
        .add(
            id("add"),
            id("work"),
            "AddStructuralFeatureValueAction",
            "name",
            "Add total",
            "structuralFeature",
            id("total"))
        .part(id("add-o"), id("add"), "object", "InputPin", P1, "type", id("order"))
        .part(id("add-v"), id("add"), "value", "InputPin", P2, "type", id("integer"))
        .add(id("readv"), id("work"), "ReadVariableAction", "name", "Read", "variable", id("v"))
        .add(id("readv-r"), id("readv"), "OutputPin", P1, "type", id("integer"))
        // Objects and links.
        .add(
            id("create"),
            id("work"),
            "CreateObjectAction",
            "name",
            "Create",
            "classifier",
            id("line"))
        .add(id("create-r"), id("create"), "OutputPin", P1, "type", id("line"))
        .add(
            id("link"),
            id("work"),
            "CreateLinkAction",
            "name",
            "Link",
            "association",
            id("owns"),
            "endData",
            List.of(
                UmlModels.member(id("link-d0"), "value", id("link-a"), "isReplaceAll", false),
                UmlModels.member(id("link-d1"), "value", id("link-b"), "isReplaceAll", false)))
        .add(id("link-a"), id("link"), "InputPin", P1, "type", id("order"))
        .add(id("link-b"), id("link"), "InputPin", P2, "type", id("line"))
        // Events and signals.
        .add(id("accept"), id("work"), "AcceptEventAction", "name", "Accept")
        .add(id("accept-t"), id("accept"), "Trigger", "event", id("ping-event"))
        .add(id("accept-r"), id("accept"), "OutputPin", P1, "type", id("ping"))
        .add(id("send"), id("work"), "SendSignalAction", "name", "Send", "signal", id("ping"))
        .part(id("send-t"), id("send"), "target", "InputPin", P1, "type", id("order"))
        .part(id("send-n"), id("send"), "argument", "InputPin", P2, "type", id("integer"))
        .add(id("same"), id("work"), "TestIdentityAction", "name", "Same")
        .part(id("same-1"), id("same"), "first", "InputPin", P1)
        .part(id("same-2"), id("same"), "second", "InputPin", P2)
        .add(id("same-r"), id("same"), "OutputPin", P3, "type", id("boolean"))
        .add(id("value"), id("work"), "ValueSpecificationAction", "name", "One")
        .add(id("value-v"), id("value"), "LiteralInteger", FIRST, "value", 1)
        .add(id("value-r"), id("value"), "OutputPin", P1, "type", id("integer"))
        // Structured nodes.
        .add(id("cond"), id("work"), "ConditionalNode", "name", "If")
        .add(id("check"), id("cond"), "OpaqueAction", "name", "Check")
        .add(id("check-d"), id("check"), "OutputPin", P1, "type", id("boolean"))
        .add(id("act"), id("cond"), "OpaqueAction", "name", "Act")
        .add(
            id("clause"),
            id("cond"),
            "Clause",
            "test",
            List.of(id("check")),
            "body",
            List.of(id("act")),
            "decider",
            id("check-d"))
        .add(
            id("loop"),
            id("work"),
            "LoopNode",
            "name",
            "Loop",
            "setupPart",
            List.of(id("setup")),
            "test",
            List.of(id("more")),
            "bodyPart",
            List.of(id("step")),
            "decider",
            id("more-d"))
        .add(id("setup"), id("loop"), "OpaqueAction", "name", "Setup")
        .add(id("more"), id("loop"), "OpaqueAction", "name", "More")
        .add(id("more-d"), id("more"), "OutputPin", P1, "type", id("boolean"))
        .add(id("step"), id("loop"), "OpaqueAction", "name", "Step")
        .add(
            id("seq"),
            id("work"),
            "SequenceNode",
            "name",
            "Seq",
            "executableNode",
            List.of(id("first"), id("then")))
        .add(id("first"), id("seq"), "OpaqueAction", "name", "First")
        .add(id("then"), id("seq"), "OpaqueAction", "name", "Then")
        .add(id("each"), id("work"), "ExpansionRegion", "name", "Each")
        .add(
            id("items"),
            id("work"),
            "ExpansionNode",
            "name",
            "items",
            "type",
            id("line"),
            "regionAsInput",
            id("each"));
  }

  static List<String> codes(UmlModels b) {
    return UmlActivitiesTest.codes(b.build());
  }

  static List<String> added(UnaryOperator<UmlModels> edit) {
    return UmlActivitiesTest.added(UmlActionsTest::base, edit);
  }

  @Test
  void theBaseModelHasNoFindings() {
    assertEquals(List.of(), codes(base()));
  }

  @Test
  void queriesFollowTheStructuredNodesAndCalls() {
    var s = base().build();
    var uml = Uml.of(s.environment(), s);
    var a = UmlActivities.of(uml);
    Function<String, Item> item = l -> s.item(id(l)).orElseThrow();
    assertEquals(List.of(item.apply("items")), a.expansionNodes(item.apply("each"), true));
    assertEquals(List.of(), a.expansionNodes(item.apply("each"), false));
    assertEquals(List.of(item.apply("cond")), a.allActions(item.apply("cond")));
    assertEquals(3, a.allActions(item.apply("seq")).size());
    assertEquals(List.of(item.apply("read-o")), a.input(item.apply("read")));
    assertEquals(id("order"), a.context(item.apply("read")).id());
    var later =
        UmlModels.edit(s)
            .add(id("c2"), id("cond"), "Clause", "predecessorClause", List.of(id("clause")))
            .build();
    var u2 = Uml.of(later.environment(), later);
    assertEquals(
        List.of(id("c2")),
        UmlActivities.of(u2).successorClauses(later.item(id("clause")).orElseThrow()).stream()
            .map(Item::id)
            .toList());
  }

  @Test
  void missingPinsAndReferencesAreWarnings() {
    assertEquals(
        List.of("ACTION_PIN_MISSING", "ACTION_REFERENCE_MISSING"),
        added(b -> b.add(id("x"), id("work"), "ReadStructuralFeatureAction", "name", "X")));
    assertEquals(List.of("ACTION_PIN_MISSING"), added(b -> b.remove(id("send-n"))));
    assertEquals(List.of("ACTION_PIN_MISSING"), added(b -> b.remove(id("items"))));
    assertEquals(
        List.of("ACTION_REFERENCE_MISSING"),
        added(
            b ->
                b.add(
                        id("link"),
                        id("work"),
                        "CreateLinkAction",
                        "name",
                        "Link",
                        "association",
                        id("owns"),
                        "endData",
                        List.of(
                            UmlModels.member(
                                id("link-d0"), "value", id("link-a"), "isReplaceAll", false)))
                    .remove(id("link-b"))));
  }

  @Test
  void structuralFeatureActionsFitTheirFeature() {
    // A private feature of another class, read from an object pin of the wrong type.
    assertEquals(
        List.of("STRUCTURAL_FEATURE_NOT_ACCESSIBLE"),
        added(
            b ->
                b.add(
                        id("read"),
                        id("work"),
                        "ReadStructuralFeatureAction",
                        "name",
                        "Read total",
                        "structuralFeature",
                        id("n"))
                    .add(id("read-r"), id("read"), "OutputPin", P2, "type", id("integer"))));
    assertEquals(
        List.of("ACTION_PIN_MISMATCH"),
        added(b -> b.add(id("read-r"), id("read"), "OutputPin", P2, "type", id("boolean"))));
    assertEquals(
        List.of("STRUCTURAL_FEATURE_STATIC", "STRUCTURAL_FEATURE_STATIC"),
        added(
            b ->
                b.add(
                    id("total"),
                    id("order"),
                    "Property",
                    FIRST,
                    "name",
                    "total",
                    "type",
                    id("integer"),
                    "isStatic",
                    true)));
    assertEquals(
        List.of("INSERT_AT_UNORDERED"),
        added(
            b ->
                b.part(
                    id("add-at"), id("add"), "insertAt", "InputPin", P3, "type", id("natural"))));
    assertEquals(
        List.of("ACTION_PIN_MISMATCH"),
        added(b -> b.part(id("add-v"), id("add"), "value", "InputPin", P2, "type", id("boolean"))));
  }

  @Test
  void variableActionsStayInTheirScope() {
    assertEquals(
        List.of("VARIABLE_OUT_OF_SCOPE"),
        added(b -> b.add(id("v"), id("seq"), "Variable", "name", "count", "type", id("integer"))));
    assertEquals(
        List.of("ACTION_PIN_MISMATCH"),
        added(b -> b.add(id("readv-r"), id("readv"), "OutputPin", P1, "type", id("boolean"))));
  }

  @Test
  void linkEndDataMatchTheAssociation() {
    assertEquals(
        List.of("LINK_END_DATA"),
        added(b -> b.add(id("link-b"), id("link"), "InputPin", P2, "type", id("order"))));
    assertEquals(
        List.of("LINK_END_DATA"),
        added(b -> b.add(id("link-c"), id("link"), "InputPin", P3, "type", id("line"))));
    assertEquals(
        List.of("CREATE_LINK_ASSOCIATION"),
        added(
            b ->
                b.add(
                        id("link-object"),
                        id("work"),
                        "CreateLinkObjectAction",
                        "name",
                        "Link object",
                        "association",
                        id("owns"),
                        "endData",
                        List.of(
                            UmlModels.member(
                                id("lo-d0"), "value", id("lo-a"), "isReplaceAll", false),
                            UmlModels.member(
                                id("lo-d1"), "value", id("lo-b"), "isReplaceAll", false)))
                    .add(id("lo-a"), id("link-object"), "InputPin", P1, "type", id("order"))
                    .add(id("lo-b"), id("link-object"), "InputPin", P2, "type", id("line"))
                    .add(id("lo-r"), id("link-object"), "OutputPin", P3, "type", id("owns"))));
    // Reading the line end: one open end, navigable, typed by Line.
    UnaryOperator<UmlModels> read =
        b ->
            b.add(
                    id("rl"),
                    id("work"),
                    "ReadLinkAction",
                    "name",
                    "Lines",
                    "association",
                    id("owns"),
                    "endData",
                    List.of(
                        UmlModels.member(id("rl-d0"), "value", id("rl-a")),
                        UmlModels.member(id("rl-d1"))))
                .add(id("rl-a"), id("rl"), "InputPin", P1, "type", id("order"))
                .add(
                    id("rl-r"),
                    id("rl"),
                    "OutputPin",
                    P2,
                    "type",
                    id("line"),
                    "multiplicity",
                    "0..*");
    assertEquals(List.of(), added(read));
    assertEquals(
        List.of("LINK_END_DATA"),
        added(b -> read.apply(b).add(id("rl-r"), id("rl"), "OutputPin", P2, "type", id("line"))));
  }

  @Test
  void objectAndEventActionsTypeTheirPins() {
    assertEquals(
        List.of("ACTION_PIN_MISMATCH"),
        added(b -> b.add(id("create-r"), id("create"), "OutputPin", P1, "type", id("order"))));
    assertEquals(
        List.of("CREATE_OBJECT_CLASSIFIER"),
        added(b -> b.add(id("line"), MODEL, "Class", "name", "Line", "isAbstract", true)));
    assertEquals(
        List.of("ACTION_PIN_MISMATCH"),
        added(b -> b.part(id("same-1"), id("same"), "first", "InputPin", P1, "type", id("order"))));
    assertEquals(
        List.of("ACTION_PIN_MISMATCH"),
        added(
            b -> b.part(id("send-n"), id("send"), "argument", "InputPin", P2, "type", id("line"))));
    assertEquals(
        List.of("ACCEPT_EVENT_RESULTS"),
        added(b -> b.add(id("accept-r2"), id("accept"), "OutputPin", P2, "type", id("ping"))));
    assertEquals(
        List.of("ACCEPT_EVENT_UNMARSHALL"),
        added(
            b ->
                b.add(
                        id("accept"),
                        id("work"),
                        "AcceptEventAction",
                        "name",
                        "Accept",
                        "isUnmarshall",
                        true)
                    .add(id("accept-t2"), id("accept"), "Trigger", "event", id("ping-event"))));
    // Unmarshalling Ping yields its attribute n, an Integer.
    assertEquals(
        List.of("ACTION_PIN_MISMATCH"),
        added(
            b ->
                b.add(
                    id("accept"),
                    id("work"),
                    "AcceptEventAction",
                    "name",
                    "Accept",
                    "isUnmarshall",
                    true)));
    assertEquals(
        List.of("ACTION_PIN_MISSING", "READ_SELF_CONTEXT"),
        added(b -> b.add(id("self"), MODEL, "ReadSelfAction", "name", "Self")));
  }

  @Test
  void conditionalAndLoopNodesPartitionTheirNodes() {
    assertEquals(
        List.of("CONDITIONAL_NODE_CLAUSES"),
        added(b -> b.add(id("stray"), id("cond"), "OpaqueAction", "name", "Stray")));
    assertEquals(
        List.of("CLAUSE_TEST_AND_BODY"),
        added(
            b ->
                b.add(
                    id("clause"),
                    id("cond"),
                    "Clause",
                    "test",
                    List.of(id("check")),
                    "body",
                    List.of(id("act"), id("check")),
                    "decider",
                    id("check-d"))));
    assertEquals(
        List.of("CONDITIONAL_NODE_CLAUSES"),
        added(
            b ->
                b.add(
                    id("clause"),
                    id("cond"),
                    "Clause",
                    "test",
                    List.of(id("check")),
                    "body",
                    List.of(id("act")),
                    "decider",
                    id("check-d"),
                    "predecessorClause",
                    List.of(id("clause")))));
    assertEquals(
        List.of("CONDITIONAL_NODE_PINS"),
        added(b -> b.part(id("cond-in"), id("cond"), "structuredNodeInput", "InputPin", P1)));
    assertEquals(
        List.of("LOOP_NODE_PARTS"),
        added(b -> b.add(id("stray"), id("loop"), "OpaqueAction", "name", "Stray")));
    assertEquals(
        List.of("LOOP_NODE_PARTS", "LOOP_NODE_PARTS", "LOOP_NODE_PARTS"),
        added(b -> b.part(id("loop-v"), id("loop"), "loopVariable", "OutputPin", P1)));
  }

  @Test
  void sequencesListTheirNodesAndExpansionNodesBelongToOneRegion() {
    assertEquals(
        List.of("SEQUENCE_NODE_ORDER"),
        added(b -> b.add(id("later"), id("seq"), "OpaqueAction", "name", "Later")));
    assertEquals(
        List.of("EXPANSION_NODE_REGION"),
        added(
            b ->
                b.add(
                    id("items"),
                    id("work"),
                    "ExpansionNode",
                    "name",
                    "items",
                    "regionAsInput",
                    id("each"),
                    "regionAsOutput",
                    id("each"))));
  }
}
