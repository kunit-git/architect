package dev.architect.model;

import dev.architect.model.json.JsonValue;
import java.util.*;
import java.util.regex.Pattern;

/** Namespaced opaque extension values, kept sorted by code point at every depth. */
public record Extensions(SortedMap<String, JsonValue> values) {
  public static final Extensions NONE = new Extensions(new TreeMap<>());
  private static final Pattern KEY = Pattern.compile("[a-z0-9]+([.-][a-z0-9]+)*:[A-Za-z0-9_.-]+");

  public Extensions {
    var sorted = new TreeMap<String, JsonValue>(JsonValue.CODE_POINT_ORDER);
    values.forEach(
        (key, value) -> {
          if (!KEY.matcher(key).matches())
            throw new IllegalArgumentException("Invalid extension key: " + key);
          sorted.put(key, JsonValue.sorted(Objects.requireNonNull(value)));
        });
    values = Collections.unmodifiableSortedMap(sorted);
  }

  public static Extensions of(Map<String, JsonValue> values) {
    return values.isEmpty() ? NONE : new Extensions(new TreeMap<>(values));
  }

  public boolean isEmpty() {
    return values.isEmpty();
  }
}
