package dev.architect.storage;

import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.regex.Pattern;

/** What every model directory shares: its format name, support files and byte checks. */
public final class ModelFiles {
  /** The manifest's {@code format}. */
  public static final String FORMAT = "architect-model";

  /** The code of a file whose bytes differ from its record's canonical encoding (a warning). */
  public static final String NON_CANONICAL = "NON_CANONICAL";

  static final String GITATTRIBUTES = "*.json text eol=lf\n*.zip binary\n";

  /**
   * Files operating systems create in folders a person browses (Finder, Explorer); never part of a
   * model, ignored by Git and by the reader.
   */
  public static final Set<String> OS_METADATA =
      Set.of(
          ".DS_Store", ".AppleDouble", ".Spotlight-V100", ".Trashes", "Thumbs.db", "desktop.ini");

  static final String GITIGNORE =
      ModelLayout.LOCAL
          + "/\n"
          + "\n"
          + "# Operating system files\n"
          + ".DS_Store\n"
          + ".AppleDouble\n"
          + "._*\n"
          + ".Spotlight-V100\n"
          + ".Trashes\n"
          + "Thumbs.db\n"
          + "desktop.ini\n";

  private ModelFiles() {}

  /**
   * Whether a file name is operating system metadata ({@link #OS_METADATA} or a {@code ._} file).
   */
  public static boolean isOsMetadata(String name) {
    return OS_METADATA.contains(name) || name.startsWith("._");
  }

  /** Where two encodings first differ, for a person. */
  static String firstDifference(byte[] actual, byte[] canonical) {
    var a = new String(actual, StandardCharsets.UTF_8).split("\n", -1);
    var c = new String(canonical, StandardCharsets.UTF_8).split("\n", -1);
    for (int i = 0; i < Math.min(a.length, c.length); i++)
      if (!a[i].equals(c[i]))
        return "line " + (i + 1) + " should be " + truncate(c[i]) + " but is " + truncate(a[i]);
    return a.length < c.length ? "missing final newline" : "unexpected trailing content";
  }

  private static String truncate(String line) {
    var escaped = line.replace("\r", "\\r").replace("\t", "\\t");
    return "'" + (escaped.length() > 80 ? escaped.substring(0, 77) + "..." : escaped) + "'";
  }

  /** True when a file holds Git conflict markers. */
  static boolean hasConflictMarkers(byte[] bytes) {
    var text = new String(bytes, StandardCharsets.UTF_8);
    return Pattern.compile("(?m)^(<{7}|={7}|>{7})( |$)").matcher(text).find();
  }
}
