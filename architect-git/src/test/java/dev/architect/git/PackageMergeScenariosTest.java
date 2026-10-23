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
 * Package imports and merges on branches with the real Git (ADR 0008 §7): new imports and merges
 * are new files; clean textual merges that strand an import, create a merge cycle or merge along
 * containment fail validation and stay repairable; disjoint edits of one import merge field by
 * field.
 */
class PackageMergeScenariosTest {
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

  static CreateElement importOf(UUID id, UUID importer, UUID imported) {
    return new CreateElement(
        id, ElementKind.PACKAGE_IMPORT, importer, Map.of("importedPackageId", imported), null);
  }

  static CreateElement mergeOf(UUID id, UUID receiving, UUID merged) {
    return new CreateElement(
        id, ElementKind.PACKAGE_MERGE, receiving, Map.of("mergedPackageId", merged), null);
  }

  @Test
  void importsAddedOnTwoBranchesMergeAsNewFiles() throws Exception {
    var requirementsImport = Ids.of("merge:import:Requirements-Components");
    var alicePaths =
        contribute(
            "alice",
            "Requirements import components",
            List.of(importOf(requirementsImport, REQUIREMENTS, COMPONENTS)));
    assertEquals(1, alicePaths.size(), "one new file: " + alicePaths);
    var bobPaths =
        contribute(
            "main",
            "Make the interfaces import private",
            List.of(new SetProperty(INTERFACES_IMPORT_DOMAIN, "visibility", Visibility.PRIVATE)));
    assertEquals(1, bobPaths.size(), "only the import's record changes: " + bobPaths);

    var merged = mergeAlice();
    assertEquals(List.of(), ModelValidator.validate(merged));
    assertEquals(REQUIREMENTS, merged.elements().get(requirementsImport).ownerId());
    assertEquals(
        Visibility.PRIVATE,
        ((PackageImport) merged.elements().get(INTERFACES_IMPORT_DOMAIN)).visibility());
  }

  @Test
  void aCleanMergeThatDeletesAnImportedPackageFailsValidation() throws Exception {
    // Alice: Domain imports Requirements. Bob: deletes Requirements, which no import names on his
    // branch. The merge strands Alice's import.
    var stranded = Ids.of("merge:import:Domain-Requirements");
    contribute(
        "alice", "Domain imports requirements", List.of(importOf(stranded, DOMAIN, REQUIREMENTS)));
    contribute("main", "Drop requirements", List.of(Delete.of(REQUIREMENTS)));
    var merged = mergeAlice();
    assertEquals(List.of("DANGLING_REFERENCE"), errors(merged));
    // The model opens for repair: deleting the stranded import fixes it.
    try (var session = ModelSession.open(model)) {
      session.execute("Repair", List.of(Delete.of(stranded)));
      session.save();
    }
    assertEquals(List.of(), errors(ModelReader.load(model).snapshot()));
  }

  @Test
  void mergesAddedOnTwoBranchesCanFormACycleThatValidationReports() throws Exception {
    contribute(
        "alice",
        "Domain merges requirements",
        List.of(mergeOf(Ids.of("merge:merge:Domain-Requirements"), DOMAIN, REQUIREMENTS)));
    contribute(
        "main",
        "Requirements merge domain",
        List.of(mergeOf(Ids.of("merge:merge:Requirements-Domain"), REQUIREMENTS, DOMAIN)));
    var merged = mergeAlice();
    assertEquals(List.of("PACKAGE_MERGE_CYCLE"), errors(merged));
    var cycle = ModelValidator.validate(merged).getFirst();
    assertEquals(Set.of(DOMAIN, REQUIREMENTS), new HashSet<>(cycle.ids()));
    assertFalse(ModelValidator.isStructural(cycle), "semantic: the model stays editable");
  }

  @Test
  void aCleanMergeThatNestsAMergedPackageFailsValidation() throws Exception {
    // Alice: Domain merges Requirements. Bob: moves Requirements into Domain. Each branch is
    // valid; the merged model has a package merging a package it contains.
    var merge = Ids.of("merge:merge:Domain-Requirements");
    contribute(
        "alice", "Domain merges requirements", List.of(mergeOf(merge, DOMAIN, REQUIREMENTS)));
    contribute("main", "Nest requirements", List.of(Move.to(REQUIREMENTS, DOMAIN)));
    var merged = mergeAlice();
    assertEquals(List.of("INVALID_PACKAGE_MERGE"), errors(merged));
    try (var session = ModelSession.open(model)) {
      session.execute("Repair", List.of(Delete.of(merge)));
      session.save();
    }
    assertEquals(List.of(), errors(ModelReader.load(model).snapshot()));
  }

  @Test
  void disjointEditsOfOneImportMergeFieldByFieldAndDiffByElement() throws Exception {
    var base = ShopModel.snapshot();
    var original = (PackageImport) base.elements().get(COMPONENTS_IMPORT_INTERFACES);
    var ours =
        base.edit()
            .put(
                new PackageImport(
                    original.id(),
                    original.ownerId(),
                    original.importedPackageId(),
                    Visibility.PRIVATE,
                    original.documentation(),
                    Extensions.NONE))
            .build();
    var theirs =
        base.edit()
            .put(
                new PackageImport(
                    original.id(),
                    original.ownerId(),
                    original.importedPackageId(),
                    original.visibility(),
                    "Contracts by name.",
                    Extensions.NONE))
            .build();
    var merge = SemanticMerge.merge(base, ours, theirs);
    assertFalse(merge.hasConflicts(), merge.lines().toString());
    var merged = (PackageImport) merge.merged().snapshot().elements().get(original.id());
    assertEquals(Visibility.PRIVATE, merged.visibility());
    assertEquals("Contracts by name.", merged.documentation());

    var diff = String.join("\n", SemanticDiff.between(base, ours).lines());
    assertTrue(diff.contains("visibility"), diff);
    assertTrue(diff.contains("private"), diff);
  }
}
