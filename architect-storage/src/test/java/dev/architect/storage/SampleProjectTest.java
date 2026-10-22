package dev.architect.storage;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.testkit.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The sample project shipped with the release ({@code samples/shop}) must be exactly what the
 * writer produces for {@link ShopModel}, so it always opens cleanly with the current format. It
 * also covers the Usage and Connector records byte for byte. Regenerate deliberately with {@code
 * -Darchitect.updateSample=<absolute path to samples/shop>} and review the diff.
 */
class SampleProjectTest {
  static Path sample() {
    return Path.of("..", "samples", "shop").toAbsolutePath().normalize();
  }

  @Test
  void writerProducesTheCommittedSampleProject(@TempDir Path temp) throws Exception {
    var dir = temp.resolve("shop");
    try (var store = ModelStore.create(dir, ShopModel.MODEL, "Shop")) {
      store.save(ShopModel.snapshot());
    }
    var update = System.getProperty("architect.updateSample");
    if (update != null && !update.isBlank()) {
      var target = Path.of(update);
      if (Files.exists(target)) Journal.deleteTree(target);
      DirectoryContents.copy(dir, target);
      Journal.deleteTree(target.resolve(ModelLayout.LOCAL));
    }
    var actual = DirectoryContents.read(dir);
    actual.keySet().removeIf(p -> p.startsWith(ModelLayout.LOCAL));
    var expected = DirectoryContents.read(sample());
    assertEquals(expected.keySet(), actual.keySet());
    for (var path : expected.keySet())
      assertEquals(
          new String(expected.get(path), StandardCharsets.UTF_8),
          new String(actual.get(path), StandardCharsets.UTF_8),
          path);
  }

  @Test
  void theSampleProjectLoadsWithoutDiagnosticsToTheFixture() {
    var result = ModelReader.load(sample());
    assertEquals(java.util.List.of(), result.diagnostics());
    var expected = ShopModel.snapshot();
    assertEquals(expected.elements(), result.snapshot().elements());
    assertEquals(expected.diagrams(), result.snapshot().diagrams());
    assertEquals(expected.nodes(), result.snapshot().nodes());
    assertEquals(expected.edges(), result.snapshot().edges());
  }
}
