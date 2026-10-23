package dev.architect.git;

import dev.architect.model.*;
import dev.architect.model.json.JsonValue;
import dev.architect.model.json.JsonValue.*;
import dev.architect.storage.*;
import java.util.*;

/**
 * The persisted fields of a record as a flat, ordered map from field path to JSON value, the unit
 * of semantic comparison and merging. Paths are the persisted field names; nested objects (style,
 * extensions and the objects inside extension values) are flattened into dotted paths, and the two
 * association ends into {@code ends[0].name} and so on. Other arrays, such as bend points, are one
 * value. An empty object is kept as a value of its own so that it survives a round trip. The record
 * ID is identity, not a field.
 */
final class RecordFields {
  private RecordFields() {}

  /** A field path: the member names from the record object down to the value. */
  record Path(List<String> segments) implements Comparable<Path> {
    Path {
      segments = List.copyOf(segments);
    }

    Path child(String name) {
      var next = new ArrayList<>(segments);
      next.add(name);
      return new Path(next);
    }

    String first() {
      return segments.getFirst();
    }

    /** Display form: {@code name}, {@code ends[0].multiplicity}, {@code extensions["a:b"].c}. */
    @Override
    public String toString() {
      var out = new StringBuilder();
      for (int i = 0; i < segments.size(); i++) {
        var s = segments.get(i);
        if (s.matches("\\[\\d+]")) out.append(s);
        else if (i > 0 && segments.get(0).equals("extensions") && i == 1)
          out.append("[\"").append(s).append("\"]");
        else {
          if (i > 0) out.append('.');
          out.append(s);
        }
      }
      return out.toString();
    }

    @Override
    public int compareTo(Path o) {
      return toString().compareTo(o.toString());
    }
  }

  /** The canonical JSON object of a record value. */
  static JsonObject encode(Object value) {
    return (JsonObject)
        switch (value) {
          case ModelManifest m -> RecordCodec.encode(m);
          case Element e -> RecordCodec.encode(e);
          case Diagram d -> RecordCodec.encode(d);
          case DiagramNode n -> RecordCodec.encode(n);
          case DiagramEdge e -> RecordCodec.encode(e);
          default -> throw new IllegalArgumentException("Not a model record: " + value);
        };
  }

  /** Flattened fields of a record value in schema order, or an empty map for null. */
  static LinkedHashMap<Path, JsonValue> of(Object value) {
    var out = new LinkedHashMap<Path, JsonValue>();
    if (value == null) return out;
    for (var member : encode(value).members().entrySet()) {
      if (member.getKey().equals("id")) continue;
      var path = new Path(List.of(member.getKey()));
      // Top-level objects are required record fields. Retain their empty container even when
      // merging independent removals deletes every leaf (for example all tagged values).
      if (member.getValue() instanceof JsonObject) out.put(path, new JsonObject(Map.of()));
      if (member.getKey().equals("ends") && member.getValue() instanceof JsonArray ends) {
        for (int i = 0; i < ends.elements().size(); i++)
          flatten(path.child("[" + i + "]"), ends.elements().get(i), out);
      } else {
        flatten(path, member.getValue(), out);
      }
    }
    return out;
  }

  private static void flatten(Path path, JsonValue value, Map<Path, JsonValue> out) {
    if (value instanceof JsonObject o && !o.members().isEmpty())
      o.members().forEach((k, v) -> flatten(path.child(k), v, out));
    else out.put(path, value);
  }

  /**
   * Rebuilds and strictly decodes a record from flattened fields.
   *
   * @throws FormatException if the fields do not form a valid record of the reference's type
   */
  static Object decode(RecordRef ref, Map<Path, JsonValue> fields) throws FormatException {
    var root = new LinkedHashMap<String, Object>();
    root.put("id", new JsonString(ref.id().toString()));
    for (var entry : fields.entrySet()) {
      Map<String, Object> node = root;
      var segments = entry.getKey().segments();
      for (int i = 0; i < segments.size() - 1; i++) {
        var next = node.get(segments.get(i));
        if (next == null || next instanceof JsonObject o && o.members().isEmpty()) {
          next = new LinkedHashMap<String, Object>();
          node.put(segments.get(i), next);
        }
        if (!(next instanceof Map<?, ?>))
          throw new FormatException(
              "INVALID_VALUE", "Field " + entry.getKey() + " conflicts with a value above it");
        @SuppressWarnings("unchecked")
        var map = (Map<String, Object>) next;
        node = map;
      }
      var existing = node.get(segments.getLast());
      boolean emptyObject = entry.getValue() instanceof JsonObject o && o.members().isEmpty();
      if (existing == null) node.put(segments.getLast(), entry.getValue());
      else if (!(existing instanceof Map<?, ?> && emptyObject))
        throw new FormatException(
            "INVALID_VALUE", "Field " + entry.getKey() + " conflicts with values below it");
    }
    var json = (JsonObject) toJson(root);
    if (json.members().get("ends") instanceof JsonObject ends) {
      var members = new LinkedHashMap<>(json.members());
      var list = new ArrayList<JsonValue>();
      for (int i = 0; ends.members().containsKey("[" + i + "]"); i++)
        list.add(ends.members().get("[" + i + "]"));
      if (list.size() != ends.members().size())
        throw new FormatException("INVALID_VALUE", "Association ends are not consecutive");
      members.put("ends", new JsonArray(list));
      json = new JsonObject(members);
    }
    return switch (ref.type()) {
      case MANIFEST -> RecordCodec.decodeManifest(json);
      case ELEMENT -> RecordCodec.decodeElement(json);
      case DIAGRAM -> RecordCodec.decodeDiagram(json);
      case NODE -> RecordCodec.decodeNode(json, ref.diagramId());
      case EDGE -> RecordCodec.decodeEdge(json, ref.diagramId());
    };
  }

  private static JsonValue toJson(Object node) {
    if (node instanceof JsonValue value) return value;
    @SuppressWarnings("unchecked")
    var map = (Map<String, Object>) node;
    var members = new LinkedHashMap<String, JsonValue>();
    map.forEach((k, v) -> members.put(k, toJson(v)));
    return new JsonObject(members);
  }

  /** Compact single-line JSON text of a value for display, or "(absent)" for null. */
  static String display(JsonValue value) {
    if (value == null) return "(absent)";
    return switch (value) {
      case JsonString s -> quote(s.value());
      case JsonNumber n -> n.lexeme();
      case JsonBoolean b -> Boolean.toString(b.value());
      case JsonNull n -> "null";
      case JsonArray a -> {
        var parts = new ArrayList<String>();
        for (var e : a.elements()) parts.add(display(e));
        yield "[" + String.join(", ", parts) + "]";
      }
      case JsonObject o -> {
        var parts = new ArrayList<String>();
        o.members().forEach((k, v) -> parts.add(quote(k) + ": " + display(v)));
        yield "{" + String.join(", ", parts) + "}";
      }
    };
  }

  private static String quote(String s) {
    var out = new StringBuilder("\"");
    for (int i = 0; i < s.length(); i++) {
      char c = s.charAt(i);
      switch (c) {
        case '"' -> out.append("\\\"");
        case '\\' -> out.append("\\\\");
        case '\n' -> out.append("\\n");
        case '\t' -> out.append("\\t");
        default -> {
          if (c < 0x20) out.append(String.format("\\u%04x", (int) c));
          else out.append(c);
        }
      }
    }
    return out.append('"').toString();
  }
}
