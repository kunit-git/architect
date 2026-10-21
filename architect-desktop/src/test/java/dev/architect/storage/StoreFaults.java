package dev.architect.storage;

import dev.architect.model.ModelSnapshot;
import java.io.IOException;

/**
 * Test access to the store's fault-injection checkpoints (see {@code JournalTest}). A copy of the
 * architect-commands test helper: the hook is package-private and test sources are not shared.
 */
public final class StoreFaults {
  private StoreFaults() {}

  /** Thrown at a checkpoint; not an IOException, so the store treats it like a crash. */
  public static final class SimulatedCrash extends RuntimeException {}

  /** Saves, simulating a crash right after checkpoint {@code step} (for example "committed"). */
  public static SaveResult saveCrashingAfter(ModelStore store, ModelSnapshot next, String step)
      throws IOException {
    return store.save(
        next,
        current -> {
          if (current.equals(step)) throw new SimulatedCrash();
        });
  }
}
