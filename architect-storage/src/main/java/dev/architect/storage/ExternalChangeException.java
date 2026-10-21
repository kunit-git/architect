package dev.architect.storage;

import java.io.IOException;
import java.util.List;

/** Files a save would replace or create were changed on disk since the model was loaded. */
public final class ExternalChangeException extends IOException {
  private final List<String> paths;

  public ExternalChangeException(List<String> paths) {
    super(
        "Save stopped because files changed on disk. Close, recover any pending journal and reload: "
            + String.join(", ", paths));
    this.paths = List.copyOf(paths);
  }

  public List<String> paths() {
    return paths;
  }
}
