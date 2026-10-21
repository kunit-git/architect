package dev.architect.mcp;

import java.util.Locale;

/**
 * What an agent connection may do. Chosen by the user through launch options or trusted desktop
 * controls; no tool can change it.
 */
public enum AccessMode {
  /** Inspect, search, validate and preview; never changes the model, its files or history. */
  READ_ONLY("read-only"),
  /** Also apply change sets, undo own change sets and save. */
  READ_WRITE("read-write");

  private final String id;

  AccessMode(String id) {
    this.id = id;
  }

  /**
   * The name used in options, tool results and the desktop: {@code read-only}, {@code read-write}.
   */
  public String id() {
    return id;
  }

  public static AccessMode parse(String text) {
    for (var mode : values()) if (mode.id.equals(text.toLowerCase(Locale.ROOT))) return mode;
    throw new IllegalArgumentException(
        "Unknown access mode '" + text + "'; use read-only or read-write");
  }
}
