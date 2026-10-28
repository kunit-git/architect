package dev.architect.profiles.model;

import dev.architect.model.generic.ProfileId;
import dev.architect.model.generic.Version;
import dev.architect.profiles.ProfileEnvironment;
import java.util.Objects;
import java.util.UUID;

/**
 * Content of {@code architect-model.json} in format version 2 (ADR 0013 §2): the model ID, which is
 * also the root item's ID, and the one selected root profile pinned by ID, package version and
 * package digest (ADR 0015 §1).
 */
public record Manifest(
    int formatVersion, UUID modelId, ProfileId profile, Version version, String digest) {
  public static final int CURRENT_VERSION = 2;

  public Manifest {
    Objects.requireNonNull(modelId);
    Objects.requireNonNull(profile);
    Objects.requireNonNull(version);
    Objects.requireNonNull(digest);
  }

  /** The manifest of a model selecting the root profile of {@code environment}. */
  public static Manifest of(UUID modelId, ProfileEnvironment environment) {
    var root = environment.lock().rootPackage();
    return new Manifest(CURRENT_VERSION, modelId, root.id(), root.version(), root.digest());
  }

  /** True if {@code environment}'s root package is the one this manifest pins. */
  public boolean selects(ProfileEnvironment environment) {
    var root = environment.lock().rootPackage();
    return root.id().equals(profile)
        && root.version().equals(version)
        && root.digest().equals(digest);
  }
}
