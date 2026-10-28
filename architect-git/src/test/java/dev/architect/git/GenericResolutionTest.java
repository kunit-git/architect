package dev.architect.git;

import static dev.architect.testkit.ServicesModel.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.git.GenericMerge.Conflict.Kind;
import dev.architect.model.Bounds;
import dev.architect.model.Extensions;
import dev.architect.model.generic.Value.*;
import dev.architect.model.json.JsonValue;
import dev.architect.profiles.Capabilities;
import dev.architect.profiles.model.Snapshot;
import dev.architect.storage.*;
import dev.architect.testkit.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 * Resolving the conflicts of a format-2 merge: a side or a new value per value conflict, a side per
 * record, a diagram deleted on one side and changed on the other as one decision, the profile
 * version first; and the same through a Git merge that stopped on the model, with drafts, staging
 * and the work tree's local changes protected.
 */
class GenericResolutionTest {
  final Snapshot base = ServicesModel.build();

  static Map<String, Resolution> all(GenericMerge.Result r, Resolution choice) {
    var out = new HashMap<String, Resolution>();
    for (var c : r.decisions()) out.put(c.key(), choice);
    return out;
  }

  Snapshot renamed(UUID id, String name) {
    return base.edit().put(GenericMergeTest.with(base, id, "name", new Text(name))).build();
  }

  @Test
  void aValueConflictTakesASideOrANewValue() throws Exception {
    var result = GenericMerge.merge(base, renamed(BILLING, "Ours"), renamed(BILLING, "Theirs"));
    var conflict = result.decisions().getFirst();
    assertEquals(Kind.PROPERTY, conflict.kind());
    assertEquals(ModelLayout.element(BILLING) + "#properties.name", conflict.key());
    assertTrue(conflict.acceptsValue());
    assertTrue(conflict.label().startsWith("Service Payments::"), conflict.label());
    var theirs = result.resolve(all(result, Resolution.theirs()));
    assertEquals(
        new Text("Theirs"), theirs.snapshot().item(BILLING).orElseThrow().get("name").get());
    assertTrue(theirs.valid(), theirs.findings().toString());
    var value =
        result.resolve(Map.of(conflict.key(), Resolution.value(new JsonValue.JsonString("Both"))));
    assertEquals(new Text("Both"), value.snapshot().item(BILLING).orElseThrow().get("name").get());

    var missing =
        assertThrows(GenericMerge.ResolutionException.class, () -> result.resolve(Map.of()));
    assertEquals(List.of(conflict.key()), missing.keys());
    var unknown =
        assertThrows(
            GenericMerge.ResolutionException.class,
            () -> result.resolve(Map.of("nope", Resolution.ours())));
    assertEquals(List.of("nope"), unknown.keys());
    var invalid =
        assertThrows(
            GenericMerge.ResolutionException.class,
            () ->
                result.resolve(
                    Map.of(conflict.key(), Resolution.value(JsonValue.JsonNull.INSTANCE))));
    assertTrue(invalid.getMessage().contains("valid record"), invalid.getMessage());
  }

  @Test
  void competingReorderingsTakeOneSidesOrder() throws Exception {
    var members = GenericMergeTest.endpoints(base).values();
    var third = GenericMergeTest.endpoint(Ids.of("third"), 1);
    var three =
        base.edit()
            .put(
                GenericMergeTest.with(
                    base,
                    BILLING,
                    "endpoints",
                    new Many(List.of(members.get(0), members.get(1), third))))
            .build();
    var aOrder = List.of(members.get(1), members.get(0), third);
    var bOrder = List.of(third, members.get(0), members.get(1));
    var a =
        three
            .edit()
            .put(GenericMergeTest.with(three, BILLING, "endpoints", new Many(aOrder)))
            .build();
    var b =
        three
            .edit()
            .put(GenericMergeTest.with(three, BILLING, "endpoints", new Many(bOrder)))
            .build();
    var result = GenericMerge.merge(three, a, b);
    var conflict = result.decisions().getFirst();
    assertEquals(Kind.ORDER, conflict.kind());
    assertFalse(conflict.acceptsValue());
    var resolved = result.resolve(all(result, Resolution.theirs()));
    assertEquals(new Many(bOrder), GenericMergeTest.endpoints(resolved.snapshot()));
    assertThrows(
        GenericMerge.ResolutionException.class,
        () ->
            result.resolve(
                Map.of(conflict.key(), Resolution.value(new JsonValue.JsonArray(List.of())))));
  }

  @Test
  void aDeletedAndChangedItemTakesASideAsAWhole() throws Exception {
    var ours = base.edit().removeItem(INVOICES).build();
    var theirs = renamed(INVOICES, "Bills");
    var result = GenericMerge.merge(base, ours, theirs);
    var conflict = result.decisions().getFirst();
    assertEquals(Kind.DELETE_EDIT, conflict.kind());
    assertEquals(ModelLayout.element(INVOICES), conflict.key());
    assertNull(conflict.ours());
    assertFalse(result.resolve(all(result, Resolution.ours())).snapshot().contains(INVOICES));
    assertEquals(
        new Text("Bills"),
        result
            .resolve(all(result, Resolution.theirs()))
            .snapshot()
            .item(INVOICES)
            .orElseThrow()
            .get("name")
            .get());
  }

  @Test
  void aDiagramDeletedOnOneSideAndChangedOnTheOtherIsOneDecision() throws Exception {
    var ours = base.edit().removeDiagram(MAP).build();
    var moved = base.nodes().get(BILLING_NODE).withBounds(Bounds.of(1, 2, 160, 90));
    var theirs = base.edit().put(moved).build();
    var result = GenericMerge.merge(base, ours, theirs);
    assertEquals(
        List.of(Kind.DIAGRAM_DELETE_EDIT),
        result.decisions().stream().map(GenericMerge.Conflict::kind).toList());
    assertEquals(MAP, result.decisions().getFirst().target());
    var kept = result.resolve(all(result, Resolution.theirs())).snapshot();
    assertEquals(moved, kept.nodes().get(BILLING_NODE));
    assertEquals(base.nodes().size(), kept.nodes().size(), "every view of the diagram is back");
    var deleted = result.resolve(all(result, Resolution.ours())).snapshot();
    assertFalse(deleted.diagrams().containsKey(MAP));
    assertTrue(deleted.nodes().values().stream().noneMatch(n -> n.diagramId().equals(MAP)));
  }

  @Test
  void theProfileVersionIsChosenFirst() throws Exception {
    var upgraded = GenericMergeTest.rebind(base, GenericMergeTest.version("1.1.0", null));
    var other =
        GenericMergeTest.rebind(base, GenericMergeTest.version("1.2.0", null))
            .edit()
            .put(GenericMergeTest.with(base, LEDGER, "name", new Text("L2")))
            .build();
    var result = GenericMerge.merge(base, upgraded, other);
    assertTrue(result.profileConflict());
    assertThrows(GenericMerge.ResolutionException.class, () -> result.resolve(Map.of()));
    var resolved = result.resolve(Map.of(GenericLayout.LOCK, Resolution.theirs()));
    assertEquals(other.binding(), resolved.snapshot().binding());
    assertEquals(new Text("L2"), resolved.snapshot().item(LEDGER).orElseThrow().get("name").get());
    assertTrue(result.withProfile(Resolution.Side.OURS).clean());
  }

  @Test
  void theDiffNamesRecordsForPeople() {
    var after = renamed(BILLING, "Invoicing").edit().removeItem(INVOICES).build();
    var diff = GenericDiff.between(base, after);
    var billing =
        diff.changes().stream().filter(c -> c.id().equals(BILLING)).findFirst().orElseThrow();
    assertTrue(billing.renamed());
    assertEquals("Invoicing", billing.label().substring(billing.label().lastIndexOf(':') + 1));
    assertEquals(BILLING, billing.target());
    var lines = diff.lines();
    assertEquals("0 added, 1 deleted, 1 modified (2 model, 0 presentation)", lines.getFirst());
    assertTrue(
        lines.stream().anyMatch(l -> l.contains("properties.name: \"Billing\" -> \"Invoicing\"")),
        lines.toString());
  }

  // ---- through Git ------------------------------------------------------------------------

  @Nested
  class ThroughGit {
    @TempDir Path temp;
    GitRepo repo;
    Path model;
    Git git;

    @BeforeEach
    void repository() throws Exception {
      repo = GitRepo.init(temp.resolve("repo"));
      model = repo.dir().resolve("model");
      try (var store = GenericStore.create(model, base)) {
        // Written with the base content.
      }
      repo.commitAll("base");
      repo.require("branch", "feature");
      git = Git.open(model, repo.environment());
    }

    void commitOn(String branch, UnaryOperator<Snapshot> edit) throws Exception {
      repo.require("checkout", "-q", branch);
      try (var store = GenericStore.open(model, Capabilities.none())) {
        store.save(edit.apply(store.snapshot()));
      }
      repo.commitAll(branch + " edit");
    }

    static UnaryOperator<Snapshot> rename(UUID id, String name) {
      return s -> s.edit().put(GenericMergeTest.with(s, id, "name", new Text(name))).build();
    }

    GenericConflictSession stoppedMerge() throws Exception {
      commitOn("feature", rename(BILLING, "Theirs"));
      commitOn("main", s -> rename(LEDGER, "Books").apply(rename(BILLING, "Ours").apply(s)));
      assertFalse(repo.run("merge", "feature").ok(), "the record files conflict textually");
      return GenericConflictSession.start(git, Capabilities.none(), Map.of());
    }

    @Test
    void readsRevisionsAndResolvesAStoppedMerge() throws Exception {
      var session = stoppedMerge();
      assertEquals(RepositoryState.Operation.MERGE, session.inputs().operation());
      assertEquals(
          List.of(Kind.PROPERTY),
          session.result().decisions().stream().map(GenericMerge.Conflict::kind).toList());
      assertEquals(OptionalInt.of(2), git.formatVersion("HEAD"));
      var key = session.result().decisions().getFirst().key();
      session.saveDraft(Map.of(key, Resolution.theirs()));
      var again = GenericConflictSession.start(git, Capabilities.none(), Map.of());
      assertEquals(Map.of(key, Resolution.theirs()), again.loadDraft());
      assertTrue(again.lines().get(1).contains("properties.name"), again.lines().toString());

      var applied = again.apply(again.loadDraft(), false);
      assertTrue(applied.resolved().valid());
      assertTrue(
          applied.written().contains(ModelLayout.element(BILLING)), applied.written().toString());
      assertTrue(Files.isDirectory(applied.backup()));
      assertTrue(repo.unmergedPaths().isEmpty(), "the resolved files are staged");
      assertTrue(again.loadDraft().isEmpty(), "applying discards the draft");
      var load = GenericReader.load(model, Capabilities.none());
      assertTrue(load.writable(), load.diagnostics().toString());
      assertEquals(
          new Text("Theirs"), load.snapshot().item(BILLING).orElseThrow().get("name").get());
      assertEquals(
          new Text("Books"),
          load.snapshot().item(LEDGER).orElseThrow().get("name").get(),
          "ours' clean change is kept");
      assertTrue(repo.run("commit", "-q", "--no-edit").ok());
    }

    @Test
    void refusesAMergedRecordOverTheReaderLimitWithoutWritingOrStaging() throws Exception {
      commitOn(
          "feature",
          s ->
              s.edit()
                  .put(
                      s.item(BILLING)
                          .orElseThrow()
                          .with("name", new Text("Theirs"))
                          .withExtensions(
                              Extensions.of(
                                  Map.of(
                                      "test:theirs",
                                      new JsonValue.JsonString("t".repeat(550000))))))
                  .build());
      commitOn(
          "main",
          s ->
              s.edit()
                  .put(
                      s.item(BILLING)
                          .orElseThrow()
                          .with("name", new Text("Ours"))
                          .withExtensions(
                              Extensions.of(
                                  Map.of(
                                      "test:ours", new JsonValue.JsonString("o".repeat(550000))))))
                  .build());
      assertTrue(git.loadGeneric("main", Capabilities.none()).writable());
      assertTrue(git.loadGeneric("feature", Capabilities.none()).writable());
      assertFalse(repo.run("merge", "feature").ok());
      var session = GenericConflictSession.start(git, Capabilities.none(), Map.of());
      var choices = all(session.result(), Resolution.ours());
      assertTrue(session.result().resolve(choices).valid());
      session.saveDraft(choices);
      var before = DirectoryContents.read(model);
      var index = repo.require("ls-files", "--stage");
      var error = assertThrows(IOException.class, () -> session.apply(choices, false));
      assertTrue(error.getMessage().contains("exceeds 1 MiB"), error.getMessage());
      assertTrue(DirectoryContents.changedPaths(before, DirectoryContents.read(model)).isEmpty());
      assertEquals(index, repo.require("ls-files", "--stage"));
      assertEquals(choices, session.loadDraft());
      assertFalse(Journal.pending(model));
    }

    @Test
    void refusesToOverwriteLocalChanges() throws Exception {
      var session = stoppedMerge();
      var gateway = model.resolve(ModelLayout.element(GATEWAY));
      Files.writeString(gateway, Files.readString(gateway) + "\n");
      var error =
          assertThrows(
              GitException.class,
              () -> session.apply(all(session.result(), Resolution.ours()), false));
      assertTrue(error.getMessage().contains("uncommitted changes"), error.getMessage());
    }

    @Test
    void reportsWhenNothingIsInProgress() {
      var error =
          assertThrows(
              GitException.class,
              () -> GenericConflictSession.start(git, Capabilities.none(), Map.of()));
      assertTrue(error.getMessage().startsWith("No merge"), error.getMessage());
    }
  }
}
