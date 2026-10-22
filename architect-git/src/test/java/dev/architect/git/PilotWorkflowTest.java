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
 * Phase 5 pilot workflows with the sample component model and the real Git: two contributors edit
 * through the command engine (as the desktop and agents do) on branches, review the diff, merge or
 * rebase, validate and reopen. Each step uses only documented operations: open, edit, save, and
 * plain Git commands from an external client.
 */
class PilotWorkflowTest {
  @TempDir Path temp;
  GitRepo git;
  Path model;

  @BeforeEach
  void base() throws Exception {
    git = GitRepo.init(temp.resolve("repo with spaces ✓"));
    model = git.dir().resolve("shop");
    try (var store = ModelStore.create(model, MODEL, "Shop")) {
      store.save(ShopModel.snapshot());
    }
    git.commitAll("Sample shop model");
    git.require("branch", "alice");
  }

  /** Opens the model for editing on {@code branch}, applies {@code edits}, saves and commits. */
  List<String> contribute(String branch, String message, List<List<Command>> edits)
      throws Exception {
    git.require("checkout", "-q", branch);
    try (var session = ModelSession.open(model)) {
      for (var transaction : edits) session.execute(message, transaction);
      session.save();
      assertFalse(session.isDirty());
    }
    git.commitAll(message);
    return git.lastCommitPaths();
  }

  ModelSnapshot reopen() throws Exception {
    var load = ModelReader.load(model);
    assertEquals(List.of(), load.diagnostics(), "merged files are canonical and readable");
    try (var session = ModelSession.open(model)) {
      assertEquals(load.snapshot().elements(), session.state().snapshot().elements());
    }
    return load.snapshot();
  }

  @Test
  void independentComponentEditsMergeAndReopenWithTheSameIdentities() throws Exception {
    var port = Ids.of("pilot:port:Inventory.events");
    var connector = Ids.of("pilot:connector:api-events");
    var alicePaths =
        contribute(
            "alice",
            "Inventory events port",
            List.of(
                List.of(
                    new CreateElement(
                        port, ElementKind.PORT, INVENTORY, Map.of("name", "events"), null),
                    new CreateElement(
                        connector,
                        ElementKind.CONNECTOR,
                        SHOP,
                        Map.of("sourceId", API_PORT, "targetId", port),
                        null)),
                List.of(MoveViews.of(Set.of(Ids.of("shop:node:s/Inventory")), 0, 20))));
    // Review: one file per new element, one presentation record for the move.
    assertEquals(3, alicePaths.size(), alicePaths.toString());

    var audit = Ids.of("pilot:component:Audit");
    var bobPaths =
        contribute(
            "main",
            "Audit part, renamed inventory",
            List.of(
                List.of(
                    new CreateElement(
                        audit, ElementKind.COMPONENT, SHOP, Map.of("name", "Audit"), null),
                    new CreateElement(
                        null, ElementKind.USAGE, audit, Map.of("supplierId", I_ORDERS), null)),
                List.of(new Rename(INVENTORY, "Stock"))));
    assertEquals(3, bobPaths.size(), bobPaths.toString());

    var merge = git.run("merge", "--no-edit", "alice");
    assertTrue(merge.ok(), merge.output());
    var merged = reopen();
    assertEquals(List.of(), ModelValidator.validate(merged));
    assertEquals("Stock", merged.elements().get(INVENTORY).label());
    assertEquals(INVENTORY, merged.elements().get(port).ownerId());
    assertTrue(merged.elements().containsKey(audit));
    assertTrue(merged.elements().containsKey(connector));
  }

  @Test
  void rebasingGivesTheSameResultAsMerging() throws Exception {
    contribute(
        "alice",
        "Gateway documentation",
        List.of(List.of(new SetProperty(PAYMENT_GATEWAY, "documentation", "Card provider."))));
    contribute(
        "main",
        "Stock connector name",
        List.of(List.of(new SetProperty(STOCK_ASSEMBLY, "name", "reservations"))));
    git.require("checkout", "-q", "alice");
    var rebase = git.run("rebase", "main");
    assertTrue(rebase.ok(), rebase.output());
    var rebased = reopen();
    assertEquals("Card provider.", rebased.elements().get(PAYMENT_GATEWAY).documentation());
    assertEquals("reservations", rebased.elements().get(STOCK_ASSEMBLY).label());
    assertEquals(List.of(), ModelValidator.validate(rebased));
  }

  @Test
  void conflictingEditsAreVisibleAndResolvedWithoutLosingEitherSide() throws Exception {
    contribute("alice", "Rename", List.of(List.of(new Rename(PAYMENT_GATEWAY, "Payments"))));
    contribute("main", "Rename", List.of(List.of(new Rename(PAYMENT_GATEWAY, "Billing"))));
    var merge = git.run("merge", "--no-edit", "alice");
    assertFalse(merge.ok());
    assertEquals(1, git.unmergedPaths().size());
    // Opening the conflicted model is refused with a diagnosis, never a silent pick.
    var load = ModelReader.load(model);
    assertTrue(
        load.diagnostics().stream().anyMatch(d -> d.code().equals("GIT_CONFLICT_MARKERS")),
        load.diagnostics().toString());
    assertThrows(Exception.class, () -> ModelSession.open(model).close());
    // Resolve with an external client: keep the other side's version, then validate.
    git.require("checkout", "--theirs", "--", git.unmergedPaths().getFirst());
    git.commitAll("Merge alice");
    assertEquals("Payments", reopen().elements().get(PAYMENT_GATEWAY).label());
  }

  @Test
  void aCleanMergeThatBreaksAConnectorFailsValidationButStaysEditable() throws Exception {
    // Alice connects the api port to Inventory; Bob moves Inventory out of the Shop.
    var connector = Ids.of("pilot:connector:api-inventory");
    contribute(
        "alice",
        "Connector",
        List.of(
            List.of(
                new CreateElement(
                    connector,
                    ElementKind.CONNECTOR,
                    SHOP,
                    Map.of("sourceId", API_PORT, "targetId", INVENTORY),
                    null))));
    contribute(
        "main",
        "Move inventory",
        List.of(
            List.of(new Delete(Set.of(STOCK_ASSEMBLY))),
            List.of(new Move(INVENTORY, COMPONENTS, null))));
    var merge = git.run("merge", "--no-edit", "alice");
    assertTrue(merge.ok(), "the textual merge is clean: " + merge.output());
    var merged = reopen();
    var errors = ModelValidator.validate(merged).stream().filter(Diagnostic::isError).toList();
    assertEquals(
        List.of("CONNECTOR_END_OUT_OF_SCOPE"), errors.stream().map(Diagnostic::code).toList());
    // The model opens for repair; deleting the broken connector fixes it.
    try (var session = ModelSession.open(model)) {
      session.execute("Repair", List.of(new Delete(Set.of(connector))));
      session.save();
    }
    assertEquals(
        List.of(), ModelValidator.validate(reopen()).stream().filter(Diagnostic::isError).toList());
  }
}
