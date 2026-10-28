package dev.architect.git;

import dev.architect.git.RecordFields.Path;
import dev.architect.model.json.JsonSyntaxException;
import dev.architect.model.json.JsonValue;
import dev.architect.model.json.StrictJson;
import dev.architect.storage.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * A Git merge driver for one model record file: merges the record field by field instead of line by
 * line, so changes to different fields of one element (for example a rename and a visibility
 * change, which are adjacent lines) merge cleanly into canonical bytes. When the same field changed
 * differently, or a side is not a readable record, the result has Git conflict markers around the
 * whole record and the merge fails, so the model stays read-only until the conflict is resolved:
 * the driver never picks a winner. Deletions and additions of files are decided by Git itself.
 */
public final class RecordMergeDriver {
  private RecordMergeDriver() {}

  /**
   * @param bytes the merged file content
   * @param clean false when the content carries conflict markers
   * @param conflicts the conflicting field paths, or a reason the record could not be merged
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
    if (modelPath != null && GenericMergeDriver.handles(modelPath, base, ours, theirs))
      return GenericMergeDriver.merge(modelPath, base, ours, theirs, markerSize);
    try {
      var ref = refOf(path);
      if (ref == null)
        return conflict(base, ours, theirs, markerSize, List.of("not a model record"));
      var b = base.length == 0 ? null : decode(ref, base);
      var o = decode(ref, ours);
      var t = decode(ref, theirs);
      var fb = RecordFields.of(b);
      var fo = RecordFields.of(o);
      var ft = RecordFields.of(t);
      var paths = new LinkedHashSet<Path>(fo.keySet());
      paths.addAll(ft.keySet());
      paths.addAll(fb.keySet());
      var merged = new LinkedHashMap<Path, JsonValue>();
      var conflicts = new ArrayList<String>();
      for (var p : paths) {
        var x = fb.get(p);
        var y = fo.get(p);
        var z = ft.get(p);
        JsonValue v;
        if (Objects.equals(y, z) || Objects.equals(z, x)) v = y;
        else if (Objects.equals(y, x)) v = z;
        else {
          conflicts.add(p.toString());
          continue;
        }
        if (v != null) merged.put(p, v);
      }
      if (!conflicts.isEmpty()) return conflict(base, ours, theirs, markerSize, conflicts);
      var record = RecordFields.decode(ref, merged);
      return new Result(StrictJson.write(RecordFields.encode(record)), true, List.of());
    } catch (FormatException | JsonSyntaxException | IllegalArgumentException e) {
      return conflict(base, ours, theirs, markerSize, List.of(e.getMessage()));
    }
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

  /** The record a repository path names, using its model-relative part. */
  static RecordRef refOf(String path) {
    if (path.equals(ModelLayout.MANIFEST) || path.endsWith("/" + ModelLayout.MANIFEST))
      return RecordRef.manifest(new UUID(0, 0));
    int at;
    if (path.startsWith(ModelLayout.ELEMENTS + "/") || path.startsWith(ModelLayout.DIAGRAMS + "/"))
      at = 0;
    else
      at =
          Math.max(
                  path.lastIndexOf("/" + ModelLayout.ELEMENTS + "/"),
                  path.lastIndexOf("/" + ModelLayout.DIAGRAMS + "/"))
              + 1;
    if (at == 0
        && !path.startsWith(ModelLayout.ELEMENTS + "/")
        && !path.startsWith(ModelLayout.DIAGRAMS + "/")) return null;
    return RecordRef.ofPath(path.substring(at), null).orElse(null);
  }

  private static Object decode(RecordRef ref, byte[] bytes)
      throws FormatException, JsonSyntaxException {
    var json = StrictJson.parse(bytes);
    var record =
        switch (ref.type()) {
          case MANIFEST -> RecordCodec.decodeManifest(json);
          case ELEMENT -> RecordCodec.decodeElement(json);
          case DIAGRAM -> RecordCodec.decodeDiagram(json);
          case NODE -> RecordCodec.decodeNode(json, ref.diagramId());
          case EDGE -> RecordCodec.decodeEdge(json, ref.diagramId());
        };
    var id = RecordRef.of(record).id();
    if (ref.type() != RecordRef.Type.MANIFEST && !id.equals(ref.id()))
      throw new FormatException("ID_MISMATCH", "Record ID " + id + " does not match its path");
    return record;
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
