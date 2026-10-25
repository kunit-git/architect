package dev.architect.validation;

import static dev.architect.testkit.ShopModel.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.*;
import dev.architect.testkit.ShopModel;
import java.util.*;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.Test;

/** Activity rules (ADR 0008 §9, §14). */
class ActivityValidationTest {
  private static final Extensions NONE = Extensions.NONE;

  private static List<Diagnostic> validate(UnaryOperator<ModelSnapshot.Builder> edit) {
    return ModelValidator.validate(edit.apply(ShopModel.snapshot().edit()).build());
  }

  private static List<String> codes(UnaryOperator<ModelSnapshot.Builder> edit) {
    return validate(edit).stream().map(Diagnostic::code).sorted().toList();
  }

  private static ActivityEdge flow(ElementKind kind, UUID source, UUID target) {
    return new ActivityEdge(UUID.randomUUID(), kind, source, "", target, "", "", NONE);
  }

  private static ControlNode control(ElementKind kind) {
    return new ControlNode(UUID.randomUUID(), kind, PLACE_ORDER_ACTIVITY, "", null, null, "", NONE);
  }

  @Test
  void theSampleActivityHasNoFindings() {
    assertEquals(List.of(), ModelValidator.validate(ShopModel.snapshot()));
  }

  @Test
  void ownersEndsAndScopesAreStructural() {
    var other =
        new UmlActivity(UUID.randomUUID(), REQUIREMENTS, "Other", Visibility.PUBLIC, "", NONE);
    var lane = new ActivityPartition(UUID.randomUUID(), other.id(), "Lane", "", NONE);
    var foreign = new OpaqueAction(UUID.randomUUID(), other.id(), "Foreign", null, null, "", NONE);
    var findings =
        validate(
            b ->
                b.put(other)
                    .put(foreign)
                    .put(flow(ElementKind.CONTROL_FLOW, CHECK_OUT, foreign.id())));
    assertEquals(
        List.of("ACTIVITY_EDGE_OUT_OF_SCOPE"), findings.stream().map(Diagnostic::code).toList());
    assertTrue(ModelValidator.isStructural(findings.getFirst()));
    assertTrue(
        findings.getFirst().message().contains("'Foreign', which is a node of activity 'Other'"),
        findings.getFirst().message());
    assertEquals(
        List.of("PARTITION_OUT_OF_SCOPE"),
        codes(
            b ->
                b.put(other)
                    .put(lane)
                    .put(
                        new OpaqueAction(
                            CHECK_OUT,
                            PLACE_ORDER_ACTIVITY,
                            "Check out",
                            lane.id(),
                            null,
                            "",
                            NONE))));
    // Top-level content may be owned by a package, but not by an interface (ADR 0008 §14).
    assertEquals(
        List.of("INVALID_OWNER_KIND"),
        codes(
            b -> b.put(new OpaqueAction(UUID.randomUUID(), I_ORDERS, "A", null, null, "", NONE))));
    assertEquals(
        List.of("INVALID_REFERENCE_KIND"),
        codes(b -> b.put(flow(ElementKind.CONTROL_FLOW, CHECK_OUT, CUSTOMER))));
    assertEquals(
        List.of("INVALID_OWNER_KIND"),
        codes(
            b -> b.put(new ActivityPartition(UUID.randomUUID(), REQUIREMENTS, "Lane", "", NONE))));
    // Two actions of one activity may share a name: activity nodes are not namespace members.
    assertEquals(
        List.of(),
        codes(
            b ->
                b.put(
                    new OpaqueAction(
                        UUID.randomUUID(),
                        PLACE_ORDER_ACTIVITY,
                        "Check out",
                        null,
                        null,
                        "",
                        NONE))));
  }

  @Test
  void controlNodeEdgesFollowUml() {
    var initial = control(ElementKind.INITIAL_NODE);
    var finalNode = control(ElementKind.ACTIVITY_FINAL_NODE);
    var findings =
        validate(
            b ->
                b.put(initial)
                    .put(finalNode)
                    .put(flow(ElementKind.CONTROL_FLOW, CHECK_OUT, initial.id()))
                    .put(flow(ElementKind.CONTROL_FLOW, DONE, finalNode.id()))
                    // A second flow into the fork and out of the join.
                    .put(flow(ElementKind.CONTROL_FLOW, CHECK_OUT, FULFIL_FORK))
                    .put(flow(ElementKind.CONTROL_FLOW, FULFIL_JOIN, DONE)));
    assertEquals(
        List.of(
            "FINAL_NODE_OUTGOING",
            "INITIAL_NODE_INCOMING",
            "INVALID_CONTROL_NODE_EDGES",
            "INVALID_CONTROL_NODE_EDGES"),
        findings.stream().map(Diagnostic::code).sorted().toList());
    assertTrue(findings.stream().allMatch(d -> d.severity() == Severity.ERROR));
    assertTrue(findings.stream().noneMatch(ModelValidator::isStructural));
    var messages = findings.stream().map(Diagnostic::message).toList();
    assertTrue(
        messages.contains("Fork node has 2 incoming flows; at most one"), messages.toString());
    assertTrue(messages.contains("Initial node has incoming flows"), messages.toString());
  }

  @Test
  void flowKindsMatchTheirEndsAndCallsNeedABehavior() {
    var findings =
        validate(
            b ->
                b.put(flow(ElementKind.CONTROL_FLOW, CONFIRM_ORDER, ORDER_OBJECT))
                    .put(flow(ElementKind.OBJECT_FLOW, FILL_CART, CHECK_OUT))
                    .put(
                        new CallBehaviorAction(
                            PAY_CALL, PLACE_ORDER_ACTIVITY, "Pay", null, null, SHOP, "", NONE)));
    assertEquals(
        List.of(
            "INVALID_CONTROL_FLOW",
            "OBJECT_FLOW_WITHOUT_OBJECT_NODE",
            "UNBOUND_CALL_BEHAVIOR_ACTION"),
        findings.stream().map(Diagnostic::code).sorted().toList());
    var severities = new HashMap<String, Severity>();
    findings.forEach(d -> severities.put(d.code(), d.severity()));
    assertEquals(Severity.ERROR, severities.get("INVALID_CONTROL_FLOW"));
    assertEquals(Severity.WARNING, severities.get("OBJECT_FLOW_WITHOUT_OBJECT_NODE"));
    assertEquals(Severity.WARNING, severities.get("UNBOUND_CALL_BEHAVIOR_ACTION"));
  }

  @Test
  void callOperationActionsNeedAnOperation() {
    var unbound =
        new CallOperationAction(
            RESERVE_STOCK, PLACE_ORDER_ACTIVITY, "Reserve stock", null, null, SHOP, "", NONE);
    var findings = validate(b -> b.put(unbound));
    assertEquals(
        List.of("UNBOUND_CALL_OPERATION_ACTION"), findings.stream().map(Diagnostic::code).toList());
    assertEquals(Severity.WARNING, findings.getFirst().severity());
    assertFalse(ModelValidator.isStructural(findings.getFirst()));
    assertEquals(
        "Call operation action 'Reserve stock' does not call an operation",
        findings.getFirst().message());
    // Calling anything but an operation is structural.
    var activity =
        new CallOperationAction(
            RESERVE_STOCK,
            PLACE_ORDER_ACTIVITY,
            "Reserve stock",
            PAY_ACTIVITY,
            null,
            null,
            "",
            NONE);
    var wrong = validate(b -> b.put(activity));
    assertEquals(List.of("INVALID_REFERENCE_KIND"), wrong.stream().map(Diagnostic::code).toList());
    assertTrue(ModelValidator.isStructural(wrong.getFirst()));
  }

  @Test
  void dataTypesBelongToPackagesAndOwnMembers() {
    var nested = new UmlDataType(UUID.randomUUID(), ORDER, "Nested", Visibility.PUBLIC, "", NONE);
    assertEquals(List.of("INVALID_OWNER_KIND"), codes(b -> b.put(nested)));
  }

  @Test
  void actionsInALaneShouldBeFunctionsOfWhatExecutesThem() {
    // An opaque action in the Shop's lane is not one of its functions.
    var stamp =
        new OpaqueAction(UUID.randomUUID(), PLACE_ORDER_ACTIVITY, "Stamp", null, SHOP, "", NONE);
    var findings = validate(b -> b.put(stamp));
    assertEquals(
        List.of("ACTION_NOT_A_FUNCTION"), findings.stream().map(Diagnostic::code).toList());
    assertEquals(Severity.WARNING, findings.getFirst().severity());
    assertFalse(ModelValidator.isStructural(findings.getFirst()));
    assertEquals(List.of(stamp.id(), SHOP), findings.getFirst().ids());
    assertEquals(
        "'Stamp' is executed by 'Shop' but does not call one of its operations or activities; make"
            + " it a call operation or call behavior action of 'Shop'",
        findings.getFirst().message());
    // In an actor's lane, or in no lane, an opaque action is fine; so are control nodes.
    assertEquals(
        List.of(),
        codes(
            b ->
                b.put(
                    new OpaqueAction(
                        stamp.id(), PLACE_ORDER_ACTIVITY, "Stamp", null, CUSTOMER, "", NONE))));
    assertEquals(
        List.of(),
        codes(
            b ->
                b.put(
                    new OpaqueAction(
                        stamp.id(), PLACE_ORDER_ACTIVITY, "Stamp", null, null, "", NONE))));

    // Calls: an operation of the class itself, inherited, or of an interface the component or
    // one of its parts provides; an activity it owns, also through its use cases.
    var addressFormat = dev.architect.testkit.Ids.of("shop:operation:Address.format");
    var authorize = dev.architect.testkit.Ids.of("shop:operation:IPayments.authorize");
    var number =
        new CallOperationAction(
            UUID.randomUUID(),
            PLACE_ORDER_ACTIVITY,
            "Format",
            addressFormat,
            null,
            ORDER,
            "",
            NONE);
    assertEquals(List.of("ACTION_NOT_A_FUNCTION"), codes(b -> b.put(number)));
    var shopCall =
        new CallOperationAction(
            UUID.randomUUID(), PLACE_ORDER_ACTIVITY, "Pay", authorize, null, SHOP, "", NONE);
    assertEquals(List.of(), codes(b -> b.put(shopCall)), "PaymentGateway is a part of the Shop");
    var gateway =
        new CallOperationAction(
            UUID.randomUUID(),
            PLACE_ORDER_ACTIVITY,
            "Reserve",
            RESERVE_OPERATION,
            null,
            PAYMENT_GATEWAY,
            "",
            NONE);
    assertEquals(List.of("ACTION_NOT_A_FUNCTION"), codes(b -> b.put(gateway)));
    var payByOrder =
        new CallBehaviorAction(
            UUID.randomUUID(), PLACE_ORDER_ACTIVITY, "Pay", PAY_ACTIVITY, null, ORDER, "", NONE);
    assertEquals(List.of("ACTION_NOT_A_FUNCTION"), codes(b -> b.put(payByOrder)));

    // An object's functions are its classifier's; an unclassified object has none.
    var lifecycle =
        new UmlActivity(UUID.randomUUID(), ORDER, "Archive", Visibility.PUBLIC, "", NONE);
    var archive =
        new CallBehaviorAction(
            UUID.randomUUID(),
            PLACE_ORDER_ACTIVITY,
            "Archive",
            lifecycle.id(),
            null,
            ORDER_42,
            "",
            NONE);
    assertEquals(List.of(), codes(b -> b.put(lifecycle).put(archive)));
    var nobody = new InstanceSpecification(UUID.randomUUID(), DOMAIN, "x", null, "", NONE);
    var byNobody =
        new CallBehaviorAction(
            archive.id(),
            PLACE_ORDER_ACTIVITY,
            "Archive",
            lifecycle.id(),
            null,
            nobody.id(),
            "",
            NONE);
    var unclassified = validate(b -> b.put(lifecycle).put(nobody).put(byNobody));
    assertEquals(
        List.of("ACTION_NOT_A_FUNCTION"), unclassified.stream().map(Diagnostic::code).toList());
    assertTrue(unclassified.getFirst().message().contains("that object has no class"));
  }

  @Test
  void topLevelContentLivesOutsideActivities() {
    // Nodes and a flow owned by a package: valid; a flow joining one to an activity's node, or
    // a node outside activities in a partition, is structural.
    var a = new OpaqueAction(UUID.randomUUID(), REQUIREMENTS, "Receive", null, CUSTOMER, "", NONE);
    var c =
        new ControlNode(
            UUID.randomUUID(), ElementKind.INITIAL_NODE, REQUIREMENTS, "", null, null, "", NONE);
    var ok =
        new ActivityEdge(
            UUID.randomUUID(), ElementKind.CONTROL_FLOW, c.id(), "", a.id(), "", "", NONE);
    assertEquals(List.of(), codes(b -> b.put(a).put(c).put(ok)));
    var crossing =
        new ActivityEdge(
            UUID.randomUUID(), ElementKind.CONTROL_FLOW, a.id(), "", CHECK_OUT, "", "", NONE);
    var findings = validate(b -> b.put(a).put(crossing));
    assertEquals(
        List.of("ACTIVITY_EDGE_OUT_OF_SCOPE"), findings.stream().map(Diagnostic::code).toList());
    assertTrue(ModelValidator.isStructural(findings.getFirst()));
    var lane = new ActivityPartition(UUID.randomUUID(), PLACE_ORDER_ACTIVITY, "Lane", "", NONE);
    var inLane = new OpaqueAction(a.id(), REQUIREMENTS, "Receive", lane.id(), null, "", NONE);
    assertEquals(List.of("PARTITION_OUT_OF_SCOPE"), codes(b -> b.put(lane).put(inLane)));
  }
}
