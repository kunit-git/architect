package dev.architect.storage;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.testkit.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The Orders fixture must serialize to exactly the committed golden bytes on every platform, and
 * the golden files must load back to the same snapshot. Regenerate deliberately with {@code
 * -Darchitect.updateGolden=<absolute path to src/test/resources/golden/orders>} and review the
 * diff.
 */
class GoldenFilesTest {
  static Path golden() throws Exception {
    return Path.of(GoldenFilesTest.class.getResource("/golden/orders/architect-model.json").toURI())
        .getParent();
  }

  static void writeOrders(Path dir) throws Exception {
    try (var store = ModelStore.create(dir, SampleModels.MODEL, "Orders")) {
      store.save(SampleModels.orders());
    }
  }

  @Test
  void writerProducesTheGoldenBytes(@TempDir Path temp) throws Exception {
    var dir = temp.resolve("orders");
    writeOrders(dir);
    var update = System.getProperty("architect.updateGolden");
    if (update != null && !update.isBlank()) {
      var target = Path.of(update);
      if (Files.exists(target)) Journal.deleteTree(target);
      DirectoryContents.copy(dir, target);
      Journal.deleteTree(target.resolve(ModelLayout.LOCAL));
    }
    var actual = DirectoryContents.read(dir);
    var expected = DirectoryContents.read(golden());
    assertEquals(expected.keySet(), actual.keySet());
    for (var path : expected.keySet())
      assertEquals(
          new String(expected.get(path), StandardCharsets.UTF_8),
          new String(actual.get(path), StandardCharsets.UTF_8),
          path);
    assertTrue(DirectoryContents.changedPaths(expected, actual).isEmpty());
  }

  @Test
  void goldenFilesLoadWithoutDiagnosticsToTheFixtureSnapshot() throws Exception {
    var result = ModelReader.load(golden());
    assertEquals(java.util.List.of(), result.diagnostics());
    assertTrue(result.writable());
    var expected = SampleModels.orders();
    assertEquals(expected.manifest(), result.snapshot().manifest());
    assertEquals(expected.elements(), result.snapshot().elements());
    assertEquals(expected.diagrams(), result.snapshot().diagrams());
    assertEquals(expected.nodes(), result.snapshot().nodes());
    assertEquals(expected.edges(), result.snapshot().edges());
  }

  @Test
  void goldenFilesUseLfUtf8WithoutTrailingWhitespace() throws Exception {
    for (var entry : DirectoryContents.read(golden()).entrySet()) {
      var text = new String(entry.getValue(), StandardCharsets.UTF_8);
      assertFalse(text.contains("\r"), entry.getKey());
      assertTrue(text.endsWith("\n") && !text.endsWith("\n\n"), entry.getKey());
      for (var line : text.split("\n")) assertEquals(line.stripTrailing(), line, entry.getKey());
    }
  }
}
