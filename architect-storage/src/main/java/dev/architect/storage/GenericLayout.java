package dev.architect.storage;

import java.util.regex.Pattern;

/**
 * Model-relative paths of format version 2 (docs/format-v2.md) beyond those shared with version 1
 * ({@link ModelLayout}): the profile lock and the immutable package copies, one directory per
 * package named by the hexadecimal part of its digest.
 */
public final class GenericLayout {
  public static final String PROFILES = "profiles";
  public static final String LOCK = PROFILES + "/lock.json";
  public static final String PACKAGES = PROFILES + "/packages";

  private static final String SEGMENT = "[A-Za-z0-9_-][A-Za-z0-9._-]{0,63}";
  static final Pattern PACKAGE_FILE =
      Pattern.compile(
          Pattern.quote(PACKAGES) + "/([0-9a-f]{64})/((?:" + SEGMENT + "/){0,7}" + SEGMENT + ")");

  private GenericLayout() {}

  /** The directory of the package with digest {@code sha256:<hex>}. */
  public static String packageDir(String digest) {
    if (!digest.matches("sha256:[0-9a-f]{64}"))
      throw new IllegalArgumentException("Not a package digest: " + digest);
    return PACKAGES + "/" + digest.substring("sha256:".length());
  }

  public static String packageFile(String digest, String path) {
    return packageDir(digest) + "/" + path;
  }

  /** True for the lock and for files inside a package directory. */
  static boolean isProfilePath(String path) {
    return path.equals(LOCK)
        || (PACKAGE_FILE.matcher(path).matches()
            && !path.contains("/./")
            && !path.contains("/../")
            && !path.endsWith("/.")
            && !path.endsWith("/.."));
  }
}
