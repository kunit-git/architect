package dev.architect.application;

import dev.architect.diagrams.profile.Layouts;
import dev.architect.interchange.FormatCatalog;
import dev.architect.profiles.Capabilities;
import java.util.Objects;

/**
 * What one Architect application offers for profiles (ADR 0014): the installed capabilities with
 * their services and the bundled packages, and the standard-file formats. The scene layouts are the
 * layout services of the capabilities ({@link #layouts}). The composition root (the CLI's {@code
 * Installation}) builds one and hands the same value to the desktop, headless commands and MCP, so
 * every client compiles, validates, draws and exchanges a profile the same way. It is passed, never
 * installed process-wide, so two runtimes can coexist in one JVM (FIX_ARCH.md C3).
 */
public record ApplicationRuntime(Capabilities capabilities, FormatCatalog formats) {
  public ApplicationRuntime {
    Objects.requireNonNull(capabilities);
    Objects.requireNonNull(formats);
  }

  /** A runtime without file formats. */
  public ApplicationRuntime(Capabilities capabilities) {
    this(capabilities, FormatCatalog.EMPTY);
  }

  /** No capabilities, no bundled profiles and no formats; the built-in layouts only. */
  public static ApplicationRuntime standard() {
    return new ApplicationRuntime(Capabilities.none());
  }

  /** The built-in layouts and the layout services of the capabilities. */
  public Layouts layouts() {
    return Layouts.of(capabilities);
  }

  /** This runtime offering {@code formats} instead. */
  public ApplicationRuntime withFormats(FormatCatalog formats) {
    return new ApplicationRuntime(capabilities, formats);
  }
}
