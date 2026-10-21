package dev.architect.model.json;

import java.util.*;

/**
 * Immutable JSON value. Objects preserve insertion order; numbers keep their lexical form so opaque
 * extension content round-trips unchanged.
 */
public sealed interface JsonValue {
  record JsonObject(Map<String, JsonValue> members) implements JsonValue {
    public JsonObject {
      members = Collections.unmodifiableMap(new LinkedHashMap<>(members));
    }

    public static JsonObject empty() {
      return new JsonObject(Map.of());
    }
  }

  record JsonArray(List<JsonValue> elements) implements JsonValue {
    public JsonArray {
      elements = List.copyOf(elements);
    }
  }

  record JsonString(String value) implements JsonValue {
    public JsonString {
      Objects.requireNonNull(value);
    }
  }

  /** A number in valid JSON syntax, kept exactly as written. */
  record JsonNumber(String lexeme) implements JsonValue {
    public JsonNumber {
      if (!lexeme.matches("-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][+-]?[0-9]+)?"))
        throw new IllegalArgumentException("Invalid JSON number: " + lexeme);
    }
  }

  record JsonBoolean(boolean value) implements JsonValue {}

  enum JsonNull implements JsonValue {
    INSTANCE
  }

  /** Compares strings by Unicode code point, independent of locale. */
  Comparator<String> CODE_POINT_ORDER =
      (a, b) -> {
        int i = 0, j = 0;
        while (i < a.length() && j < b.length()) {
          int ca = a.codePointAt(i), cb = b.codePointAt(j);
          if (ca != cb) return Integer.compare(ca, cb);
          i += Character.charCount(ca);
          j += Character.charCount(cb);
        }
        return Integer.compare(a.length() - i, b.length() - j);
      };

  /** Returns a copy whose objects, at every depth, are sorted by code point. */
  static JsonValue sorted(JsonValue value) {
    return switch (value) {
      case JsonObject o -> {
        var sorted = new TreeMap<String, JsonValue>(CODE_POINT_ORDER);
        o.members().forEach((k, v) -> sorted.put(k, sorted(v)));
        yield new JsonObject(sorted);
      }
      case JsonArray a -> new JsonArray(a.elements().stream().map(JsonValue::sorted).toList());
      default -> value;
    };
  }
}
