package dev.architect.model.generic;

import java.util.regex.Pattern;

/**
 * A profile package version, {@code MAJOR.MINOR.PATCH}. Dependencies name exact versions, and a
 * model resolves one version per profile namespace (PLAN_PROFILE.md §6.2), so versions are compared
 * only for display order, never to pick the newest.
 */
public record Version(int major, int minor, int patch) implements Comparable<Version> {
  private static final Pattern SYNTAX =
      Pattern.compile("(0|[1-9]\\d{0,8})(\\.(0|[1-9]\\d{0,8})){2}");

  public Version {
    if (major < 0 || minor < 0 || patch < 0)
      throw new IllegalArgumentException("Negative version component");
  }

  public static Version parse(String text) {
    if (!SYNTAX.matcher(text).matches())
      throw new IllegalArgumentException(
          "Invalid version " + text + "; expected MAJOR.MINOR.PATCH");
    var parts = text.split("\\.");
    return new Version(
        Integer.parseInt(parts[0]), Integer.parseInt(parts[1]), Integer.parseInt(parts[2]));
  }

  @Override
  public int compareTo(Version other) {
    int c = Integer.compare(major, other.major);
    if (c == 0) c = Integer.compare(minor, other.minor);
    return c != 0 ? c : Integer.compare(patch, other.patch);
  }

  @Override
  public String toString() {
    return major + "." + minor + "." + patch;
  }
}
