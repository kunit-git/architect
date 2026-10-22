package dev.architect.storage;

import static dev.architect.testkit.SampleModels.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.*;
import dev.architect.testkit.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/** Writing a resolved merge over a conflicted model directory: P6-06. */
class ModelStoreReplaceTest {
  @TempDir Path temp;
  Path dir;

  @BeforeEach
  void setUp() throws Exception {
    dir = temp.resolve("model");
    GoldenFilesTest.writeOrders(dir);
  }

  @Test
  void replacesUnreadableRecordsDeletesExtraRecordsAndKeepsOtherFiles() throws Exception {
    var order = dir.resolve(ModelLayout.element(ORDER));
    Files.writeString(order, "<<<<<<< ours\n{}\n=======\n{}\n>>>>>>> theirs\n");
    var stray = Ids.of("class:Stray");
    var strayFile = dir.resolve(ModelLayout.element(stray));
    Files.createDirectories(strayFile.getParent());
    Files.writeString(strayFile, "{}\n");
    var note = dir.resolve("elements").resolve("notes.txt");
    Files.writeString(note, "keep me\n");
    assertFalse(ModelReader.load(dir).writable());

    var resolved =
        SampleModels.orders()
            .edit()
            .put(ElementEdits.renamed(SampleModels.orders().elements().get(ORDER), "Resolved"))
            .removeDiagram(CUSTOMER_VIEW)
            .build();
    var result = ModelStore.replace(dir, resolved);
    assertEquals(List.of(ModelLayout.element(ORDER)), result.written());
    assertTrue(result.deleted().contains(ModelLayout.element(stray)));
    assertTrue(result.deleted().contains(ModelLayout.diagram(CUSTOMER_VIEW)));
    assertFalse(Files.exists(dir.resolve("diagrams").resolve(CUSTOMER_VIEW.toString())));
    assertEquals("keep me\n", Files.readString(note, StandardCharsets.UTF_8));
    var load = ModelReader.load(dir);
    assertEquals(
        List.of("UNEXPECTED_FILE"), load.diagnostics().stream().map(Diagnostic::code).toList());
    assertEquals("Resolved", load.snapshot().elements().get(ORDER).label());
    assertEquals(
        List.of(), ModelStore.replace(dir, resolved).written(), "an equal model writes nothing");
  }

  @Test
  void refusesAnotherModelAnOpenModelAndAPendingSave() throws Exception {
    assertThrows(
        IllegalArgumentException.class,
        () -> ModelStore.replace(dir, ModelSnapshot.create(Ids.of("other"), "Other")));
    try (var store = ModelStore.open(dir)) {
      assertThrows(
          ModelLockedException.class, () -> ModelStore.replace(dir, SampleModels.orders()));
    }
    var journal = dir.resolve(ModelLayout.LOCAL).resolve("journal").resolve("tx");
    Files.createDirectories(journal);
    assertThrows(
        ModelNotWritableException.class, () -> ModelStore.replace(dir, SampleModels.orders()));
  }
}
