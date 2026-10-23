package dev.architect.git;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.*;
import dev.architect.interchange.*;
import dev.architect.model.*;
import dev.architect.storage.*;
import dev.architect.testkit.*;
import dev.architect.validation.ModelValidator;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 * XMI imports on branches with the real Git (ADR 0008 §6, P7-66): a re-import of an edited file
 * rewrites only the changed records and merges with other work; the same file imported on two
 * branches gives two copies, which later imports and exports report instead of guessing.
 */
class InterchangeMergeScenariosTest {
  @TempDir Path temp;
  GitRepo git;
  Path model;
  byte[] library;

  @BeforeEach
  void base() throws Exception {
    library =
        Files.readAllBytes(
            Path.of("..", "architect-interchange", "src", "test", "resources", "fixtures")
                .resolve("omg-library.xmi"));
    git = GitRepo.init(temp.resolve("repo"));
    model = git.dir().resolve("shop");
    try (var store = ModelStore.create(model, ShopModel.MODEL, "Shop")) {
      store.save(ShopModel.snapshot());
    }
    git.commitAll("Sample shop model");
  }

  List<String> importOn(String branch, byte[] xmi) throws Exception {
    git.require("checkout", "-q", branch);
    try (var session = ModelSession.open(model)) {
      var state = session.state();
      var plan =
          XmiImport.plan(
              state.snapshot(), state.snapshot().modelId(), xmi, "test:library", UUID::randomUUID);
      if (plan.changesModel()) session.execute("Import", List.of(plan.command("Import")));
      session.save();
    }
    git.commitAll("Import on " + branch);
    return git.lastCommitPaths();
  }

  static Element byXmiId(ModelSnapshot snapshot, String xmiId) {
    return snapshot.elements().values().stream()
        .filter(e -> ExternalIds.of(e).map(ExternalIds.Identity::id).orElse("").equals(xmiId))
        .findFirst()
        .orElseThrow();
  }

  @Test
  void aReimportOfAnEditedFileRewritesOneRecordAndMergesWithOtherWork() throws Exception {
    importOn("main", library);
    git.require("branch", "alice");
    var edited =
        new String(library, StandardCharsets.UTF_8)
            .replace("name=\"Copy\"", "name=\"Item\"")
            .getBytes(StandardCharsets.UTF_8);
    var alicePaths = importOn("alice", edited);
    assertEquals(1, alicePaths.size(), "only the renamed class: " + alicePaths);

    git.require("checkout", "-q", "main");
    UUID book;
    try (var session = ModelSession.open(model)) {
      book = byXmiId(session.state().snapshot(), "Book").id();
      session.execute(new SetProperty(book, "documentation", "Edited in Architect."));
      session.save();
    }
    git.commitAll("Document the book");
    var merge = git.run("merge", "--no-edit", "alice");
    assertTrue(merge.ok(), merge.output());
    var merged = ModelReader.load(model).snapshot();
    assertEquals(
        List.of(), ModelValidator.validate(merged).stream().filter(Diagnostic::isError).toList());
    assertEquals("Item", byXmiId(merged, "Copy").label());
    assertEquals("Edited in Architect.", merged.element(book).orElseThrow().documentation());

    // The next import of the same file restores the file's documentation and nothing else.
    var plan = XmiImport.plan(merged, merged.modelId(), edited, "test:library", UUID::randomUUID);
    assertEquals(List.of(book), plan.records().stream().map(Element::id).toList());
  }

  @Test
  void theSameFileImportedOnTwoBranchesIsReportedAfterTheMerge() throws Exception {
    git.require("branch", "alice");
    importOn("alice", library);
    importOn("main", library);
    var merge = git.run("merge", "--no-edit", "alice");
    assertTrue(merge.ok(), "two sets of new files: " + merge.output());
    var merged = ModelReader.load(model).snapshot();

    var plan = XmiImport.plan(merged, merged.modelId(), library, "test:library", UUID::randomUUID);
    assertTrue(
        plan.report().stream().anyMatch(l -> l.code().equals("AMBIGUOUS_EXTERNAL_ID")),
        plan.report().toString());
    assertEquals(0, plan.created(), "the first of each pair is updated, nothing is added");
    var export = XmiExport.write(merged);
    assertTrue(
        export.report().stream().anyMatch(l -> l.code().equals("DUPLICATE_EXTERNAL_ID")),
        export.report().toString());
    assertDoesNotThrow(
        () ->
            XmiImport.plan(
                merged, merged.modelId(), export.bytes(), "test:library", UUID::randomUUID));
  }
}
