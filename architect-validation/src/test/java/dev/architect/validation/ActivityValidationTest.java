package dev.architect.validation;

import static dev.architect.testkit.ShopModel.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.*;
import dev.architect.testkit.ShopModel;
import java.util.*;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.Test;

/** Activity rules (ADR 0008 §9). */
class ActivityValidationTest {
  private static final Extensions NONE = Extensions.NONE;

  private static List<Diagnostic> validate(UnaryOperator<ModelSnapshot.Builder> edit) {
    return ModelValidator.validate(edit.apply(ShopModel.snapshot().edit()).build());
  }

  private static List<String> codes(UnaryOperator<ModelSnapshot.Builder> edit) {
    return validate(edit).stream().map(Diagnostic::code).sorted().toList();
  }

  private static ActivityEdge flow(ElementKind kind, UUID source, UUID target) {
    return new ActivityEdge(
        UUID.randomUUID(), kind, PLACE_ORDER_ACTIVITY, "", source, target, "", "", NONE);
  }

  private static ControlNode control(ElementKind kind) {
    return new ControlNode(UUID.randomUUID(), kind, PLACE_ORDER_ACTIVITY, "", null, "", NONE);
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
    var foreign = new OpaqueAction(UUID.randomUUID(), other.id(), "Foreign", null, "", NONE);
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
        findings.getFirst().message().contains("'Foreign', which is not a node of that activity"),
        findings.getFirst().message());
    assertEquals(
        List.of("PARTITION_OUT_OF_SCOPE"),
        codes(
            b ->
                b.put(other)
                    .put(lane)
                    .put(
                        new OpaqueAction(
                            CHECK_OUT, PLACE_ORDER_ACTIVITY, "Check out", lane.id(), "", NONE))));
    assertEquals(
        List.of("INVALID_OWNER_KIND"),
        codes(b -> b.put(new OpaqueAction(UUID.randomUUID(), REQUIREMENTS, "A", null, "", NONE))));
    assertEquals(
        List.of("INVALID_REFERENCE_KIND"),
        codes(b -> b.put(flow(ElementKind.CONTROL_FLOW, CHECK_OUT, CUSTOMER_LANE))));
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
                        UUID.randomUUID(), PLACE_ORDER_ACTIVITY, "Check out", null, "", NONE))));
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
                            PAY_CALL, PLACE_ORDER_ACTIVITY, "Pay", null, SHOP_LANE, "", NONE)));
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
}
