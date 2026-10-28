package dev.architect.interchange;

import dev.architect.profiles.ProfileEnvironment;
import java.util.*;

/**
 * The standard-file adapters this Architect installs. The composition root (the CLI) installs them
 * once at start-up, as it installs the profile runtime, so the desktop, headless commands and MCP
 * offer the same formats. Generic modules never name an adapter implementation.
 */
public final class Formats {
  private static volatile List<ModelFormat> installed = List.of();

  private Formats() {}

  public static void install(List<? extends ModelFormat> formats) {
    installed = List.copyOf(formats);
  }

  public static List<ModelFormat> installed() {
    return installed;
  }

  /** The installed formats for models of this profile, in installation order. */
  public static List<ModelFormat> forModel(ProfileEnvironment environment) {
    return installed.stream().filter(f -> f.supports(environment)).toList();
  }

  /** The installed format with this ID that supports the profile. */
  public static Optional<ModelFormat> find(String id, ProfileEnvironment environment) {
    return forModel(environment).stream().filter(f -> f.id().equals(id)).findFirst();
  }
}
