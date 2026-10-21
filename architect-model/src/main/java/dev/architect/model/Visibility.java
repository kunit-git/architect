package dev.architect.model;

import java.util.Locale;

public enum Visibility {
  PUBLIC,
  PROTECTED,
  PACKAGE,
  PRIVATE;

  public String jsonName() {
    return name().toLowerCase(Locale.ROOT);
  }

  public static Visibility fromJson(String name) {
    for (var value : values()) if (value.jsonName().equals(name)) return value;
    throw new IllegalArgumentException("Unknown visibility: " + name);
  }
}
