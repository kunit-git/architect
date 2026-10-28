package dev.architect.storage;

import static dev.architect.testkit.ServicesModel.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.Bounds;
import dev.architect.model.generic.Value.Text;
import dev.architect.profiles.Capabilities;
import dev.architect.profiles.model.Snapshot;
import dev.architect.testkit.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 * Fault injection at every durable step of a record save that creates, replaces and deletes files
 * (ported from the format-1 {@code JournalTest}; profile changes are covered by {@link
 * GenericStoreTest}). After a simulated crash the model must report pending recovery, and recovery
 * must produce exactly the old or exactly the new content: never a mixture, never silent loss.
 */
class GenericJournalTest {
  @TempDir Path temp;

  static final UUID ADDED = UUID.fromString("abcdef01-2345-4678-89ab-cdef01234567");

  /** Thrown from the hook; not an IOException, so the store cannot react (like a crash). */
  static final class SimulatedCrash extends RuntimeException {}

  private static Snapshot edit(Snapshot s) {
    return s.edit()
        .put(s.item(BILLING).orElseThrow().with("name", new Text("Invoicing")))
        .put(s.item(LEDGER).orElseThrow().withId(ADDED).with("name", new Text("Archive")))
        .removeItem(INVOICES)
        .put(s.nodes().get(BILLING_NODE).withBounds(Bounds.of(1, 2, 160, 80)))
        .build();
  }

  private Path freshModel(String name) throws Exception {
    try (var store = GenericStore.create(temp.resolve(name), ServicesModel.build())) {
      return store.root();
    }
  }

  private static GenericStore open(Path dir) throws IOException {
    return GenericStore.open(dir, Capabilities.none());
  }

  private List<String> steps() throws Exception {
    var steps = new ArrayList<String>();
    try (var store = open(freshModel("steps"))) {
      store.save(edit(store.snapshot()), steps::add);
    }
    return steps;
  }

  @Test
  void crashAtEveryStepRecoversToExactlyOldOrNewContent() throws Exception {
    var steps = steps();
    assertTrue(steps.contains("prepared") && steps.contains("committed"), steps.toString());
    assertTrue(steps.indexOf("staging-durable") < steps.indexOf("committed"));
    assertTrue(steps.indexOf("targets-durable") > steps.indexOf("applied:0"));
    var reference = freshModel("reference");
    var oldBytes = DirectoryContents.read(reference);
    try (var store = open(reference)) {
      store.save(edit(store.snapshot()));
    }
    var newBytes = DirectoryContents.read(reference);
    int commitIndex = steps.indexOf("committed");
    for (int i = 0; i < steps.size(); i++) {
      var crashAt = steps.get(i);
      var dir = freshModel("crash-" + i);
      try (var store = open(dir)) {
        assertThrows(
            SimulatedCrash.class,
            () ->
                store.save(
                    edit(store.snapshot()),
                    step -> {
                      if (step.equals(crashAt)) throw new SimulatedCrash();
                    }));
      }
      var pending = GenericReader.load(dir);
      assertTrue(
          pending.diagnostics().stream().anyMatch(d -> d.code().equals("RECOVERY_PENDING")),
          "crash at " + crashAt);
      assertThrows(ModelNotWritableException.class, () -> open(dir));
      var result = Journal.recover(dir);
      assertTrue(result.resolved(), crashAt + ": " + result);
      var expected =
          i < commitIndex
              ? RecoveryResult.Outcome.DISCARDED_UNCOMMITTED
              : RecoveryResult.Outcome.ROLLED_FORWARD;
      assertEquals(List.of(expected), result.outcomes(), "crash at " + crashAt);
      var after = DirectoryContents.read(dir);
      assertTrue(
          DirectoryContents.changedPaths(i < commitIndex ? oldBytes : newBytes, after).isEmpty(),
          "crash at " + crashAt + " left mixed content");
      assertFalse(Journal.pending(dir));
      assertEquals(List.of(), GenericReader.load(dir).diagnostics(), "crash at " + crashAt);
      open(dir).close();
    }
  }

  @Test
  void ioFailureAfterCommitIsRecoveredImmediately() throws Exception {
    var dir = freshModel("io");
    try (var store = open(dir)) {
      var original = store.snapshot();
      var e =
          assertThrows(
              IOException.class,
              () ->
                  store.save(
                      edit(store.snapshot()),
                      step -> {
                        if (step.equals("applied:0")) throw new IOException("disk full");
                      }));
      assertEquals("disk full", e.getMessage());
      assertTrue(store.isRecoveryRequired());
      assertThrows(IllegalStateException.class, () -> store.save(original));
      assertThrows(IllegalStateException.class, store::canonicalize);
    }
    assertFalse(Journal.pending(dir));
    var loaded = GenericReader.load(dir);
    assertEquals(List.of(), loaded.diagnostics());
    assertEquals(
        Optional.of(new Text("Invoicing")),
        loaded.snapshot().item(BILLING).orElseThrow().get("name"));
  }

  @Test
  void ioFailureBeforeCommitLeavesTheModelUntouched() throws Exception {
    var dir = freshModel("io-early");
    var before = DirectoryContents.read(dir);
    try (var store = open(dir)) {
      assertThrows(
          IOException.class,
          () ->
              store.save(
                  edit(store.snapshot()),
                  step -> {
                    if (step.equals("prepared")) throw new IOException("permission denied");
                  }));
    }
    assertFalse(Journal.pending(dir));
    assertTrue(DirectoryContents.changedPaths(before, DirectoryContents.read(dir)).isEmpty());
  }

  private Path crashAfter(String name, String step) throws Exception {
    var dir = freshModel(name);
    try (var store = open(dir)) {
      assertThrows(
          SimulatedCrash.class,
          () ->
              store.save(
                  edit(store.snapshot()),
                  s -> {
                    if (s.equals(step)) throw new SimulatedCrash();
                  }));
    }
    return dir;
  }

  private static Path transaction(Path dir) throws IOException {
    try (var list = Files.list(dir.resolve(ModelLayout.LOCAL).resolve(Journal.DIRECTORY))) {
      return list.findFirst().orElseThrow();
    }
  }

  @Test
  void damagedStagedBytesRollBackToThePreviousContent() throws Exception {
    var dir = crashAfter("damaged", "applied:0");
    var reference = freshModel("damaged-reference");
    var tx = transaction(dir);
    try (var staged = Files.list(tx.resolve("staged"))) {
      for (var file : staged.toList()) Files.writeString(file, "corrupt");
    }
    var result = Journal.recover(dir);
    assertEquals(List.of(RecoveryResult.Outcome.ROLLED_BACK), result.outcomes());
    assertTrue(
        DirectoryContents.changedPaths(
                DirectoryContents.read(reference), DirectoryContents.read(dir))
            .isEmpty());
  }

  @Test
  void externalEditsAfterACrashBlockRecoveryWithoutChangingAnything() throws Exception {
    var dir = crashAfter("blocked", "committed");
    var target = dir.resolve(ModelLayout.element(BILLING));
    Files.writeString(target, "edited by hand");
    var before = DirectoryContents.read(dir);
    var result = Journal.recover(dir);
    assertFalse(result.resolved());
    assertTrue(result.problems().getFirst().contains(ModelLayout.element(BILLING)));
    assertTrue(Journal.pending(dir), "journal is kept for a later decision");
    assertTrue(DirectoryContents.changedPaths(before, DirectoryContents.read(dir)).isEmpty());
  }

  @Test
  void journalsCannotNameArbitraryPaths() throws Exception {
    var dir = crashAfter("traversal", "committed");
    var journal = transaction(dir).resolve("journal.json");
    Files.writeString(
        journal,
        Files.readString(journal)
            .replaceFirst("\"path\": \"[^\"]+\"", "\"path\": \"../escape.json\""));
    var result = Journal.recover(dir);
    assertFalse(result.resolved());
    assertFalse(Files.exists(temp.resolve("escape.json")));
    assertTrue(Journal.isRecordPath("elements/ab/abcdef01-2345-4678-89ab-cdef01234567.json"));
    assertFalse(Journal.isRecordPath("elements/ab/../../x.json"));
    assertFalse(Journal.isRecordPath(".gitignore"));
  }

  @Test
  void externalEditsDuringStagingAndApplicationArePreserved() throws Exception {
    for (var checkpoint : List.of("prepared", "staging-durable", "committed", "applied:0")) {
      var dir = freshModel("external-" + checkpoint.replace(':', '-'));
      var target = dir.resolve(ModelLayout.element(BILLING));
      try (var store = open(dir)) {
        assertThrows(
            ExternalChangeException.class,
            () ->
                store.save(
                    edit(store.snapshot()),
                    step -> {
                      if (step.equals(checkpoint)) Files.writeString(target, "external edit");
                    }));
      }
      assertEquals("external edit", Files.readString(target), checkpoint);
      if (checkpoint.equals("committed") || checkpoint.equals("applied:0")) {
        assertTrue(Journal.pending(dir));
        assertFalse(Journal.recover(dir).resolved());
      } else assertFalse(Journal.pending(dir));
    }
  }

  @Test
  void aFileCreatedDuringStagingIsNotReplaced() throws Exception {
    var dir = freshModel("creation-race");
    var target = dir.resolve(ModelLayout.element(ADDED));
    try (var store = open(dir)) {
      assertThrows(
          ExternalChangeException.class,
          () ->
              store.save(
                  edit(store.snapshot()),
                  step -> {
                    if (step.equals("prepared")) {
                      Files.createDirectories(target.getParent());
                      Files.writeString(target, "external creation");
                    }
                  }));
    }
    assertEquals("external creation", Files.readString(target));
  }

  @Test
  @org.junit.jupiter.api.condition.DisabledOnOs(org.junit.jupiter.api.condition.OS.WINDOWS)
  void recoveryRejectsLinkedTargetsAndJournalFiles() throws Exception {
    for (var kind :
        List.of("shard", "target", "staged", "backup", "journal", "transaction", "local")) {
      var dir = crashAfter("linked-" + kind, "committed");
      var tx = transaction(dir);
      var original =
          switch (kind) {
            case "shard" -> dir.resolve(ModelLayout.element(BILLING)).getParent();
            case "target" -> dir.resolve(ModelLayout.element(BILLING));
            case "staged" -> tx.resolve("staged");
            case "backup" -> tx.resolve("backup");
            case "journal" -> tx.resolve("journal.json");
            case "transaction" -> tx;
            default -> dir.resolve(ModelLayout.LOCAL);
          };
      var outside = temp.resolve("outside-" + kind);
      Files.move(original, outside);
      Files.createSymbolicLink(original, outside);
      var before =
          Files.isDirectory(outside)
              ? DirectoryContents.read(outside)
              : new TreeMap<>(Map.of("file", Files.readAllBytes(outside)));
      if (kind.equals("local")) assertThrows(IOException.class, () -> Journal.recover(dir));
      else assertFalse(Journal.recover(dir).resolved(), kind);
      var after =
          Files.isDirectory(outside)
              ? DirectoryContents.read(outside)
              : new TreeMap<>(Map.of("file", Files.readAllBytes(outside)));
      assertTrue(DirectoryContents.changedPaths(before, after).isEmpty(), kind);
      assertTrue(Files.isSymbolicLink(original), "evidence retained: " + kind);
    }
  }
}
