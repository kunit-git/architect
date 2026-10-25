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
 * Interactions on branches with the real Git (ADR 0008 §11): a new message is one new file and no
 * view changes, because the vertical layout is derived from order keys; two messages inserted at
 * the same place keep both (equal keys are a warning until rebalanced); a reorder and a rename of
 * one message merge cleanly; a clean textual merge that connects a message to another interaction's
 * lifeline fails validation and stays repairable.
 */
class InteractionMergeScenariosTest {
  static final UUID AUTHORIZED = Ids.of("shop:message:Checkout.authorized");
  static final UUID STATUS = Ids.of("shop:message:Checkout.status");
  static final UUID CREATE = Ids.of("shop:message:Checkout.create");
  static final UUID CONFIRM = Ids.of("shop:message:Checkout.confirm");
  static final UUID DELETE = Ids.of("shop:message:Checkout.delete");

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

  static CreateElement message(UUID id, UUID source, UUID target, String name, Placement at) {
    return new CreateElement(
        id,
        ElementKind.MESSAGE,
        source,
        Map.of(
            "enclosingId",
            CHECKOUT,
            "targetId",
            target,
            "name",
            name,
            "messageSort",
            MessageSort.ASYNCH_SIGNAL),
        at);
  }

  @Test
  void messagesInsertedAtTheSamePlaceOnTwoBranchesAreKept() throws Exception {
    var audit = Ids.of("merge:message:audit");
    var notify = Ids.of("merge:message:notify");
    var alicePaths =
        contribute(
            "alice",
            "Audit authorizations",
            List.of(
                message(
                    audit,
                    SERVICE_LIFELINE,
                    SERVICE_LIFELINE,
                    "audit()",
                    Placement.after(AUTHORIZED))));
    assertEquals(1, alicePaths.size(), "one new file and no view changes: " + alicePaths);
    var bobPaths =
        contribute(
            "main",
            "Notify the customer",
            List.of(
                message(
                    notify,
                    SERVICE_LIFELINE,
                    CUSTOMER_LIFELINE,
                    "notify()",
                    Placement.after(AUTHORIZED))));
    assertEquals(1, bobPaths.size(), bobPaths.toString());

    var merged = mergeAlice();
    var lookup = ComponentRules.lookup(merged, ModelIndex.of(merged));
    var ids = Interactions.fragments(lookup, CHECKOUT).stream().map(Element::id).toList();
    assertEquals(AUTHORIZED, ids.get(3));
    assertEquals(Set.of(audit, notify), Set.of(ids.get(4), ids.get(5)));
    // Both got the same key: a warning, ordered by ID until the keys are rebalanced.
    assertEquals(
        List.of("DUPLICATE_ORDER_KEY"),
        ModelValidator.validate(merged).stream().map(Diagnostic::code).toList());
    try (var session = ModelSession.open(model)) {
      session.execute(new RebalanceOrder(CHECKOUT, ElementKind.MESSAGE));
      session.save();
    }
    var rebalanced = ModelReader.load(model).snapshot();
    assertEquals(List.of(), ModelValidator.validate(rebalanced));
    var after = ComponentRules.lookup(rebalanced, ModelIndex.of(rebalanced));
    assertEquals(ids, Interactions.fragments(after, CHECKOUT).stream().map(Element::id).toList());
  }

  @Test
  void aReorderAndARenameOfOneMessageMergeCleanly() throws Exception {
    contribute(
        "alice", "Answer earlier", List.of(Move.reorder(STATUS, Placement.after(AUTHORIZED))));
    contribute("main", "Rename the reply", List.of(new SetProperty(STATUS, "name", "receipt")));
    var merged = mergeAlice();
    assertEquals(List.of(), ModelValidator.validate(merged));
    var status = (Message) merged.elements().get(STATUS);
    assertEquals("receipt", status.name());
    var lookup = ComponentRules.lookup(merged, ModelIndex.of(merged));
    assertEquals(
        STATUS, Interactions.fragments(lookup, CHECKOUT).get(4).id(), "the reorder is kept");

    var diff = String.join("\n", SemanticDiff.between(ShopModel.snapshot(), merged).lines());
    assertTrue(diff.contains("receipt"), diff);
  }

  @Test
  void aCleanMergeThatConnectsTwoInteractionsFailsValidation() throws Exception {
    // Shared base: a second interaction. Alice: the order service sends the order one more
    // message. Bob: moves the order's lifeline to the other interaction (after removing its
    // messages and its checkout view). Each branch is valid; together the message crosses
    // interactions.
    var refund = Ids.of("merge:interaction:Refund");
    contribute(
        "main",
        "Add a refund interaction",
        List.of(
            new CreateElement(
                refund, ElementKind.INTERACTION, PLACE_ORDER, Map.of("name", "Refund"), null)));
    git.require("branch", "-f", "alice");
    var crossing = Ids.of("merge:message:archive");
    contribute(
        "alice",
        "Archive the order",
        List.of(
            message(
                crossing, SERVICE_LIFELINE, ORDER_LIFELINE, "archive()", Placement.after(STATUS))));
    contribute(
        "main",
        "The order belongs to refunds",
        List.of(
            Delete.of(CREATE),
            Delete.of(CONFIRM),
            Delete.of(DELETE),
            Delete.of(Ids.of("shop:node:q/" + ORDER_LIFELINE)),
            Move.to(ORDER_LIFELINE, refund)));
    var merged = mergeAlice();
    assertEquals(List.of("MESSAGE_OUT_OF_SCOPE"), errors(merged));
    try (var session = ModelSession.open(model)) {
      session.execute("Repair", List.of(Delete.of(crossing)));
      session.save();
    }
    assertEquals(List.of(), errors(ModelReader.load(model).snapshot()));
  }

  @Test
  void disjointEditsOfOneMessageMergeFieldByField() throws Exception {
    var base = ShopModel.snapshot();
    var original = (Message) base.elements().get(STATUS);
    var ours = base.edit().put(ElementProperties.with(original, "name", "receipt")).build();
    var theirs =
        base.edit()
            .put(ElementProperties.with(original, "messageSort", MessageSort.ASYNCH_SIGNAL))
            .build();
    var merge = SemanticMerge.merge(base, ours, theirs);
    assertFalse(merge.hasConflicts(), merge.lines().toString());
    var merged = (Message) merge.merged().snapshot().elements().get(original.id());
    assertEquals("receipt", merged.name());
    assertEquals(MessageSort.ASYNCH_SIGNAL, merged.messageSort());
  }
}
