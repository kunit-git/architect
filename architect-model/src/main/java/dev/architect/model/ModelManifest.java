package dev.architect.model;

import java.util.Objects;
import java.util.UUID;

/** Manifest content: format version and the model ID, which is also the root element ID. */
public record ModelManifest(int formatVersion, UUID modelId) {
  public static final int CURRENT_VERSION = 1;

  public ModelManifest {
    Objects.requireNonNull(modelId);
  }

  public static ModelManifest current(UUID modelId) {
    return new ModelManifest(CURRENT_VERSION, modelId);
  }
}
