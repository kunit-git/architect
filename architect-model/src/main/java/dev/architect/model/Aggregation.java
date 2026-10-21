package dev.architect.model;

import java.util.Locale;

public enum Aggregation {
  NONE,
  SHARED,
  COMPOSITE;

  public String jsonName() {
    return name().toLowerCase(Locale.ROOT);
  }

  public static Aggregation fromJson(String name) {
    for (var value : values()) if (value.jsonName().equals(name)) return value;
    throw new IllegalArgumentException("Unknown aggregation: " + name);
  }
}
