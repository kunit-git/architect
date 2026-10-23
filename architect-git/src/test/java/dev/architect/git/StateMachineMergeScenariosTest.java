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
 * State machines on branches with the real Git (ADR 0008 §10): new states and transitions are new
 * files; clean textual merges that connect a transition across state machines or nest two states in
 * each other fail validation and stay repairable, and one that gives a region two initial
 * pseudostates is reported; disjoint edits of one transition merge field by field.
 */
class StateMachineMergeScenariosTest {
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

  static CreateElement transition(UUID id, UUID region, UUID source, UUID target) {
    return new CreateElement(
        id, ElementKind.TRANSITION, region, Map.of("sourceId", source, "targetId", target), null);
  }

  @Test
  void statesAndTransitionsAddedOnTwoBranchesMergeAsNewFiles() throws Exception {
    var refunded = Ids.of("merge:state:Refunded");
    var alicePaths =
        contribute(
            "alice",
            "Refund paid orders",
            List.of(
                new CreateElement(
                    refunded,
                    ElementKind.STATE,
                    LIFECYCLE_REGION,
                    Map.of("name", "Refunded", "entry", "return payment"),
                    null),
                transition(
                    Ids.of("merge:transition:paid-refunded"), LIFECYCLE_REGION, PAID, refunded)));
    assertEquals(2, alicePaths.size(), "two new files: " + alicePaths);
    var bobPaths =
        contribute(
            "main",
            "Guard shipping",
            List.of(new SetProperty(Ids.of("shop:transition:paid-shipping"), "guard", "in stock")));
    assertEquals(1, bobPaths.size(), "only the transition's record changes: " + bobPaths);

    var merged = mergeAlice();
    assertEquals(List.of(), ModelValidator.validate(merged));
    assertEquals(LIFECYCLE_REGION, merged.elements().get(refunded).ownerId());
  }

  @Test
  void aCleanMergeThatConnectsTwoStateMachinesFailsValidation() throws Exception {
    // Shared base: a second state machine. Alice: adds a transition from Created to Packing. Bob:
    // moves Packing into the other state machine (after removing its transitions). Each branch is
    // valid; together the transition crosses state machines.
    var payment = Ids.of("merge:statemachine:Payment");
    var paymentRegion = Ids.of("merge:region:Payment");
    contribute(
        "main",
        "Add a payment state machine",
        List.of(
            new CreateElement(
                payment, ElementKind.STATE_MACHINE, DOMAIN, Map.of("name", "Payment"), null),
            new CreateElement(paymentRegion, ElementKind.REGION, payment, Map.of(), null)));
    git.require("branch", "-f", "alice");
    var crossing = Ids.of("merge:transition:created-packing");
    contribute(
        "alice",
        "Pack right away",
        List.of(transition(crossing, LIFECYCLE_REGION, CREATED, PACKING)));
    contribute(
        "main",
        "Packing is part of payment",
        List.of(
            Delete.of(Ids.of("shop:transition:initial-packing")),
            Delete.of(Ids.of("shop:transition:packing-transit")),
            Move.to(PACKING, paymentRegion)));
    var merged = mergeAlice();
    assertEquals(List.of("TRANSITION_OUT_OF_SCOPE"), errors(merged));
    try (var session = ModelSession.open(model)) {
      session.execute("Repair", List.of(Delete.of(crossing)));
      session.save();
    }
    assertEquals(List.of(), errors(ModelReader.load(model).snapshot()));
  }

  @Test
  void aCleanMergeThatNestsTwoStatesInEachOtherFailsValidation() throws Exception {
    // Shared base: Created becomes composite. Alice: moves Created into Shipping's region. Bob:
    // moves Shipping into Created's region. Each branch is valid; together each state is inside
    // the other.
    var createdRegion = Ids.of("merge:region:Created");
    contribute(
        "main",
        "Created gets a region",
        List.of(new CreateElement(createdRegion, ElementKind.REGION, CREATED, Map.of(), null)));
    git.require("branch", "-f", "alice");
    contribute("alice", "Created while shipping", List.of(Move.to(CREATED, SHIPPING_REGION)));
    contribute("main", "Shipping while created", List.of(Move.to(SHIPPING, createdRegion)));
    var merged = mergeAlice();
    assertTrue(errors(merged).contains("OWNERSHIP_CYCLE"), errors(merged).toString());
    try (var session = ModelSession.open(model)) {
      session.execute("Repair", List.of(Move.to(SHIPPING, LIFECYCLE_REGION)));
      session.save();
    }
    assertEquals(List.of(), errors(ModelReader.load(model).snapshot()));
  }

  @Test
  void twoBranchesEachAddingAnInitialPseudostateLeaveTheRegionWithTwo() throws Exception {
    // Shared base: a second region of Shipping without an initial pseudostate. Each branch adds
    // one; the merge keeps both (a semantic error: it never blocks the merge itself).
    var billing = Ids.of("merge:region:Billing");
    contribute(
        "main",
        "Bill while shipping",
        List.of(
            new CreateElement(
                billing, ElementKind.REGION, SHIPPING, Map.of("name", "billing"), null)));
    git.require("branch", "-f", "alice");
    contribute(
        "alice",
        "Start billing",
        List.of(
            new CreateElement(
                Ids.of("merge:pseudostate:alice"),
                ElementKind.PSEUDOSTATE,
                billing,
                Map.of(),
                null)));
    contribute(
        "main",
        "Start billing too",
        List.of(
            new CreateElement(
                Ids.of("merge:pseudostate:bob"),
                ElementKind.PSEUDOSTATE,
                billing,
                Map.of(),
                null)));
    var merged = mergeAlice();
    assertEquals(List.of("MULTIPLE_INITIAL_PSEUDOSTATES"), errors(merged));
  }

  @Test
  void disjointEditsOfOneTransitionMergeFieldByFieldAndDiffByElement() throws Exception {
    var base = ShopModel.snapshot();
    var original = (Transition) base.elements().get(Ids.of("shop:transition:created-closed"));
    var ours =
        base.edit().put((Transition) ElementProperties.with(original, "guard", "unpaid")).build();
    var theirs =
        base.edit()
            .put((Transition) ElementProperties.with(original, "effect", "release stock"))
            .build();
    var merge = SemanticMerge.merge(base, ours, theirs);
    assertFalse(merge.hasConflicts(), merge.lines().toString());
    var merged = (Transition) merge.merged().snapshot().elements().get(original.id());
    assertEquals("unpaid", merged.guard());
    assertEquals("release stock", merged.effect());

    var diff = String.join("\n", SemanticDiff.between(base, theirs).lines());
    assertTrue(diff.contains("effect"), diff);
    assertTrue(diff.contains("release stock"), diff);
  }
}
