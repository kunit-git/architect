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
 * Use case modeling on branches with the real Git (ADR 0008): independent use case edits merge
 * cleanly with narrow diffs; clean textual merges that break the extension point scope or create an
 * include cycle fail validation and stay repairable.
 */
class UseCaseMergeScenariosTest {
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

  @Test
  void independentUseCaseEditsMergeWithNarrowDiffs() throws Exception {
    var clerk = Ids.of("merge:actor:Clerk");
    var refund = Ids.of("merge:extensionpoint:PlaceOrder.refund");
    var alicePaths =
        contribute(
            "alice",
            "Clerk and refund point",
            List.of(
                new CreateElement(
                    clerk, ElementKind.ACTOR, REQUIREMENTS, Map.of("name", "Clerk"), null),
                new CreateElement(
                    null, ElementKind.GENERALIZATION, clerk, Map.of("generalId", CUSTOMER), null),
                new CreateElement(
                    refund,
                    ElementKind.EXTENSION_POINT,
                    PLACE_ORDER,
                    Map.of("name", "refund"),
                    null)));
    assertEquals(3, alicePaths.size(), "one new file per element: " + alicePaths);
    var bobPaths =
        contribute(
            "main",
            "Rename and move",
            List.of(new Rename(BROWSE, "Search catalog"), Move.to(PAY, ORDER_SERVICE)));
    assertEquals(2, bobPaths.size(), "a rename and a subject change rewrite one record each");

    var merged = mergeAlice();
    assertEquals(List.of(), ModelValidator.validate(merged));
    assertEquals("Search catalog", merged.elements().get(BROWSE).label());
    assertEquals(ORDER_SERVICE, merged.elements().get(PAY).ownerId());
    assertEquals(PLACE_ORDER, merged.elements().get(refund).ownerId());
    assertTrue(merged.elements().containsKey(clerk));
  }

  @Test
  void aCleanMergeThatMovesANamedExtensionPointFailsValidation() throws Exception {
    // Alice extends Place order at its payment point; Bob moves that point to Pay (after
    // un-naming it in the only extend his branch knows).
    var extend = Ids.of("merge:extend:Browse-PlaceOrder");
    contribute(
        "alice",
        "Browse extends ordering",
        List.of(
            new CreateElement(
                extend,
                ElementKind.EXTEND,
                BROWSE,
                Map.of("extendedCaseId", PLACE_ORDER, "extensionPointId", PAYMENT_POINT),
                null)));
    contribute(
        "main",
        "Move the payment point",
        List.of(
            new SetProperty(VOUCHER_EXTEND, "extensionPointId", null),
            Move.to(PAYMENT_POINT, PAY)));
    var merged = mergeAlice();
    assertEquals(List.of("EXTENSION_POINT_OUT_OF_SCOPE"), errors(merged));
    // The model opens for repair: clearing the stale extension point fixes it.
    try (var session = ModelSession.open(model)) {
      session.execute("Repair", List.of(new SetProperty(extend, "extensionPointId", null)));
      session.save();
    }
    assertEquals(List.of(), errors(ModelReader.load(model).snapshot()));
  }

  @Test
  void includesAddedOnTwoBranchesCanFormACycleThatValidationReports() throws Exception {
    // Place order includes Pay in the base. Alice: Pay includes Browse. Bob: Browse includes
    // Place order. Each branch is acyclic; the merge is not.
    contribute(
        "alice",
        "Pay includes browsing",
        List.of(
            new CreateElement(null, ElementKind.INCLUDE, PAY, Map.of("additionId", BROWSE), null)));
    contribute(
        "main",
        "Browsing includes ordering",
        List.of(
            new CreateElement(
                null, ElementKind.INCLUDE, BROWSE, Map.of("additionId", PLACE_ORDER), null)));
    var merged = mergeAlice();
    assertEquals(List.of("INCLUDE_CYCLE"), errors(merged));
    var cycle =
        ModelValidator.validate(merged).stream()
            .filter(d -> d.code().equals("INCLUDE_CYCLE"))
            .findFirst()
            .orElseThrow();
    assertEquals(Set.of(PAY, BROWSE, PLACE_ORDER), new HashSet<>(cycle.ids()));
    assertFalse(ModelValidator.isStructural(cycle), "semantic: the model stays editable");
  }

  @Test
  void theSemanticDiffDescribesUseCaseChangesByElement() throws Exception {
    contribute(
        "alice",
        "Condition",
        List.of(new SetProperty(VOUCHER_EXTEND, "condition", "voucher valid")));
    var before = ModelReader.load(model).snapshot();
    git.require("checkout", "-q", "main");
    var after = ModelReader.load(model).snapshot();
    var diff = SemanticDiff.between(before, after);
    var text = String.join("\n", diff.lines());
    assertTrue(text.contains("condition"), text);
    assertTrue(text.contains("voucher valid"), text);
  }
}
