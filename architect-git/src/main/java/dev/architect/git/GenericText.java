package dev.architect.git;

import dev.architect.model.json.JsonValue;
import dev.architect.model.json.JsonValue.*;
import dev.architect.profiles.model.Names;
import dev.architect.profiles.model.Snapshot;
import java.util.*;

/** Format-2 values for review and conflict text: IDs of known records are shown by name. */
final class GenericText {
  private GenericText() {}

  /** A JSON value for display; null is {@code (absent)}. */
  static String value(Snapshot snapshot, JsonValue value) {
    if (value == null) return "(absent)";
    return switch (value) {
      case JsonString s -> named(snapshot, s.value());
      case JsonNumber n -> n.lexeme();
      case JsonBoolean b -> Boolean.toString(b.value());
      case JsonNull n -> "null";
      case JsonArray a -> {
        var parts = new ArrayList<String>();
        for (var e : a.elements()) parts.add(value(snapshot, e));
        yield "[" + String.join(", ", parts) + "]";
      }
      case JsonObject o -> {
        var parts = new ArrayList<String>();
        o.members().forEach((k, v) -> parts.add(k + ": " + value(snapshot, v)));
        yield "{" + String.join(", ", parts) + "}";
      }
    };
  }

  private static String named(Snapshot snapshot, String text) {
    if (snapshot != null && text.length() == 36) {
      try {
        var id = UUID.fromString(text);
        if (snapshot.contains(id)) return Names.qualified(snapshot, id);
        if (snapshot.diagrams().containsKey(id)) return "diagram " + Names.name(snapshot, id);
        var node = snapshot.nodes().get(id);
        if (node != null) return "shape of " + Names.qualified(snapshot, node.itemId());
        var edge = snapshot.edges().get(id);
        if (edge != null) return "line of " + Names.qualified(snapshot, edge.itemId());
      } catch (IllegalArgumentException notAnId) {
        // An ordinary string.
      }
    }
    return quote(text);
  }

  static String quote(String s) {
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
