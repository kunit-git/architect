package dev.architect.storage;

import static dev.architect.testkit.SampleModels.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.*;
import dev.architect.model.json.JsonValue;
import dev.architect.model.json.JsonValue.*;
import dev.architect.testkit.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

class ReviewRegressionTest {
  @TempDir Path temp;

  @Test
  void invalidInitialNameDoesNotCreateAnyFiles() {
    var dir = temp.resolve("invalid");
    assertThrows(IOException.class, () -> ModelStore.create(dir, MODEL, " "));
    assertFalse(Files.exists(dir));
  }

  @Test
  void savesValidateSchemaDepthAndEncodedSizeBeforeWriting() throws Exception {
    var dir = temp.resolve("model");
    GoldenFilesTest.writeOrders(dir);
    var before = DirectoryContents.read(dir);
    JsonValue nested = JsonNull.INSTANCE;
    for (int i = 0; i < 65; i++) nested = new JsonArray(List.of(nested));
    var invalid =
        List.of(
            new UmlModel(MODEL, " ", "", Extensions.NONE),
            new UmlModel(MODEL, "Orders", "bad\rtext", Extensions.NONE),
            new UmlModel(MODEL, "Orders", "", Extensions.of(Map.of("test:deep", nested))),
            new UmlModel(
                MODEL, "Orders", "x".repeat(ModelLayout.MAX_RECORD_BYTES), Extensions.NONE));
    try (var store = ModelStore.open(dir)) {
      var original = store.snapshot();
      for (var root : invalid) {
        assertThrows(IOException.class, () -> store.save(original.edit().put(root).build()));
        assertTrue(DirectoryContents.changedPaths(before, DirectoryContents.read(dir)).isEmpty());
        assertFalse(Journal.pending(dir));
        assertEquals(original, store.snapshot());
        assertTrue(store.save(original).isEmpty(), "Preflight rejection leaves store usable");
      }
    }
  }

  @Test
  void canonicalizationCannotExpandARecordPastTheReadLimit() throws Exception {
    var dir = temp.resolve("model");
    GoldenFilesTest.writeOrders(dir);
    var file = dir.resolve(ModelLayout.element(MODEL));
    var compact =
        "{\"id\":\""
            + MODEL
            + "\",\"kind\":\"Model\",\"name\":\"Orders\","
            + "\"documentation\":\"\",\"extensions\":{\"test:array\":["
            + "0,".repeat(119999)
            + "0]}}";
    Files.writeString(file, compact);
    assertTrue(ModelReader.load(dir).writable());
    var before = DirectoryContents.read(dir);
    try (var store = ModelStore.open(dir)) {
      assertThrows(IOException.class, store::canonicalize);
    }
    assertTrue(DirectoryContents.changedPaths(before, DirectoryContents.read(dir)).isEmpty());
    assertTrue(ModelReader.load(dir).writable());
  }

  @Test
  void duplicateViewIdsAcrossDiagramsReportBothPathsAndBlockWriting() throws Exception {
    for (var kind : List.of("nodes", "edges")) {
      var dir = temp.resolve(kind);
      GoldenFilesTest.writeOrders(dir);
      var source =
          kind.equals("nodes")
              ? ModelLayout.node(OVERVIEW, ORDER_NODE)
              : ModelLayout.edge(
                  OVERVIEW,
                  SampleModels.orders().edges().values().stream()
                      .filter(e -> e.diagramId().equals(OVERVIEW))
                      .findFirst()
                      .orElseThrow()
                      .id());
      var dest = source.replace(OVERVIEW.toString(), CUSTOMER_VIEW.toString());
      Files.createDirectories(dir.resolve(dest).getParent());
      Files.copy(dir.resolve(source), dir.resolve(dest));
      var loaded = ModelReader.load(dir);
      assertFalse(loaded.writable());
      var duplicates =
          loaded.diagnostics().stream().filter(d -> d.code().equals("DUPLICATE_ID")).toList();
      assertEquals(
          Set.of(source, dest), new HashSet<>(duplicates.stream().map(Diagnostic::path).toList()));
      assertTrue(
          duplicates.stream()
              .allMatch(d -> d.message().contains(source) && d.message().contains(dest)));
      assertThrows(ModelNotWritableException.class, () -> ModelStore.open(dir));
      assertEquals(loaded.diagnostics(), ModelReader.load(dir).diagnostics());
    }
  }

  @Test
  void crossKindIdCollisionsRemainReadableForSemanticRepair() throws Exception {
    var dir = temp.resolve("model");
    GoldenFilesTest.writeOrders(dir);
    try (var store = ModelStore.open(dir)) {
      var m = store.snapshot();
      var edge = m.edges().values().iterator().next();
      var duplicate =
          new DiagramEdge(
              ORDER_NODE,
              edge.diagramId(),
              edge.elementId(),
              edge.sourceId(),
              edge.targetId(),
              edge.points(),
              edge.style(),
              edge.extensions());
      store.save(m.edit().put(duplicate).build());
    }
    var loaded = ModelReader.load(dir);
    assertTrue(loaded.writable(), loaded.diagnostics().toString());
    assertTrue(loaded.snapshot().nodes().containsKey(ORDER_NODE));
    assertTrue(loaded.snapshot().edges().containsKey(ORDER_NODE));
  }

  @Test
  void closedStoreCannotWriteAfterAnotherStoreAcquiresTheLock() throws Exception {
    var dir = temp.resolve("model");
    GoldenFilesTest.writeOrders(dir);
    var first = ModelStore.open(dir);
    var original = first.snapshot();
    first.close();
    try (var second = ModelStore.open(dir)) {
      var before = DirectoryContents.read(dir);
      assertThrows(IllegalStateException.class, () -> first.save(original));
      assertThrows(
          IllegalStateException.class,
          () ->
              first.save(
                  original
                      .edit()
                      .put(ElementEdits.renamed(original.elements().get(ORDER), "Changed"))
                      .build()));
      assertThrows(IllegalStateException.class, first::canonicalize);
      first.close();
      assertTrue(second.save(second.snapshot()).isEmpty());
      assertTrue(DirectoryContents.changedPaths(before, DirectoryContents.read(dir)).isEmpty());
    }
  }
}
