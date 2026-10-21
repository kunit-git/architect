package dev.architect.mcp;

import dev.architect.model.Geometry;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;

/**
 * Strict reader of one JSON object from tool arguments. Unknown members are rejected rather than
 * ignored, so a misspelled or unexpected field (for example a file path) never passes silently. The
 * checks repeat the published input schemas so they hold even if a transport skips schema
 * validation.
 */
final class Args {
  private final Map<String, Object> values;
  private final String where;

  Args(Map<String, Object> values, String where, Set<String> allowed) {
    this.values = values == null ? Map.of() : values;
    this.where = where;
    for (var key : this.values.keySet())
      if (!allowed.contains(key))
        throw ToolError.invalid(where + ": unexpected argument '" + key + "'; allowed: " + allowed);
  }

  @SuppressWarnings("unchecked")
  static Args of(Object value, String where, Set<String> allowed) {
    if (!(value instanceof Map<?, ?> map)) throw ToolError.invalid(where + " must be an object");
    return new Args((Map<String, Object>) map, where, allowed);
  }

  boolean has(String key) {
    return values.containsKey(key);
  }

  Object raw(String key) {
    return values.get(key);
  }

  String string(String key, boolean required, int maxLength) {
    var value = values.get(key);
    if (value == null) {
      if (required) throw ToolError.invalid(where + ": '" + key + "' is required");
      return null;
    }
    if (!(value instanceof String s))
      throw ToolError.invalid(where + ": '" + key + "' must be a string");
    if (s.length() > maxLength)
      throw ToolError.invalid(
          where + ": '" + key + "' is longer than " + maxLength + " characters");
    return s;
  }

  UUID id(String key, boolean required) {
    var text = string(key, required, 36);
    return text == null ? null : parseId(text, where + ": '" + key + "'");
  }

  static UUID parseId(String text, String what) {
    try {
      var id = UUID.fromString(text);
      if (!id.toString().equals(text)) throw new IllegalArgumentException();
      return id;
    } catch (IllegalArgumentException e) {
      throw ToolError.invalid(what + " must be a lowercase UUID, not '" + text + "'");
    }
  }

  Long integer(String key, boolean required, long min, long max) {
    var value = values.get(key);
    if (value == null) {
      if (required) throw ToolError.invalid(where + ": '" + key + "' is required");
      return null;
    }
    long result;
    try {
      if (!(value instanceof Number n)) throw new ArithmeticException();
      result = new BigDecimal(n.toString()).longValueExact();
    } catch (ArithmeticException | NumberFormatException e) {
      throw ToolError.invalid(where + ": '" + key + "' must be an integer");
    }
    if (result < min || result > max)
      throw ToolError.invalid(where + ": '" + key + "' must be between " + min + " and " + max);
    return result;
  }

  /**
   * A geometry decimal: any finite JSON number, rounded half-even to 0.01 as the format requires of
   * producers, with magnitude at most 1,000,000.
   */
  BigDecimal decimal(String key, boolean required) {
    var value = values.get(key);
    if (value == null) {
      if (required) throw ToolError.invalid(where + ": '" + key + "' is required");
      return null;
    }
    try {
      if (!(value instanceof Number n)) throw new NumberFormatException();
      var rounded = new BigDecimal(n.toString()).setScale(2, RoundingMode.HALF_EVEN);
      return Geometry.canonical(rounded);
    } catch (NumberFormatException e) {
      throw ToolError.invalid(where + ": '" + key + "' must be a number");
    } catch (IllegalArgumentException e) {
      throw ToolError.invalid(where + ": '" + key + "': " + e.getMessage());
    }
  }

  Boolean bool(String key) {
    var value = values.get(key);
    if (value == null) return null;
    if (!(value instanceof Boolean b))
      throw ToolError.invalid(where + ": '" + key + "' must be true or false");
    return b;
  }

  List<?> list(String key, boolean required, int maxSize) {
    var value = values.get(key);
    if (value == null) {
      if (required) throw ToolError.invalid(where + ": '" + key + "' is required");
      return null;
    }
    if (!(value instanceof List<?> l))
      throw ToolError.invalid(where + ": '" + key + "' must be an array");
    if (l.isEmpty() && required)
      throw ToolError.invalid(where + ": '" + key + "' must not be empty");
    if (l.size() > maxSize)
      throw ToolError.invalid(where + ": '" + key + "' has more than " + maxSize + " items");
    return l;
  }

  @SuppressWarnings("unchecked")
  Map<String, Object> object(String key, boolean required) {
    var value = values.get(key);
    if (value == null) {
      if (required) throw ToolError.invalid(where + ": '" + key + "' is required");
      return null;
    }
    if (!(value instanceof Map<?, ?> m))
      throw ToolError.invalid(where + ": '" + key + "' must be an object");
    return (Map<String, Object>) m;
  }

  Map<String, Object> values() {
    return values;
  }
}
