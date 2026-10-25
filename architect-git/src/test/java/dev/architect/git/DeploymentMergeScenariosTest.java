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
 * Deployments on branches with the real Git (ADR 0008 §8): new deployments are new files; clean
 * textual merges that strand a deployment or nest two nodes in each other fail validation and stay
 * repairable; the same deployment added on both branches is reported as redundant; disjoint edits
 * of one artifact merge field by field.
 */
class DeploymentMergeScenariosTest {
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

  static CreateElement deploy(UUID id, UUID target, UUID artifact) {
    return new CreateElement(
        id, ElementKind.DEPLOYMENT, artifact, Map.of("locationId", target), null);
  }

  @Test
  void deploymentsAddedOnTwoBranchesMergeAsNewFiles() throws Exception {
    var schema = Ids.of("merge:artifact:schema.sql");
    var schemaOnDatabase = Ids.of("merge:deployment:schema-Database");
    var alicePaths =
        contribute(
            "alice",
            "Deploy the schema",
            List.of(
                new CreateElement(
                    schema, ElementKind.ARTIFACT, DEPLOYMENT, Map.of("name", "schema.sql"), null),
                deploy(schemaOnDatabase, DATABASE_SERVER, schema)));
    assertEquals(2, alicePaths.size(), "two new files: " + alicePaths);
    var bobPaths =
        contribute(
            "main",
            "Version the shop JAR",
            List.of(new SetProperty(SHOP_JAR, "fileName", "shop-1.1.jar")));
    assertEquals(1, bobPaths.size(), "only the artifact's record changes: " + bobPaths);

    var merged = mergeAlice();
    assertEquals(List.of(), ModelValidator.validate(merged));
    var deployment = (Deployment) merged.elements().get(schemaOnDatabase);
    assertEquals(schema, deployment.ownerId());
    assertEquals(DATABASE_SERVER, deployment.locationId());
    assertEquals("shop-1.1.jar", ((UmlArtifact) merged.elements().get(SHOP_JAR)).fileName());
  }

  @Test
  void aCleanMergeThatDeletesADeployedArtifactFailsValidation() throws Exception {
    // Alice: deploys shop.jar to the database server too. Bob: deletes shop.jar (with its
    // deployment to the JVM). The merge strands Alice's deployment, which the JAR owned.
    var stranded = Ids.of("merge:deployment:shop.jar-Database");
    contribute(
        "alice", "Deploy to the database", List.of(deploy(stranded, DATABASE_SERVER, SHOP_JAR)));
    contribute("main", "Drop the JAR", List.of(Delete.of(SHOP_JAR)));
    var merged = mergeAlice();
    assertEquals(List.of("MISSING_OWNER"), errors(merged));
    try (var session = ModelSession.open(model)) {
      session.execute("Repair", List.of(Delete.of(stranded)));
      session.save();
    }
    assertEquals(List.of(), errors(ModelReader.load(model).snapshot()));
  }

  @Test
  void aCleanMergeThatNestsTwoNodesInEachOtherFailsValidation() throws Exception {
    // Alice: moves the database server into the JVM. Bob: moves the app server (which owns the
    // JVM) into the database server. Each branch is valid; together they form an ownership cycle.
    contribute("alice", "Database in the JVM", List.of(Move.to(DATABASE_SERVER, JVM)));
    contribute("main", "App server in the database", List.of(Move.to(APP_SERVER, DATABASE_SERVER)));
    var merge = git.run("merge", "--no-edit", "alice");
    assertTrue(merge.ok(), "the textual merge is clean: " + merge.output());
    var merged = ModelReader.load(model).snapshot();
    assertTrue(errors(merged).contains("OWNERSHIP_CYCLE"), errors(merged).toString());
  }

  @Test
  void theSameDeploymentOnTwoBranchesIsReportedAsRedundant() throws Exception {
    contribute(
        "alice",
        "Deploy to the database",
        List.of(deploy(Ids.of("merge:deployment:alice"), DATABASE_SERVER, SHOP_JAR)));
    contribute(
        "main",
        "Deploy to the database",
        List.of(deploy(Ids.of("merge:deployment:bob"), DATABASE_SERVER, SHOP_JAR)));
    var merged = mergeAlice();
    assertEquals(List.of(), errors(merged), "a warning: the merged model stays valid");
    assertEquals(
        List.of("REDUNDANT_DEPLOYMENT"),
        ModelValidator.validate(merged).stream().map(Diagnostic::code).toList());
  }

  @Test
  void disjointEditsOfOneArtifactMergeFieldByFieldAndDiffByElement() throws Exception {
    var base = ShopModel.snapshot();
    var original = (UmlArtifact) base.elements().get(SHOP_JAR);
    var ours =
        base.edit()
            .put(
                new UmlArtifact(
                    original.id(),
                    original.ownerId(),
                    "shop-app.jar",
                    original.visibility(),
                    original.fileName(),
                    original.documentation(),
                    Extensions.NONE))
            .build();
    var theirs =
        base.edit()
            .put(
                new UmlArtifact(
                    original.id(),
                    original.ownerId(),
                    original.name(),
                    original.visibility(),
                    "shop-2.0.jar",
                    original.documentation(),
                    Extensions.NONE))
            .build();
    var merge = SemanticMerge.merge(base, ours, theirs);
    assertFalse(merge.hasConflicts(), merge.lines().toString());
    var merged = (UmlArtifact) merge.merged().snapshot().elements().get(original.id());
    assertEquals("shop-app.jar", merged.name());
    assertEquals("shop-2.0.jar", merged.fileName());

    var diff = String.join("\n", SemanticDiff.between(base, theirs).lines());
    assertTrue(diff.contains("fileName"), diff);
    assertTrue(diff.contains("shop-2.0.jar"), diff);
  }
}
