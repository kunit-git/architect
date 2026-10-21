package dev.architect.storage;

import static dev.architect.testkit.SampleModels.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.*;
import dev.architect.testkit.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.*;
import org.junit.jupiter.api.io.TempDir;

class ModelStoreTest {
  @TempDir Path temp;
  Path dir;

  @BeforeEach
  void setUp() throws Exception {
    dir = temp.resolve("model with spaces ✓");
    GoldenFilesTest.writeOrders(dir);
  }

  private Set<String> touchedBy(java.util.function.UnaryOperator<ModelSnapshot> edit)
      throws Exception {
    var before = DirectoryContents.read(dir);
    SaveResult result;
    try (var store = ModelStore.open(dir)) {
      result = store.save(edit.apply(store.snapshot()));
    }
    var changed = DirectoryContents.changedPaths(before, DirectoryContents.read(dir));
    var reported = new TreeSet<String>(result.written());
    reported.addAll(result.deleted());
    assertEquals(changed, reported, "SaveResult must describe exactly the files on disk");
    return changed;
  }

  @Test
  void newModelContainsManifestRootAndGitFiles(@TempDir Path other) throws Exception {
    var created = other.resolve("new");
    var id = UUID.fromString("11111111-2222-4333-8444-555555555555");
    try (var store = ModelStore.create(created, id, "Neu ✓")) {
      assertEquals("Neu ✓", store.snapshot().elements().get(id).label());
    }
    assertEquals(
        Set.of(
            ".gitattributes",
            ".gitignore",
            "architect-model.json",
            "elements/11/11111111-2222-4333-8444-555555555555.json"),
        DirectoryContents.read(created).keySet());
    assertEquals(".architect-local/\n", Files.readString(created.resolve(".gitignore")));
    assertThrows(FileAlreadyExistsException.class, () -> ModelStore.create(created, id, "again"));
  }

  @Test
  void loadingAndOpeningNeverWriteModelFiles() throws Exception {
    var bytes = DirectoryContents.read(dir);
    var times = DirectoryContents.modificationTimes(dir);
    Thread.sleep(20);
    ModelReader.load(dir);
    try (var store = ModelStore.open(dir)) {
      assertTrue(store.save(store.snapshot()).isEmpty(), "unchanged model must not be written");
      assertTrue(store.save(SampleModels.orders()).isEmpty(), "equal values must not be written");
    }
    assertTrue(DirectoryContents.changedPaths(bytes, DirectoryContents.read(dir)).isEmpty());
    assertEquals(times, DirectoryContents.modificationTimes(dir));
  }

  @Test
  void renameWritesExactlyOneSemanticRecord() throws Exception {
    var changed =
        touchedBy(
            m -> m.edit().put(ElementEdits.renamed(m.elements().get(ORDER), "Bestellung")).build());
    assertEquals(Set.of(ModelLayout.element(ORDER)), changed);
  }

  @Test
  void movingAPackageDoesNotRewriteDescendants() throws Exception {
    var changed =
        touchedBy(
            m -> m.edit().put(ElementEdits.moved(m.elements().get(ORDERING), PAYMENTS)).build());
    assertEquals(Set.of(ModelLayout.element(ORDERING)), changed);
    var reloaded = ModelReader.load(dir).snapshot();
    assertEquals(PAYMENTS, reloaded.elements().get(ORDERING).ownerId());
    assertEquals(ORDERING, reloaded.elements().get(ORDER).ownerId());
  }

  @Test
  void movingAShapeRewritesOnlyItsPresentationRecord() throws Exception {
    var changed =
        touchedBy(m -> m.edit().put(m.nodes().get(ORDER_NODE).movedTo(80.333, 95.5)).build());
    assertEquals(Set.of(ModelLayout.node(OVERVIEW, ORDER_NODE)), changed);
    assertEquals(
        Geometry.of("80.33"), ModelReader.load(dir).snapshot().nodes().get(ORDER_NODE).x());
  }

  @Test
  void addingAnElementTouchesOnlyItsOwnFile() throws Exception {
    var id = UUID.fromString("abcdef01-2345-4678-89ab-cdef01234567");
    var changed =
        touchedBy(
            m ->
                m.edit()
                    .put(
                        new UmlClass(
                            id, SALES, "Invoice", Visibility.PUBLIC, false, "", Extensions.NONE))
                    .build());
    assertEquals(Set.of("elements/ab/abcdef01-2345-4678-89ab-cdef01234567.json"), changed);
  }

  @Test
  void deletingRecordsRemovesFilesAndEmptyDirectories() throws Exception {
    var changed = touchedBy(m -> m.edit().removeElement(CUSTOMER).removeDiagram(SERVICES).build());
    assertTrue(changed.contains(ModelLayout.element(CUSTOMER)));
    assertTrue(changed.contains(ModelLayout.diagram(SERVICES)));
    assertFalse(Files.exists(dir.resolve("diagrams").resolve(SERVICES.toString())));
    var shard = dir.resolve("elements").resolve(CUSTOMER.toString().substring(0, 2));
    assertTrue(
        !Files.exists(shard) || Files.list(shard).findAny().isPresent(),
        "empty shard directories are pruned");
    assertTrue(Files.isDirectory(dir.resolve("elements")));
  }

  @Test
  void secondWriterIsRejectedUntilTheFirstCloses() throws Exception {
    try (var first = ModelStore.open(dir)) {
      var e = assertThrows(ModelLockedException.class, () -> ModelStore.open(dir));
      assertTrue(e.getMessage().contains("Attach to that session"));
      assertTrue(ModelReader.load(dir).writable(), "read-only loading needs no lock");
    }
    ModelStore.open(dir).close();
  }

  @Test
  void externalChangesAreNeverOverwritten() throws Exception {
    try (var store = ModelStore.open(dir)) {
      var file = dir.resolve(ModelLayout.element(ORDER));
      var external = Files.readString(file).replace("\"Order\"", "\"Changed elsewhere\"");
      Files.writeString(file, external);
      var newFile = UUID.fromString("abcdef01-2345-4678-89ab-cdef01234567");
      Files.createDirectories(dir.resolve("elements/ab"));
      Files.writeString(dir.resolve(ModelLayout.element(newFile)), "{}");
      var before = DirectoryContents.read(dir);
      var next =
          store
              .snapshot()
              .edit()
              .put(ElementEdits.renamed(store.snapshot().elements().get(ORDER), "Mine"))
              .put(
                  new UmlClass(
                      newFile, SALES, "New", Visibility.PUBLIC, false, "", Extensions.NONE))
              .put(ElementEdits.renamed(store.snapshot().elements().get(LINE_ITEM), "Line"))
              .build();
      var e = assertThrows(ExternalChangeException.class, () -> store.save(next));
      assertEquals(
          List.of(ModelLayout.element(ORDER), ModelLayout.element(newFile)).stream()
              .sorted()
              .toList(),
          e.paths());
      assertTrue(DirectoryContents.changedPaths(before, DirectoryContents.read(dir)).isEmpty());
      assertEquals(external, Files.readString(file));
    }
  }

  @Test
  void invalidSnapshotsAreRejectedBeforeWriting() throws Exception {
    try (var store = ModelStore.open(dir)) {
      var noRoot = store.snapshot().edit().removeElement(MODEL).build();
      assertThrows(IllegalArgumentException.class, () -> store.save(noRoot));
      var orphanView =
          store
              .snapshot()
              .edit()
              .put(
                  SampleModels.node(
                      UUID.randomUUID(), UUID.randomUUID(), ORDER, 0, 0, 10, 10, Style.DEFAULT))
              .build();
      assertThrows(IllegalArgumentException.class, () -> store.save(orphanView));
    }
  }

  @Test
  void newerFormatVersionsOpenReadOnlyWithoutInterpretation() throws Exception {
    var manifest = dir.resolve(ModelLayout.MANIFEST);
    Files.writeString(
        manifest,
        "{\n  \"format\": \"architect-model\",\n  \"formatVersion\": 2,\n  \"modelId\": \"x\",\n  \"newField\": true\n}\n");
    var before = DirectoryContents.read(dir);
    var result = ModelReader.load(dir);
    assertNull(result.snapshot());
    assertFalse(result.writable());
    assertEquals("UNSUPPORTED_FORMAT_VERSION", result.diagnostics().getFirst().code());
    assertThrows(ModelNotWritableException.class, () -> ModelStore.open(dir));
    assertTrue(DirectoryContents.changedPaths(before, DirectoryContents.read(dir)).isEmpty());
  }

  @Test
  void nonCanonicalFilesAreReportedAndCanonicalizedOnRequest() throws Exception {
    var file = dir.resolve(ModelLayout.element(ORDER));
    var canonical = Files.readAllBytes(file);
    Files.writeString(file, new String(canonical, StandardCharsets.UTF_8).replace("\n", "\r\n"));
    var node = dir.resolve(ModelLayout.node(OVERVIEW, ORDER_NODE));
    var nodeBytes = Files.readAllBytes(node);
    Files.writeString(
        node, new String(nodeBytes, StandardCharsets.UTF_8).replace("\"x\": 40", "\"x\": 40.0"));
    var result = ModelReader.load(dir);
    assertTrue(result.writable(), "non-canonical bytes are warnings, not errors");
    assertEquals(
        List.of(ModelLayout.node(OVERVIEW, ORDER_NODE), ModelLayout.element(ORDER)),
        result.nonCanonicalPaths());
    assertTrue(result.diagnostics().getLast().message().contains("line 1"));
    try (var store = ModelStore.open(dir)) {
      var save = store.canonicalize();
      assertEquals(2, save.written().size());
    }
    assertArrayEquals(canonical, Files.readAllBytes(file));
    assertArrayEquals(nodeBytes, Files.readAllBytes(node));
    assertTrue(ModelReader.load(dir).diagnostics().isEmpty());
  }

  @Test
  void storageErrorsAreDiagnosedPerFileAndMakeTheModelReadOnly() throws Exception {
    var order = dir.resolve(ModelLayout.element(ORDER));
    Files.writeString(
        order,
        "{\n<<<<<<< HEAD\n  \"name\": \"A\"\n=======\n  \"name\": \"B\"\n>>>>>>> theirs\n}\n");
    var line = dir.resolve(ModelLayout.element(LINE_ITEM));
    Files.writeString(
        line,
        Files.readString(line)
            .replace("\"kind\": \"Class\"", "\"kind\": \"Class\", \"kind\": \"Class\""));
    var wrongName = dir.resolve("elements/00/00000000-0000-4000-8000-000000000000.json");
    Files.createDirectories(wrongName.getParent());
    Files.copy(dir.resolve(ModelLayout.element(CUSTOMER)), wrongName);
    Files.writeString(dir.resolve("elements/ab.txt"), "x");
    Files.writeString(dir.resolve(ModelLayout.element(PRICED) + ".orig"), "x");
    Files.writeString(dir.resolve("README.md"), "notes");
    var result = ModelReader.load(dir);
    var codes = result.diagnostics().stream().map(d -> d.code() + " " + d.path()).toList();
    assertTrue(
        codes.contains("GIT_CONFLICT_MARKERS " + ModelLayout.element(ORDER)), codes.toString());
    assertTrue(codes.contains("INVALID_JSON " + ModelLayout.element(LINE_ITEM)), codes.toString());
    assertTrue(
        codes.contains("ID_PATH_MISMATCH elements/00/00000000-0000-4000-8000-000000000000.json"));
    assertTrue(codes.contains("UNEXPECTED_FILE elements/ab.txt"));
    assertTrue(codes.contains("UNEXPECTED_FILE " + ModelLayout.element(PRICED) + ".orig"));
    assertTrue(codes.contains("UNEXPECTED_ENTRY README.md"));
    assertEquals(
        dev.architect.model.Severity.WARNING,
        result.diagnostics().stream()
            .filter(d -> d.code().equals("UNEXPECTED_ENTRY"))
            .findFirst()
            .orElseThrow()
            .severity());
    assertFalse(result.writable());
    assertNotNull(result.snapshot(), "readable records remain available for read-only diagnosis");
    assertFalse(result.snapshot().elements().containsKey(ORDER));
    assertThrows(ModelNotWritableException.class, () -> ModelStore.open(dir));
  }

  @Test
  void assetsMustBeNamedByTheirHash() throws Exception {
    Files.createDirectories(dir.resolve("assets"));
    var content = "logo".getBytes(StandardCharsets.UTF_8);
    Files.write(dir.resolve("assets/" + Hashes.sha256(content) + ".png"), content);
    assertTrue(ModelReader.load(dir).writable());
    Files.write(dir.resolve("assets/" + "0".repeat(64) + ".png"), content);
    assertEquals("ASSET_HASH_MISMATCH", ModelReader.load(dir).diagnostics().getFirst().code());
  }

  @Test
  void oversizedRecordsAreRejected() throws Exception {
    var file = dir.resolve(ModelLayout.element(ORDER));
    Files.writeString(file, " ".repeat(ModelLayout.MAX_RECORD_BYTES + 1));
    assertEquals("RECORD_TOO_LARGE", ModelReader.load(dir).diagnostics().getFirst().code());
  }

  @Test
  @DisabledOnOs(OS.WINDOWS)
  void symbolicLinksAreNeverFollowed() throws Exception {
    var outside = temp.resolve("outside.json");
    Files.copy(dir.resolve(ModelLayout.element(ORDER)), outside);
    Files.delete(dir.resolve(ModelLayout.element(ORDER)));
    Files.createSymbolicLink(dir.resolve(ModelLayout.element(ORDER)), outside);
    var codes = ModelReader.load(dir).diagnostics().stream().map(Diagnostic::code).toList();
    assertTrue(codes.contains("SYMLINK_NOT_ALLOWED"), codes.toString());
  }

  @Test
  void dirtyRecordsAreComputedWithoutTouchingDisk() {
    var base = SampleModels.orders();
    var next =
        base.edit()
            .put(ElementEdits.documented(base.elements().get(ORDER), "changed"))
            .removeView(ORDER_NODE)
            .build();
    var changes = DirtyRecords.between(base, next);
    assertEquals(
        Set.of(ModelLayout.element(ORDER), ModelLayout.node(OVERVIEW, ORDER_NODE)),
        changes.keySet());
    assertNull(changes.get(ModelLayout.node(OVERVIEW, ORDER_NODE)));
  }
}
