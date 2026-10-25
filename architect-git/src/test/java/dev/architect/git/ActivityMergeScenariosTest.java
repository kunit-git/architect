package dev.architect.git;

import static dev.architect.testkit.ShopModel.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.*;
import dev.architect.model.*;
import dev.architect.storage.*;
import dev.architect.testkit.*;
import dev.architect.validation.ModelValidator;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 * Activities on branches with the real Git (ADR 0008 §9): new nodes and flows are new files; clean
 * textual merges that connect a flow across activities or put a node in another activity's
 * partition fail validation and stay repairable, and one that gives a fork a second incoming flow
 * is reported; disjoint edits of one flow merge field by field.
 */
class ActivityMergeScenariosTest {
  @TempDir Path temp;
  GitRepo git;
  Path model;

  @BeforeEach
  void base() throws Exception {
    git = GitRepo.init(temp.resolve("repo"));
    model = git.dir().resolve("shop");
    try (var store = ModelStore.create(model, MODEL, "Shop")) {
      store.save(ShopModel.snapshot());
    }
    git.commitAll("Sample shop model");
    git.require("branch", "alice");
  }

  List<String> contribute(String branch, String message, List<Command> edits) throws Exception {
    git.require("checkout", "-q", branch);
    try (var session = ModelSession.open(model)) {
      session.execute(message, edits);
      session.save();
    }
    git.commitAll(message);
    return git.lastCommitPaths();
  }

  ModelSnapshot mergeAlice() throws Exception {
    var merge = git.run("merge", "--no-edit", "alice");
    assertTrue(merge.ok(), "the textual merge is clean: " + merge.output());
    var load = ModelReader.load(model);
    assertEquals(List.of(), load.diagnostics());
    return load.snapshot();
  }

  static List<String> errors(ModelSnapshot snapshot) {
    return ModelValidator.validate(snapshot).stream()
        .filter(Diagnostic::isError)
        .map(Diagnostic::code)
        .toList();
  }

  static CreateElement flow(UUID id, UUID source, UUID target) {
    return new CreateElement(
        id, ElementKind.CONTROL_FLOW, source, Map.of("targetId", target), null);
  }

  @Test
  void nodesAndFlowsAddedOnTwoBranchesMergeAsNewFiles() throws Exception {
    var notify = Ids.of("merge:action:Notify");
    var alicePaths =
        contribute(
            "alice",
            "Notify the customer",
            List.of(
                new CreateElement(
                    notify,
                    ElementKind.OPAQUE_ACTION,
                    PLACE_ORDER_ACTIVITY,
                    Map.of("name", "Notify customer", "responsibleId", CUSTOMER),
                    null),
                flow(Ids.of("merge:flow:confirm-notify"), CONFIRM_ORDER, notify)));
    assertEquals(2, alicePaths.size(), "two new files: " + alicePaths);
    var bobPaths =
        contribute(
            "main",
            "Guard the fork",
            List.of(new SetProperty(Ids.of("shop:flow:merge-fork"), "guard", "cart valid")));
    assertEquals(1, bobPaths.size(), "only the flow's record changes: " + bobPaths);

    var merged = mergeAlice();
    assertEquals(List.of(), ModelValidator.validate(merged));
    assertEquals(PLACE_ORDER_ACTIVITY, merged.elements().get(notify).ownerId());
  }

  @Test
  void aCleanMergeThatCallsADeletedOperationFailsValidation() throws Exception {
    // Alice: calls IPayments::authorize from a new action. Bob: deletes that operation. Each
    // branch is valid; together the call names a missing operation.
    var authorize = Ids.of("shop:operation:IPayments.authorize");
    var call = Ids.of("merge:action:Authorize");
    var alicePaths =
        contribute(
            "alice",
            "Authorize the payment",
            List.of(
                new CreateElement(
                    call,
                    ElementKind.CALL_OPERATION_ACTION,
                    PLACE_ORDER_ACTIVITY,
                    Map.of("name", "Authorize", "operationId", authorize, "responsibleId", SHOP),
                    null)));
    assertEquals(1, alicePaths.size(), "one new file: " + alicePaths);
    contribute("main", "Drop authorize", List.of(Delete.of(authorize)));
    var merged = mergeAlice();
    assertEquals(List.of("DANGLING_REFERENCE"), errors(merged));
    try (var session = ModelSession.open(model)) {
      session.execute("Repair", List.of(new SetProperty(call, "operationId", null)));
      session.save();
    }
    var repaired = ModelReader.load(model).snapshot();
    assertEquals(List.of(), errors(repaired));
    assertEquals(
        List.of("UNBOUND_CALL_OPERATION_ACTION"),
        ModelValidator.validate(repaired).stream().map(Diagnostic::code).toList());
  }

  @Test
  void aCleanMergeThatConnectsTwoActivitiesFailsValidation() throws Exception {
    // Alice: adds a flow from Check out to Pay's call. Bob: moves the Pay call into the Pay
    // activity (after removing its flows). Each branch is valid; together the flow crosses
    // activities.
    var crossing = Ids.of("merge:flow:checkout-pay");
    contribute("alice", "Pay right after checkout", List.of(flow(crossing, CHECK_OUT, PAY_CALL)));
    contribute(
        "main",
        "Move the call",
        List.of(
            Delete.of(Ids.of("shop:flow:fork-pay")),
            Delete.of(Ids.of("shop:flow:pay-join")),
            new SetProperty(PAY_CALL, "partitionId", null),
            new SetProperty(PAY_CALL, "behaviorId", null),
            Move.to(PAY_CALL, PAY_ACTIVITY)));
    var merged = mergeAlice();
    assertEquals(List.of("ACTIVITY_EDGE_OUT_OF_SCOPE"), errors(merged));
    try (var session = ModelSession.open(model)) {
      session.execute("Repair", List.of(Delete.of(crossing)));
      session.save();
    }
    assertEquals(List.of(), errors(ModelReader.load(model).snapshot()));
  }

  @Test
  void aCleanMergeThatPutsANodeInAnotherActivitysPartitionFailsValidation() throws Exception {
    // Shared base: a (legacy) Desk partition. Alice: adds an action in it. Bob: moves the
    // partition to the Pay activity. Each branch is valid; together Alice's action is in a
    // partition of another activity.
    var desk = Ids.of("merge:partition:Desk");
    contribute(
        "main",
        "Add a desk",
        List.of(
            new CreateElement(
                desk,
                ElementKind.ACTIVITY_PARTITION,
                PLACE_ORDER_ACTIVITY,
                Map.of("name", "Desk"),
                null)));
    git.require("branch", "-f", "alice");
    var browse = Ids.of("merge:action:Browse");
    contribute(
        "alice",
        "Browse first",
        List.of(
            new CreateElement(
                browse,
                ElementKind.OPAQUE_ACTION,
                PLACE_ORDER_ACTIVITY,
                Map.of("name", "Browse", "partitionId", desk),
                null)));
    contribute("main", "The desk belongs to paying", List.of(Move.to(desk, PAY_ACTIVITY)));
    var merged = mergeAlice();
    assertEquals(List.of("PARTITION_OUT_OF_SCOPE"), errors(merged));
    try (var session = ModelSession.open(model)) {
      session.execute("Repair", List.of(new SetProperty(browse, "partitionId", null)));
      session.save();
    }
    assertEquals(List.of(), errors(ModelReader.load(model).snapshot()));
  }

  @Test
  void twoBranchesEachAddingAnIncomingFlowLeaveTheForkWithTwo() throws Exception {
    // Shared base: a new fork without flows. Each branch gives it one incoming flow; the merge
    // keeps both (a semantic error: it never blocks the merge itself).
    var fork = Ids.of("merge:fork:Audit");
    contribute(
        "main",
        "Add a fork",
        List.of(
            new CreateElement(fork, ElementKind.FORK_NODE, PLACE_ORDER_ACTIVITY, Map.of(), null)));
    git.require("branch", "-f", "alice");
    contribute(
        "alice",
        "Audit after the voucher",
        List.of(flow(Ids.of("merge:flow:voucher-audit"), APPLY_VOUCHER_ACTION, fork)));
    contribute(
        "main",
        "Audit after the confirmation",
        List.of(flow(Ids.of("merge:flow:confirm-audit"), CONFIRM_ORDER, fork)));
    var merged = mergeAlice();
    assertEquals(List.of("INVALID_CONTROL_NODE_EDGES"), errors(merged));
  }

  @Test
  void disjointEditsOfOneFlowMergeFieldByFieldAndDiffByElement() throws Exception {
    var base = ShopModel.snapshot();
    var original = (ActivityEdge) base.elements().get(Ids.of("shop:flow:decision-merge"));
    var ours =
        base.edit()
            .put((ActivityEdge) ElementProperties.with(original, "name", "no voucher"))
            .build();
    var theirs =
        base.edit()
            .put((ActivityEdge) ElementProperties.with(original, "guard", "no voucher entered"))
            .build();
    var merge = SemanticMerge.merge(base, ours, theirs);
    assertFalse(merge.hasConflicts(), merge.lines().toString());
    var merged = (ActivityEdge) merge.merged().snapshot().elements().get(original.id());
    assertEquals("no voucher", merged.name());
    assertEquals("no voucher entered", merged.guard());

    var diff = String.join("\n", SemanticDiff.between(base, theirs).lines());
    assertTrue(diff.contains("guard"), diff);
    assertTrue(diff.contains("no voucher entered"), diff);
  }
}
