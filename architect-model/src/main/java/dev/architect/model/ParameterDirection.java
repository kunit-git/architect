package dev.architect.model;

import java.util.Locale;

public enum ParameterDirection {
  IN,
  OUT,
  INOUT;

  public String jsonName() {
    return name().toLowerCase(Locale.ROOT);
  }

  public static ParameterDirection fromJson(String name) {
    for (var value : values()) if (value.jsonName().equals(name)) return value;
    throw new IllegalArgumentException("Unknown parameter direction: " + name);
  }
}
