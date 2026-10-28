package dev.architect.mcp;

import dev.architect.model.Diagnostic;
import dev.architect.model.json.JsonValue;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;

/**
 * Tool result values. Records are returned in their native format version 1 form (the same fields
 * and values as the model files), so agents see exactly what a save writes.
 */
final class Json {
  private Json() {}

  /** A native JSON value as plain Java values (maps, lists, strings, numbers, booleans, null). */
  static Object java(JsonValue value) {
    return switch (value) {
      case JsonValue.JsonObject o -> {
        var out = new LinkedHashMap<String, Object>();
        o.members().forEach((k, v) -> out.put(k, java(v)));
        yield out;
      }
      case JsonValue.JsonArray a -> {
        var out = new ArrayList<>();
        for (var v : a.elements()) out.add(java(v));
        yield out;
      }
      case JsonValue.JsonString s -> s.value();
      case JsonValue.JsonNumber n -> new BigDecimal(n.lexeme());
      case JsonValue.JsonBoolean b -> b.value();
      case JsonValue.JsonNull n -> null;
    };
  }

  /** A plain Java value (as decoded from tool arguments) as a native JSON value. */
  static JsonValue nativeValue(Object value) {
    return switch (value) {
      case null -> JsonValue.JsonNull.INSTANCE;
      case String s -> new JsonValue.JsonString(s);
      case Boolean b -> new JsonValue.JsonBoolean(b);
      case BigDecimal d -> new JsonValue.JsonNumber(d.toString());
      case Number n -> new JsonValue.JsonNumber(new BigDecimal(n.toString()).toString());
      case Map<?, ?> m -> {
        var members = new LinkedHashMap<String, JsonValue>();
        m.forEach((k, v) -> members.put(String.valueOf(k), nativeValue(v)));
        yield new JsonValue.JsonObject(members);
      }
      case List<?> l -> new JsonValue.JsonArray(l.stream().map(Json::nativeValue).toList());
      default -> throw ToolError.invalid("Unsupported JSON value: " + value);
    };
  }

  /** Deterministic text of a value with object keys sorted: the basis of request fingerprints. */
  static String canonical(Object value) {
    var out = new StringBuilder();
    canonical(value, out);
    return out.toString();
  }

  private static void canonical(Object value, StringBuilder out) {
    switch (value) {
      case null -> out.append("null");
      case String s -> {
        out.append('"');
        s.chars()
            .forEach(
                c -> {
                  if (c == '"' || c == '\\') out.append('\\').append((char) c);
                  else if (c < 0x20) out.append(String.format("\\u%04x", c));
                  else out.append((char) c);
                });
        out.append('"');
      }
      case Map<?, ?> m -> {
        out.append('{');
        var keys = new TreeMap<String, Object>(JsonValue.CODE_POINT_ORDER);
        m.forEach((k, v) -> keys.put(String.valueOf(k), v));
        var first = true;
        for (var e : keys.entrySet()) {
          if (!first) out.append(',');
          first = false;
          canonical(e.getKey(), out);
          out.append(':');
          canonical(e.getValue(), out);
        }
        out.append('}');
      }
      case List<?> l -> {
        out.append('[');
        for (int i = 0; i < l.size(); i++) {
          if (i > 0) out.append(',');
          canonical(l.get(i), out);
        }
        out.append(']');
      }
      case Number n ->
          out.append(new BigDecimal(n.toString()).stripTrailingZeros().toPlainString());
      default -> out.append(value);
    }
  }

  static String sha256(String text) {
    try {
      return HexFormat.of()
          .formatHex(
              MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  // Model values.

  static Map<String, Object> diagnostic(Diagnostic d, boolean structural) {
    var out = new LinkedHashMap<String, Object>();
    out.put("severity", d.severity().name().toLowerCase(Locale.ROOT));
    out.put("code", d.code());
    out.put("message", d.message());
    out.put("structural", structural);
    if (d.path() != null) out.put("path", d.path());
    out.put("ids", ids(d.ids()));
    return out;
  }

  static List<String> ids(Collection<UUID> ids) {
    return ids.stream().map(UUID::toString).toList();
  }
}
