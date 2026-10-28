package dev.architect.git;

import dev.architect.storage.*;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * A Git merge driver for one format-2 model record file: merges the record value by value instead
 * of line by line (see {@link GenericMergeDriver}), so changes to different values of one item
 * merge cleanly into canonical bytes. When the same value changed differently, or a side is not a
 * readable format-2 record (format-1 records included, which are no longer supported), the result
 * has Git conflict markers around the whole record and the merge fails, so the model stays
 * read-only until the conflict is resolved: the driver never picks a winner. Deletions and
 * additions of files are decided by Git itself.
 */
public final class RecordMergeDriver {
  private RecordMergeDriver() {}

  /**
   * @param bytes the merged file content
   * @param clean false when the content carries conflict markers
   * @param conflicts the conflicting value paths, or a reason the record could not be merged
   */
  public record Result(byte[] bytes, boolean clean, List<String> conflicts) {}

  /**
   * Merges one record file.
   *
   * @param path the file's repository path (Git's {@code %P}); its model-relative part decides the
   *     record type
   * @param base the common ancestor's bytes, empty if the file was added on both sides
   */
  public static Result merge(String path, byte[] base, byte[] ours, byte[] theirs, int markerSize) {
    var modelPath = modelPath(path);
    if (modelPath == null)
      return conflict(base, ours, theirs, markerSize, List.of("not a model record"));
    if (!GenericMergeDriver.handles(modelPath, base, ours, theirs))
      return conflict(base, ours, theirs, markerSize, List.of("not a format-2 model record"));
    return GenericMergeDriver.merge(modelPath, base, ours, theirs, markerSize);
  }

  /**
   * The model-relative part of a repository path (the part from the manifest, {@code profiles/},
   * {@code elements/} or {@code diagrams/} on), or null.
   */
  static String modelPath(String path) {
    if (path.equals(ModelLayout.MANIFEST) || path.endsWith("/" + ModelLayout.MANIFEST))
      return ModelLayout.MANIFEST;
    if (path.equals(GenericLayout.LOCK) || path.endsWith("/" + GenericLayout.LOCK))
      return GenericLayout.LOCK;
    for (var dir : List.of(ModelLayout.ELEMENTS, ModelLayout.DIAGRAMS)) {
      if (path.startsWith(dir + "/")) return path;
      int at = path.lastIndexOf("/" + dir + "/");
      if (at >= 0) return path.substring(at + 1);
    }
    return null;
  }

  /** The whole record of both sides between diff3-style markers, with the base in between. */
  static Result conflict(
      byte[] base, byte[] ours, byte[] theirs, int markerSize, List<String> conflicts) {
    var out = new StringBuilder();
    out.append("<".repeat(markerSize)).append(" ours\n").append(text(ours));
    out.append("|".repeat(markerSize)).append(" base\n").append(text(base));
    out.append("=".repeat(markerSize)).append('\n').append(text(theirs));
    out.append(">".repeat(markerSize)).append(" theirs\n");
    return new Result(out.toString().getBytes(StandardCharsets.UTF_8), false, conflicts);
  }

  private static String text(byte[] bytes) {
    var s = new String(bytes, StandardCharsets.UTF_8);
    return s.isEmpty() || s.endsWith("\n") ? s : s + "\n";
  }
}
