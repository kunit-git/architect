package dev.architect.git;

import dev.architect.model.json.JsonSyntaxException;
import dev.architect.model.json.JsonValue;
import dev.architect.model.json.JsonValue.*;
import dev.architect.model.json.StrictJson;
import dev.architect.storage.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * The Git merge driver for one format-2 record file. It needs no profile: records merge with {@link
 * JsonMerge}, so disjoint property changes and independent edits of different structured members
 * combine, and the result is written in canonical form. The profile lock is one value: when both
 * sides changed it differently the file conflicts, as do competing changes to one value; the driver
 * never picks a winner. Opening the merged model validates it under its profile (a clean file merge
 * is not evidence of a valid model).
 */
final class GenericMergeDriver {
  private static final List<String> ITEM_FIELDS =
      List.of("id", "ownerId", "order", "stereotype", "ownerRole", "properties", "extensions");

  private GenericMergeDriver() {}

  /** True when {@code path} is a format-2 record: the lock, or a record whose JSON says so. */
  static boolean handles(String modelPath, byte[]... sides) {
    if (modelPath.equals(GenericLayout.LOCK)) return true;
    for (var bytes : sides) {
      if (bytes.length == 0) continue;
      try {
        if (!(StrictJson.parse(bytes) instanceof JsonObject o)) continue;
        var m = o.members();
        if (m.containsKey("stereotype") || m.containsKey("itemId")) return true;
        // A format-2 diagram type is qualified by its profile; a format-1 type is a bare word.
        if (m.get("type") instanceof JsonString type && type.value().contains(":")) return true;
        if (m.get("formatVersion") instanceof JsonNumber n && !n.lexeme().equals("1")) return true;
      } catch (JsonSyntaxException e) {
        // Not decidable from this side.
      }
    }
    return false;
  }

  static RecordMergeDriver.Result merge(
      String modelPath, byte[] base, byte[] ours, byte[] theirs, int markerSize) {
    try {
      var b = base.length == 0 ? null : StrictJson.parse(base);
      var o = StrictJson.parse(ours);
      var t = StrictJson.parse(theirs);
      if (modelPath.equals(GenericLayout.LOCK)) {
        if (Objects.equals(o, t) || Objects.equals(t, b)) return clean(o);
        if (Objects.equals(o, b)) return clean(t);
        return RecordMergeDriver.conflict(
            base, ours, theirs, markerSize, List.of("both sides changed the profile lock"));
      }
      var clashes = new ArrayList<JsonMerge.Clash>();
      var merged = JsonMerge.merge(b, o, t, "", clashes);
      if (!clashes.isEmpty())
        return RecordMergeDriver.conflict(
            base, ours, theirs, markerSize, clashes.stream().map(JsonMerge.Clash::path).toList());
      if (merged == null)
        return RecordMergeDriver.conflict(base, ours, theirs, markerSize, List.of("deleted"));
      return clean(canonical(modelPath, merged));
    } catch (JsonSyntaxException
        | FormatException
        | IllegalArgumentException
        | ClassCastException e) {
      return RecordMergeDriver.conflict(
          base, ours, theirs, markerSize, List.of(String.valueOf(e.getMessage())));
    }
  }

  /**
   * The canonical form of a merged record without its profile: fixed field orders for manifests,
   * diagrams and views (through the codec), and for items the fixed core fields with every nested
   * object sorted by code point, as {@link dev.architect.profiles.ValueCodec} writes them.
   */
  static JsonValue canonical(String modelPath, JsonValue merged) throws FormatException {
    if (modelPath.equals(ModelLayout.MANIFEST))
      return GenericCodec.encode(GenericCodec.decodeManifest(merged));
    if (modelPath.endsWith("/" + ModelLayout.DIAGRAM_FILE))
      return GenericCodec.encode(GenericCodec.decodeDiagram(merged));
    var view =
        java.util.regex.Pattern.compile("diagrams/([0-9a-f-]{36})/(nodes|edges)/.*")
            .matcher(modelPath);
    if (view.matches()) {
      var diagram = UUID.fromString(view.group(1));
      return view.group(2).equals("nodes")
          ? GenericCodec.encode(GenericCodec.decodeNode(merged, diagram))
          : GenericCodec.encode(GenericCodec.decodeEdge(merged, diagram));
    }
    if (!(merged instanceof JsonObject o))
      throw new FormatException("INVALID_VALUE", "An item is a JSON object");
    var out = new LinkedHashMap<String, JsonValue>();
    for (var key : ITEM_FIELDS)
      if (o.members().containsKey(key)) out.put(key, JsonValue.sorted(o.members().get(key)));
    for (var key : o.members().keySet())
      if (!ITEM_FIELDS.contains(key))
        throw new FormatException("UNKNOWN_FIELD", "Item field " + key);
    return new JsonObject(out);
  }

  private static RecordMergeDriver.Result clean(JsonValue value) {
    return new RecordMergeDriver.Result(StrictJson.write(value), true, List.of());
  }

  static String text(byte[] bytes) {
    return new String(bytes, StandardCharsets.UTF_8);
  }
}
