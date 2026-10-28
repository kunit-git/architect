package dev.architect.storage;

import static dev.architect.testkit.ServicesModel.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.Diagnostic;
import dev.architect.model.Extensions;
import dev.architect.model.generic.Value.Text;
import dev.architect.model.json.JsonValue;
import dev.architect.model.json.JsonValue.*;
import dev.architect.profiles.Capabilities;
import dev.architect.testkit.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Review findings of the format-1 store that hold for format 2 too (ported from {@code
 * ReviewRegressionTest}): saves refuse records the reader would refuse before writing, duplicate
 * view IDs block writing and name both files, and a closed store cannot write after another one
 * took the lock.
 */
class GenericStoreRegressionTest {
  @TempDir Path temp;

  Path model() throws Exception {
    try (var store = GenericStore.create(temp.resolve("model"), ServicesModel.build())) {
      return store.root();
    }
  }

  @Test
  void savesRefuseRecordsTheReaderWouldRefuseBeforeWriting() throws Exception {
    var dir = model();
    var before = DirectoryContents.read(dir);
    JsonValue nested = JsonNull.INSTANCE;
    for (int i = 0; i < 65; i++) nested = new JsonArray(List.of(nested));
    try (var store = GenericStore.open(dir, Capabilities.none())) {
      var original = store.snapshot();
      var billing = original.item(BILLING).orElseThrow();
      var invalid =
          List.of(
              billing.withExtensions(Extensions.of(Map.of("test:deep", nested))),
              billing.with("name", new Text("x".repeat(ModelLayout.MAX_RECORD_BYTES))));
      for (var item : invalid) {
        assertThrows(IOException.class, () -> store.save(original.edit().put(item).build()));
        assertTrue(DirectoryContents.changedPaths(before, DirectoryContents.read(dir)).isEmpty());
        assertFalse(Journal.pending(dir));
        assertEquals(original, store.snapshot());
        assertTrue(store.save(original).written().isEmpty(), "the store stays usable");
      }
    }
  }

  @Test
  void replacementRefusesUnreadableRecordsWithoutChangingTheModel() throws Exception {
    var dir = model();
    var before = DirectoryContents.read(dir);
    var original = GenericReader.load(dir, Capabilities.none()).snapshot();
    var billing = original.item(BILLING).orElseThrow();
    JsonValue nested = JsonNull.INSTANCE;
    for (int i = 0; i < 65; i++) nested = new JsonArray(List.of(nested));
    for (var item :
        List.of(
            billing.withExtensions(Extensions.of(Map.of("test:deep", nested))),
            billing.with("name", new Text("x".repeat(ModelLayout.MAX_RECORD_BYTES))))) {
      var replacement = original.edit().put(item).build();
      assertThrows(
          IOException.class, () -> GenericStore.replace(dir, replacement, Capabilities.none()));
      assertTrue(DirectoryContents.changedPaths(before, DirectoryContents.read(dir)).isEmpty());
      assertFalse(Journal.pending(dir));
      var load = GenericReader.load(dir, Capabilities.none());
      assertTrue(load.writable(), load.diagnostics().toString());
      assertEquals(original.itemMap(), load.snapshot().itemMap());
    }
  }

  @Test
  void duplicateViewIdsAcrossDiagramsReportBothPathsAndBlockWriting() throws Exception {
    var dir = model();
    var other = UUID.fromString("abcdef01-2345-4678-89ab-cdef01234567");
    var source = ModelLayout.node(MAP, BILLING_NODE);
    var dest = source.replace(MAP.toString(), other.toString());
    Files.createDirectories(dir.resolve(dest).getParent());
    Files.copy(dir.resolve(ModelLayout.diagram(MAP)), dir.resolve(ModelLayout.diagram(other)));
    Files.writeString(
        dir.resolve(ModelLayout.diagram(other)),
        Files.readString(dir.resolve(ModelLayout.diagram(other)))
            .replace(MAP.toString(), other.toString()));
    Files.copy(dir.resolve(source), dir.resolve(dest));
    var loaded = GenericReader.load(dir, Capabilities.none());
    assertFalse(loaded.writable());
    var duplicates =
        loaded.diagnostics().stream().filter(d -> d.code().equals("DUPLICATE_ID")).toList();
    assertEquals(
        Set.of(source, dest), new HashSet<>(duplicates.stream().map(Diagnostic::path).toList()));
    assertTrue(
        duplicates.stream()
            .allMatch(d -> d.message().contains(source) && d.message().contains(dest)));
    assertThrows(
        ModelNotWritableException.class, () -> GenericStore.open(dir, Capabilities.none()));
  }

  @Test
  void closedStoreCannotWriteAfterAnotherStoreAcquiresTheLock() throws Exception {
    var dir = model();
    var first = GenericStore.open(dir, Capabilities.none());
    var original = first.snapshot();
    first.close();
    try (var second = GenericStore.open(dir, Capabilities.none())) {
      var before = DirectoryContents.read(dir);
      assertThrows(IllegalStateException.class, () -> first.save(original));
      var renamed =
          original
              .edit()
              .put(original.item(BILLING).orElseThrow().with("name", new Text("Changed")))
              .build();
      assertThrows(IllegalStateException.class, () -> first.save(renamed));
      assertThrows(IllegalStateException.class, first::canonicalize);
      first.close();
      assertTrue(second.save(second.snapshot()).written().isEmpty());
      assertTrue(DirectoryContents.changedPaths(before, DirectoryContents.read(dir)).isEmpty());
    }
  }
}
