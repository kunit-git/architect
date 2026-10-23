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
 * Profiles on branches with the real Git (ADR 0008 §5): applying different stereotypes to one
 * element merges as new files; clean textual merges that strand a tagged value or an application
 * fail validation and stay repairable; disjoint tag edits merge field by field.
 */
class ProfileMergeScenariosTest {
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

  static String tag(UUID id) {
    return ElementProperties.tagValueProperty(id);
  }

  static CreateElement stereotype(UUID id, String name) {
    return new CreateElement(
        id,
        ElementKind.STEREOTYPE,
        PROFILE,
        Map.of("name", name, "metaclasses", Set.of(ElementKind.CLASS)),
        null);
  }

  static CreateElement application(UUID id, UUID element, UUID stereotype) {
    return new CreateElement(
        id, ElementKind.STEREOTYPE_APPLICATION, element, Map.of("stereotypeId", stereotype), null);
  }

  @Test
  void differentStereotypesAppliedToOneElementOnTwoBranchesMergeAsNewFiles() throws Exception {
    var audited = Ids.of("merge:stereotype:Audited");
    var cached = Ids.of("merge:stereotype:Cached");
    var alicePaths =
        contribute(
            "alice",
            "Audit orders",
            List.of(
                stereotype(audited, "Audited"),
                application(Ids.of("merge:application:Order-Audited"), ORDER, audited)));
    assertEquals(2, alicePaths.size(), "one new file per element: " + alicePaths);
    var bobPaths =
        contribute(
            "main",
            "Cache orders",
            List.of(
                stereotype(cached, "Cached"),
                application(Ids.of("merge:application:Order-Cached"), ORDER, cached),
                new SetProperty(ORDER_ENTITY, tag(TABLE_TAG), "shop_orders")));
    assertEquals(3, bobPaths.size(), bobPaths.toString());
    assertFalse(
        alicePaths.contains(ModelLayout.element(ORDER))
            || bobPaths.contains(ModelLayout.element(ORDER)),
        "stereotyping never rewrites the stereotyped element");

    var merged = mergeAlice();
    assertEquals(List.of(), ModelValidator.validate(merged));
    var applied =
        merged.elements().values().stream()
            .filter(e -> e instanceof StereotypeApplication && e.ownerId().equals(ORDER))
            .map(e -> ((StereotypeApplication) e).stereotypeId())
            .collect(java.util.stream.Collectors.toSet());
    assertEquals(Set.of(ENTITY, audited, cached), applied);
  }

  @Test
  void aCleanMergeThatMovesAValuedTagDefinitionFailsValidation() throws Exception {
    // Alice records that orders are audited; Bob moves the audited tag to a new stereotype (his
    // branch has no value for it).
    var tracked = Ids.of("merge:stereotype:Tracked");
    contribute("alice", "Audit", List.of(new SetProperty(ORDER_ENTITY, tag(AUDITED_TAG), "true")));
    contribute(
        "main",
        "Move the audited tag",
        List.of(stereotype(tracked, "Tracked"), Move.to(AUDITED_TAG, tracked)));
    var merged = mergeAlice();
    assertEquals(List.of("TAG_DEFINITION_OUT_OF_SCOPE"), errors(merged));
    // The model opens for repair: removing the stranded value fixes it.
    try (var session = ModelSession.open(model)) {
      session.execute("Repair", List.of(new SetProperty(ORDER_ENTITY, tag(AUDITED_TAG), null)));
      session.save();
    }
    assertEquals(List.of(), errors(ModelReader.load(model).snapshot()));
  }

  @Test
  void aStereotypeDeletedOnOneBranchAndAppliedOnTheOtherLeavesADanglingApplication()
      throws Exception {
    var line = Ids.of("merge:class:OrderLine");
    var lineEntity = Ids.of("merge:application:OrderLine-Entity");
    contribute(
        "alice",
        "Order lines are entities",
        List.of(
            new CreateElement(line, ElementKind.CLASS, DOMAIN, Map.of("name", "OrderLine"), null),
            new CreateElement(
                lineEntity,
                ElementKind.STEREOTYPE_APPLICATION,
                line,
                Map.of("stereotypeId", ENTITY, tag(TABLE_TAG), "order_lines"),
                null)));
    contribute("main", "Drop the persistence profile", List.of(Delete.of(PROFILE)));
    var merged = mergeAlice();
    assertEquals(List.of("DANGLING_REFERENCE", "DANGLING_REFERENCE"), errors(merged));
    try (var session = ModelSession.open(model)) {
      session.execute("Repair", List.of(Delete.of(lineEntity)));
      session.save();
    }
    assertEquals(List.of(), errors(ModelReader.load(model).snapshot()));
  }

  @Test
  void applyingTheSameStereotypeOnBothBranchesIsReportedAsADuplicate() throws Exception {
    contribute(
        "alice",
        "IOrders is an entity",
        List.of(
            new SetProperty(
                ENTITY, "metaclasses", Set.of(ElementKind.CLASS, ElementKind.INTERFACE)),
            application(Ids.of("merge:application:a"), I_ORDERS, ENTITY)));
    contribute(
        "main",
        "IOrders is an entity too",
        List.of(
            new SetProperty(
                ENTITY, "metaclasses", Set.of(ElementKind.CLASS, ElementKind.INTERFACE)),
            application(Ids.of("merge:application:b"), I_ORDERS, ENTITY)));
    var merged = mergeAlice();
    assertEquals(List.of("DUPLICATE_STEREOTYPE_APPLICATION"), errors(merged));
    var duplicate = ModelValidator.validate(merged).getFirst();
    assertFalse(ModelValidator.isStructural(duplicate), "semantic: the model stays editable");
  }

  @Test
  void disjointTagEditsOfOneApplicationMergeFieldByField() throws Exception {
    var base = ShopModel.snapshot();
    var ours =
        base.edit()
            .put(
                new StereotypeApplication(
                    ORDER_ENTITY,
                    ORDER,
                    ENTITY,
                    Map.of(TABLE_TAG, "shop_orders"),
                    "",
                    Extensions.NONE))
            .build();
    var theirs =
        base.edit()
            .put(
                new StereotypeApplication(
                    ORDER_ENTITY,
                    ORDER,
                    ENTITY,
                    Map.of(TABLE_TAG, "orders", AUDITED_TAG, "true"),
                    "",
                    Extensions.NONE))
            .build();
    var merge = SemanticMerge.merge(base, ours, theirs);
    assertFalse(merge.hasConflicts(), merge.lines().toString());
    assertEquals(
        Map.of(TABLE_TAG, "shop_orders", AUDITED_TAG, "true"),
        ((StereotypeApplication) merge.merged().snapshot().elements().get(ORDER_ENTITY)).values());

    var diff = String.join("\n", SemanticDiff.between(base, theirs).lines());
    assertTrue(diff.contains("values." + AUDITED_TAG), diff);
    assertTrue(diff.contains("\"true\""), diff);
  }

  @Test
  void removingDifferentLastTagsMergesToAnEmptyValuesObject() throws Exception {
    var application =
        new StereotypeApplication(
            ORDER_ENTITY,
            ORDER,
            ENTITY,
            Map.of(TABLE_TAG, "orders", AUDITED_TAG, "true"),
            "",
            Extensions.NONE);
    var base = ShopModel.snapshot().edit().put(application).build();
    var ours = base.edit().put(ElementProperties.with(application, tag(TABLE_TAG), null)).build();
    var theirs =
        base.edit().put(ElementProperties.with(application, tag(AUDITED_TAG), null)).build();
    for (var sides : List.of(List.of(ours, theirs), List.of(theirs, ours))) {
      var merge = SemanticMerge.merge(base, sides.get(0), sides.get(1));
      assertFalse(merge.hasConflicts(), merge.lines().toString());
      var merged = merge.merged();
      assertTrue(merged.valid(), merged.diagnostics().toString());
      assertEquals(
          Map.of(),
          ((StereotypeApplication) merged.snapshot().elements().get(ORDER_ENTITY)).values());
      try (var store = ModelStore.open(model)) {
        store.save(merged.snapshot());
      }
      assertEquals(merged.snapshot().elements(), ModelReader.load(model).snapshot().elements());
    }
  }
}
