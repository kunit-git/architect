package dev.architect.desktop;

import dev.architect.storage.ModelStore;
import dev.architect.testkit.SampleModels;
import java.nio.file.Path;

final class Fixtures {
  private Fixtures() {}

  /** Writes the sample "Orders" model to {@code dir} and returns it. */
  static Path orders(Path dir) throws Exception {
    try (var store = ModelStore.create(dir, SampleModels.MODEL, "Orders")) {
      store.save(SampleModels.orders());
    }
    return dir;
  }
}
