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
 * Objects, slots and links on branches with the real Git (ADR 0008 §13): new slots and links are
 * new files; clean textual merges that give one attribute two slots, strand a slot or retype an
 * object under its slots are reported by validation and stay repairable; disjoint edits of one slot
 * merge field by field in the semantic merge.
 */
class ObjectMergeScenariosTest {
  static final UUID TOTAL = Ids.of("shop:attribute:Order.total");
  static final UUID TOTAL_SLOT = Ids.of("shop:slot:order42.total");
  static final UUID QUANTITY = Ids.of("shop:attribute:OrderLine.quantity");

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

  static List<String> codes(ModelSnapshot snapshot) {
    return ModelValidator.validate(snapshot).stream().map(Diagnostic::code).sorted().toList();
  }

  static CreateElement slotOf(UUID id, UUID object, UUID feature, String value) {
    return new CreateElement(
        id, ElementKind.SLOT, object, Map.of("definingFeatureId", feature, "value", value), null);
  }

  @Test
  void linksAndObjectsAddedOnTwoBranchesMergeAsNewFiles() throws Exception {
    var line2 = Ids.of("merge:object:line2");
    var link = Ids.of("merge:link:order42-line2");
    var alicePaths =
        contribute(
            "alice",
            "A second line",
            List.of(
                new CreateElement(
                    line2,
                    ElementKind.INSTANCE_SPECIFICATION,
                    DOMAIN,
                    Map.of("name", "line2", "classifierId", ORDER_LINE),
                    null),
                new CreateElement(
                    link,
                    ElementKind.LINK,
                    ORDER_42,
                    Map.of("targetId", line2, "associationId", ORDER_LINES),
                    null)));
    assertEquals(2, alicePaths.size(), "two new files: " + alicePaths);
    var bobPaths =
        contribute(
            "main", "Rename the order", List.of(new SetProperty(ORDER_42, "name", "order43")));
    assertEquals(1, bobPaths.size(), "only the object's record changes: " + bobPaths);

    var merged = mergeAlice();
    assertEquals(List.of(), codes(merged));
    assertEquals("order43", merged.elements().get(ORDER_42).label());
    assertEquals(line2, ((Link) merged.elements().get(link)).targetId());
  }

  @Test
  void slotsForOneAttributeAddedOnTwoBranchesAreReportedUntilOneIsDeleted() throws Exception {
    // Both give line1 a second quantity; each branch alone already has one, so make room first.
    contribute("main", "Clear quantity", List.of(Delete.of(Ids.of("shop:slot:line1.quantity"))));
    git.require("branch", "-f", "alice");
    var alices = Ids.of("merge:slot:alice");
    var bobs = Ids.of("merge:slot:bob");
    contribute("alice", "Alice counts 3", List.of(slotOf(alices, LINE_1, QUANTITY, "3")));
    contribute("main", "Bob counts 4", List.of(slotOf(bobs, LINE_1, QUANTITY, "4")));
    var merged = mergeAlice();
    assertEquals(List.of("DUPLICATE_SLOT"), codes(merged));
    try (var session = ModelSession.open(model)) {
      session.execute("Repair", List.of(Delete.of(bobs)));
      session.save();
    }
    assertEquals(List.of(), codes(ModelReader.load(model).snapshot()));
  }

  @Test
  void aCleanMergeThatDeletesAnAttributeStrandsTheSlotsAddedForIt() throws Exception {
    // Alice gives the anonymous copy of the order a total; Bob drops the attribute, whose slots on
    // his branch go with it. The merge leaves Alice's slot naming a missing attribute.
    var copy = Ids.of("merge:object:copy");
    var stranded = Ids.of("merge:slot:copy.total");
    contribute(
        "alice",
        "Another order",
        List.of(
            new CreateElement(
                copy,
                ElementKind.INSTANCE_SPECIFICATION,
                DOMAIN,
                Map.of("classifierId", ORDER),
                null),
            slotOf(stranded, copy, TOTAL, "1.00")));
    contribute("main", "Drop the total", List.of(Delete.of(TOTAL)));
    var merged = mergeAlice();
    assertFalse(merged.elements().containsKey(TOTAL_SLOT), "Bob's delete took the sample slot");
    assertEquals(List.of("DANGLING_REFERENCE"), codes(merged));
    try (var session = ModelSession.open(model)) {
      session.execute("Repair", List.of(Delete.of(stranded)));
      session.save();
    }
    assertEquals(List.of(), codes(ModelReader.load(model).snapshot()));
  }

  @Test
  void retypingAnObjectWhileItsSlotsChangeIsReportedNotRefused() throws Exception {
    contribute(
        "alice", "Line is an order", List.of(new SetProperty(LINE_1, "classifierId", ORDER)));
    contribute(
        "main",
        "More items",
        List.of(new SetProperty(Ids.of("shop:slot:line1.quantity"), "value", "5")));
    var merged = mergeAlice();
    assertEquals(List.of("LINK_NOT_CONFORMING", "SLOT_FEATURE_NOT_IN_CLASSIFIER"), codes(merged));
    assertEquals("5", ((Slot) merged.elements().get(Ids.of("shop:slot:line1.quantity"))).value());
  }

  @Test
  void disjointEditsOfOneSlotMergeFieldByFieldAndDiffByElement() {
    var base = ShopModel.snapshot();
    var original = (Slot) base.elements().get(TOTAL_SLOT);
    var ours =
        base.edit()
            .put(
                new Slot(
                    original.id(),
                    original.ownerId(),
                    original.definingFeatureId(),
                    "89.90",
                    original.documentation(),
                    Extensions.NONE))
            .build();
    var theirs =
        base.edit()
            .put(
                new Slot(
                    original.id(),
                    original.ownerId(),
                    original.definingFeatureId(),
                    original.value(),
                    "Gross.",
                    Extensions.NONE))
            .build();
    var merge = SemanticMerge.merge(base, ours, theirs);
    assertFalse(merge.hasConflicts(), merge.lines().toString());
    var merged = (Slot) merge.merged().snapshot().elements().get(original.id());
    assertEquals("89.90", merged.value());
    assertEquals("Gross.", merged.documentation());

    var diff = String.join("\n", SemanticDiff.between(base, ours).lines());
    assertTrue(diff.contains("value"), diff);
    assertTrue(diff.contains("89.90"), diff);
  }
}
