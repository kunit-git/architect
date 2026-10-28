package dev.architect.storage;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.testkit.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The format-2 sample ({@code samples/services-landscape}) must be exactly what the writer produces
 * for {@link ServicesModel}, with the services profile pinned inside it, so it opens offline
 * without the profile's source folder. Regenerate deliberately with {@code
 * -Darchitect.updateServicesSample=<absolute path to samples/services-landscape>} and review the
 * diff.
 */
class ServicesSampleTest {
  static Path sample() {
    return Path.of("..", "samples", "services-landscape").toAbsolutePath().normalize();
  }

  @Test
  void writerProducesTheCommittedSample(@TempDir Path temp) throws Exception {
    var dir = temp.resolve("services-landscape");
    try (var store = GenericStore.create(dir, ServicesModel.build())) {}
    var update = System.getProperty("architect.updateServicesSample");
    if (update != null && !update.isBlank()) {
      var target = Path.of(update);
      if (Files.exists(target)) Journal.deleteTree(target);
      DirectoryContents.copy(dir, target);
      Journal.deleteTree(target.resolve(ModelLayout.LOCAL));
    }
    var actual = DirectoryContents.read(dir);
    var expected = DirectoryContents.read(sample());
    assertEquals(expected.keySet(), actual.keySet());
    for (var path : expected.keySet())
      assertEquals(
          new String(expected.get(path), StandardCharsets.UTF_8),
          new String(actual.get(path), StandardCharsets.UTF_8),
          path);
  }

  @Test
  void theSampleLoadsOfflineWithoutDiagnostics() {
    var load = GenericReader.load(sample());
    assertEquals(List.of(), load.diagnostics());
    assertEquals(ServicesModel.build().binding(), load.snapshot().binding());
    assertEquals(ServicesModel.build().itemMap(), load.snapshot().itemMap());
  }
}
