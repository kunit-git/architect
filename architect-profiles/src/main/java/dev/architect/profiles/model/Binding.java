package dev.architect.profiles.model;

import dev.architect.profiles.ProfileEnvironment;
import java.util.Objects;

/**
 * A model's profile binding: its manifest and the compiled environment of the locked packages (ADR
 * 0015). Two bindings are equal when their manifests are equal and their environments have the same
 * digest, which identifies the lock and through it every package byte, so deltas and merges compare
 * bindings by value.
 */
public record Binding(Manifest manifest, ProfileEnvironment environment) {
  public Binding {
    Objects.requireNonNull(manifest);
    Objects.requireNonNull(environment);
    if (!manifest.selects(environment))
      throw new IllegalArgumentException(
          "The manifest selects "
              + manifest.profile()
              + "@"
              + manifest.version()
              + " but the environment's root is "
              + environment.lock().rootPackage().id()
              + "@"
              + environment.lock().rootPackage().version());
  }

  /** The environment digest (ADR 0015 §4). */
  public String digest() {
    return environment.digest();
  }

  @Override
  public boolean equals(Object o) {
    return o instanceof Binding b && manifest.equals(b.manifest) && digest().equals(b.digest());
  }

  @Override
  public int hashCode() {
    return Objects.hash(manifest, digest());
  }

  @Override
  public String toString() {
    return manifest.profile() + "@" + manifest.version() + " " + digest();
  }
}
