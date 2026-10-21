package dev.architect.commands;

import static dev.architect.commands.IndexAndDeltaTest.sameContent;
import static dev.architect.testkit.SampleModels.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.*;
import dev.architect.storage.*;
import dev.architect.testkit.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

class ModelSessionTest {
  @TempDir Path temp;
  Path dir;

  @BeforeEach
  void setUp() throws Exception {
    dir = temp.resolve("model ✓");
    try (var store = ModelStore.create(dir, MODEL, "Orders")) {
      store.save(SampleModels.orders());
    }
  }

  /** Writes the difference between two snapshots directly, as Git or another tool would. */
  private void writeExternally(ModelSnapshot base, ModelSnapshot edited) throws Exception {
    for (var change : DirtyRecords.between(base, edited).entrySet()) {
      var file = ModelLayout.resolve(dir, change.getKey());
      if (change.getValue() == null) Files.delete(file);
      else {
        Files.createDirectories(file.getParent());
        Files.write(file, change.getValue());
      }
    }
    // Like Git, leave no empty directories behind.
    try (var paths = Files.walk(dir)) {
      for (var path : paths.sorted(Comparator.reverseOrder()).toList())
        if (Files.isDirectory(path) && !path.equals(dir)) {
          try (var entries = Files.list(path)) {
            if (entries.findAny().isEmpty()) Files.delete(path);
          }
        }
    }
  }

  private static ModelSnapshot renamed(ModelSnapshot m, UUID id, String name) {
    return m.edit().put(ElementEdits.renamed(m.elements().get(id), name)).build();
  }

  @Test
  void editsSaveAndReopenWithTheSameIdentitiesAndCanonicalFiles() throws Exception {
    var created = temp.resolve("new model");
    ModelSnapshot saved;
    try (var session = ModelSession.create(created, "Shop")) {
      assertFalse(session.isDirty());
      var model = session.state().snapshot().modelId();
      var r =
          session.execute(
              "build",
              List.of(
                  CreateElement.named(ElementKind.PACKAGE, model, "Orders"),
                  CreateElement.named(ElementKind.CLASS, model, "Order")));
      var pkg = r.created().get(0);
      var order = r.created().get(1);
      session.execute(Move.to(order, pkg));
      session.execute(CreateElement.named(ElementKind.ATTRIBUTE, order, "número ✓"));
      session.execute(new CreateDiagram(null, pkg, DiagramKind.CLASS_DIAGRAM, "Overview"));
      assertTrue(session.isDirty());
      var result = session.save();
      assertEquals(4, result.written().size());
      assertFalse(session.isDirty());
      assertTrue(session.save().isEmpty(), "saving an unchanged model writes nothing");
      saved = session.state().snapshot();
      assertTrue(session.canUndo(), "undo history survives a save");
    }
    var loaded = ModelReader.load(created);
    assertEquals(List.of(), loaded.diagnostics(), "files are canonical and readable");
    try (var reopened = ModelSession.open(created)) {
      assertEquals(sameContent(saved), sameContent(reopened.state().snapshot()));
      assertFalse(reopened.canUndo(), "undo history is not persisted");
    }
  }

  @Test
  void aRenameSavesExactlyOneFileAndOpeningWritesNothing() throws Exception {
    var before = DirectoryContents.read(dir);
    try (var session = ModelSession.open(dir)) {
      assertTrue(session.save().isEmpty());
      session.execute(new Rename(ORDER, "Bestellung"));
      session.undo();
      assertFalse(session.isDirty());
      assertTrue(session.save().isEmpty(), "undoing to the saved state leaves nothing to write");
      session.execute(new Rename(ORDER, "Bestellung"));
      assertEquals(List.of(ModelLayout.element(ORDER)), session.save().written());
    }
    var after = DirectoryContents.read(dir);
    assertEquals(Set.of(ModelLayout.element(ORDER)), DirectoryContents.changedPaths(before, after));
  }

  @Test
  void onlyOneSessionCanEditAModel() throws Exception {
    try (var session = ModelSession.open(dir)) {
      assertThrows(ModelLockedException.class, () -> ModelSession.open(dir));
      session.close();
      assertThrows(IllegalStateException.class, () -> session.execute(new Rename(ORDER, "x")));
      assertThrows(IllegalStateException.class, session::save);
    }
    try (var again = ModelSession.open(dir)) {
      assertEquals(ModelSession.Status.OPEN, again.status());
    }
  }

  @Test
  void invalidSessionOptionsDoNotKeepTheModelLockedOrCreateFiles() throws Exception {
    for (int limit : List.of(0, -1)) {
      assertThrows(
          IllegalArgumentException.class, () -> ModelSession.open(dir, UUID::randomUUID, limit));
      try (var session = ModelSession.open(dir)) {
        assertEquals(ModelSession.Status.OPEN, session.status());
      }
    }
    assertThrows(NullPointerException.class, () -> ModelSession.open(dir, null, 10));
    try (var session = ModelSession.open(dir)) {
      assertEquals(ModelSession.Status.OPEN, session.status());
    }
    var created = temp.resolve("invalid-options");
    assertThrows(
        NullPointerException.class, () -> ModelSession.create(created, MODEL, "Orders", null));
    assertFalse(Files.exists(created), "invalid options must be rejected before creating files");
    try (var session = ModelSession.create(created, "Orders")) {
      assertEquals(ModelSession.Status.OPEN, session.status());
    }
  }

  @Test
  void savingFromAListenerIsRejectedBeforeWritingOrChangingTheCleanState() throws Exception {
    var original = DirectoryContents.read(dir);
    try (var session = ModelSession.open(dir)) {
      var events = new ArrayList<ModelChange>();
      ModelListener listener =
          change -> {
            events.add(change);
            assertThrows(IllegalStateException.class, session::save);
          };
      session.addListener(listener);
      session.execute(new Rename(ORDER, "Unsaved"));
      assertEquals(1, events.size());
      assertTrue(DirectoryContents.changedPaths(original, DirectoryContents.read(dir)).isEmpty());
      assertTrue(session.isDirty());
      assertEquals(Set.of(ORDER), session.pendingChanges().changedIds());
      session.undo();
      assertFalse(session.isDirty());
      assertTrue(session.pendingChanges().isEmpty());
      assertEquals(
          sameContent(ModelReader.load(dir).snapshot()), sameContent(session.state().snapshot()));
      session.redo();
      assertTrue(session.isDirty());
      session.save();
      assertFalse(session.isDirty());
      assertEquals("Unsaved", ModelReader.load(dir).snapshot().elements().get(ORDER).label());
      assertEquals(
          List.of(
              ModelChange.Kind.EXECUTE,
              ModelChange.Kind.UNDO,
              ModelChange.Kind.REDO,
              ModelChange.Kind.SAVED),
          events.stream().map(ModelChange::kind).toList());
    }
  }

  @Test
  void reloadingOrClosingFromAListenerCannotChangeTheSessionBaselineOrLock() throws Exception {
    try (var session = ModelSession.open(dir)) {
      var orders = SampleModels.orders();
      writeExternally(orders, renamed(orders, CUSTOMER, "External"));
      ModelListener listener =
          change -> {
            assertThrows(IllegalStateException.class, session::reload);
            assertThrows(IllegalStateException.class, session::reloadDiscardingChanges);
            assertThrows(IllegalStateException.class, session::close);
          };
      session.addListener(listener);
      session.execute(new Rename(ORDER, "Local"));
      session.removeListener(listener);
      assertEquals(ModelSession.Status.OPEN, session.status());
      assertThrows(ModelLockedException.class, () -> ModelSession.open(dir));
      assertEquals(new TreeSet<>(Set.of(ModelLayout.element(CUSTOMER))), session.checkDisk());
      assertEquals("Local", session.state().snapshot().elements().get(ORDER).label());
      assertEquals(
          orders.elements().get(CUSTOMER), session.state().snapshot().elements().get(CUSTOMER));
      assertEquals(ReloadResult.Outcome.RELOADED, session.reload().outcome());
      assertEquals("External", session.state().snapshot().elements().get(CUSTOMER).label());
      assertEquals(Set.of(ORDER), session.pendingChanges().changedIds());
      session.save();
      assertFalse(session.isDirty());
      assertEquals(
          sameContent(ModelReader.load(dir).snapshot()), sameContent(session.state().snapshot()));
    }
  }

  @Test
  void savingNeverOverwritesExternalChanges() throws Exception {
    try (var session = ModelSession.open(dir)) {
      session.execute(new Rename(ORDER, "Ours"));
      var orders = SampleModels.orders();
      writeExternally(orders, renamed(orders, ORDER, "Theirs"));
      var external = Files.readAllBytes(ModelLayout.resolve(dir, ModelLayout.element(ORDER)));
      var e = assertThrows(ExternalChangeException.class, session::save);
      assertEquals(List.of(ModelLayout.element(ORDER)), e.paths());
      assertArrayEquals(
          external, Files.readAllBytes(ModelLayout.resolve(dir, ModelLayout.element(ORDER))));
      assertTrue(session.isDirty());
      assertEquals(ModelSession.Status.OPEN, session.status());
      assertEquals(new TreeSet<>(Set.of(ModelLayout.element(ORDER))), session.checkDisk());
    }
  }

  @Test
  void reloadMergesExternalChangesWithUnsavedEdits() throws Exception {
    try (var session = ModelSession.open(dir)) {
      assertEquals(ReloadResult.Outcome.UNCHANGED, session.reload().outcome());
      session.execute(new Rename(ORDER, "Ours"));
      var orders = SampleModels.orders();
      var invoice = UUID.fromString("20000000-0000-4000-8000-000000000002");
      var theirs =
          renamed(orders, CUSTOMER, "Kunde")
              .edit()
              .put(
                  new UmlClass(
                      invoice, SALES, "Invoice", Visibility.PUBLIC, false, "", Extensions.NONE))
              .removeDiagram(SERVICES)
              .build();
      writeExternally(orders, theirs);
      var events = new ArrayList<ModelChange>();
      session.addListener(events::add);

      var result = session.reload();
      assertEquals(ReloadResult.Outcome.RELOADED, result.outcome());
      assertTrue(result.changedPaths().contains(ModelLayout.element(invoice)));
      assertEquals(
          Set.of(CUSTOMER, invoice, SERVICES),
          intersect(result.applied().changedIds(), Set.of(CUSTOMER, invoice, SERVICES, ORDER)));
      var s = session.state().snapshot();
      assertEquals("Ours", s.elements().get(ORDER).label());
      assertEquals("Kunde", s.elements().get(CUSTOMER).label());
      assertTrue(s.elements().containsKey(invoice));
      assertFalse(s.diagrams().containsKey(SERVICES));
      assertTrue(session.isDirty());
      assertEquals(Set.of(ORDER), session.pendingChanges().changedIds());
      assertFalse(session.canUndo(), "reload invalidates undo history");
      assertEquals(ModelChange.Kind.RELOAD, events.getLast().kind());
      assertEquals(List.of(ModelLayout.element(ORDER)), session.save().written());
      assertEquals(sameContent(s), sameContent(ModelReader.load(dir).snapshot()));
    }
  }

  private static Set<UUID> intersect(Set<UUID> a, Set<UUID> b) {
    var out = new HashSet<>(a);
    out.retainAll(b);
    return out;
  }

  @Test
  void conflictingExternalChangesAreReportedAndNothingIsChosenSilently() throws Exception {
    try (var session = ModelSession.open(dir)) {
      session.execute(new Rename(ORDER, "Ours"));
      var orders = SampleModels.orders();
      writeExternally(orders, renamed(orders, ORDER, "Theirs"));
      var before = session.state();
      var result = session.reload();
      assertEquals(ReloadResult.Outcome.CONFLICT, result.outcome());
      assertEquals(Set.of(ORDER), result.conflicts());
      assertSame(before, session.state());

      // Keep the unsaved work, then take the disk version.
      var copy = temp.resolve("recovery copy");
      session.saveCopy(copy);
      assertEquals("Ours", ModelReader.load(copy).snapshot().elements().get(ORDER).label());
      assertEquals(List.of(), ModelReader.load(copy).diagnostics());
      assertEquals(ReloadResult.Outcome.RELOADED, session.reloadDiscardingChanges().outcome());
      assertEquals("Theirs", session.state().snapshot().elements().get(ORDER).label());
      assertFalse(session.isDirty());
    }
  }

  @Test
  void unreadableDiskContentBlocksReloadWithoutChangingTheSession() throws Exception {
    try (var session = ModelSession.open(dir)) {
      var file = ModelLayout.resolve(dir, ModelLayout.element(ORDER));
      var text = Files.readString(file);
      Files.writeString(
          file,
          "<<<<<<< ours\n" + text + "=======\n" + text + ">>>>>>> theirs\n",
          StandardCharsets.UTF_8);
      var before = session.state();
      var result = session.reload();
      assertEquals(ReloadResult.Outcome.BLOCKED, result.outcome());
      assertEquals("GIT_CONFLICT_MARKERS", result.diagnostics().getFirst().code());
      assertSame(before, session.state());
      assertEquals(ReloadResult.Outcome.BLOCKED, session.reloadDiscardingChanges().outcome());
    }
  }

  @Test
  void aCrashAfterTheCommitPointIsRecoveredForward() throws Exception {
    try (var session = ModelSession.open(dir)) {
      session.execute(new Rename(ORDER, "Bestellung"));
      session.execute(Delete.of(CUSTOMER));
      var edited = session.state().snapshot();
      session.saver =
          (store, snapshot) -> StoreFaults.saveCrashingAfter(store, snapshot, "committed");
      assertThrows(StoreFaults.SimulatedCrash.class, session::save);
      assertEquals(ModelSession.Status.RECOVERY_REQUIRED, session.status());
      assertThrows(IllegalStateException.class, () -> session.execute(new Rename(ORDER, "x")));
      assertThrows(IllegalStateException.class, session::save);
      assertThrows(IllegalStateException.class, session::undo);

      var outcome = session.recover();
      assertTrue(outcome.resolved());
      assertEquals(List.of(RecoveryResult.Outcome.ROLLED_FORWARD), outcome.journal().outcomes());
      assertEquals(ModelSession.Status.OPEN, session.status());
      assertFalse(session.isDirty(), "the interrupted save completed");
      assertEquals(sameContent(edited), sameContent(session.state().snapshot()));
      assertEquals(sameContent(edited), sameContent(ModelReader.load(dir).snapshot()));
      session.saver = ModelStore::save;
      session.execute(new Rename(ORDER, "Again"));
      assertEquals(List.of(ModelLayout.element(ORDER)), session.save().written());
    }
  }

  @Test
  void aCrashBeforeTheCommitPointKeepsTheEditsUnsaved() throws Exception {
    var before = DirectoryContents.read(dir);
    try (var session = ModelSession.open(dir)) {
      session.execute(new Rename(ORDER, "Bestellung"));
      session.saver =
          (store, snapshot) -> StoreFaults.saveCrashingAfter(store, snapshot, "prepared");
      assertThrows(StoreFaults.SimulatedCrash.class, session::save);
      assertEquals(ModelSession.Status.RECOVERY_REQUIRED, session.status());
      var outcome = session.recover();
      assertEquals(
          List.of(RecoveryResult.Outcome.DISCARDED_UNCOMMITTED), outcome.journal().outcomes());
      assertEquals(DirectoryContents.read(dir).keySet(), before.keySet());
      assertTrue(session.isDirty(), "the edit is still pending");
      assertEquals("Bestellung", session.state().snapshot().elements().get(ORDER).label());
      session.saver = ModelStore::save;
      assertEquals(List.of(ModelLayout.element(ORDER)), session.save().written());
    }
  }

  @Test
  void aModelWithAnInterruptedSaveMustBeRecoveredBeforeOpening() throws Exception {
    var session = ModelSession.open(dir);
    session.execute(new Rename(ORDER, "Bestellung"));
    session.saver =
        (store, snapshot) -> StoreFaults.saveCrashingAfter(store, snapshot, "committed");
    assertThrows(StoreFaults.SimulatedCrash.class, session::save);
    session.close(); // like a process exit: the journal stays behind
    var e = assertThrows(ModelNotWritableException.class, () -> ModelSession.open(dir));
    assertEquals("RECOVERY_PENDING", e.diagnostics().getFirst().code());
    assertTrue(ModelSession.recoverDirectory(dir).resolved());
    try (var reopened = ModelSession.open(dir)) {
      assertEquals("Bestellung", reopened.state().snapshot().elements().get(ORDER).label());
    }
  }

  @Test
  void theWatcherReportsVerifiedExternalChangesButNotTheSessionsOwnSaves() throws Exception {
    var reports = new LinkedBlockingQueue<SortedSet<String>>();
    try (var session = ModelSession.open(dir);
        var watcher = ExternalChangeWatcher.start(session, reports::add, 100)) {
      session.execute(new Rename(ORDER, "Saved by us"));
      session.save();
      var orders = SampleModels.orders();
      writeExternally(orders, renamed(orders, CUSTOMER, "Kunde"));
      var report = reports.poll(20, TimeUnit.SECONDS);
      assertNotNull(report, "no external change reported");
      // Our own save may race with the first event batch, but it is never reported as external.
      assertEquals(new TreeSet<>(Set.of(ModelLayout.element(CUSTOMER))), report);
      assertEquals(ReloadResult.Outcome.RELOADED, session.reload().outcome());
    }
  }
}
