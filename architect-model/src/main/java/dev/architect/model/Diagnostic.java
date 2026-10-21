package dev.architect.model;

import java.util.*;

/**
 * A structured finding about a model. {@code path} is model-relative with {@code /} separators, or
 * null when the finding is not tied to one file.
 */
public record Diagnostic(
    Severity severity, String code, String message, String path, List<UUID> ids) {
  public static final Comparator<Diagnostic> ORDER =
      Comparator.comparing(Diagnostic::severity)
          .thenComparing(d -> d.path() == null ? "" : d.path())
          .thenComparing(Diagnostic::code)
          .thenComparing(d -> d.ids().toString())
          .thenComparing(Diagnostic::message);

  public Diagnostic {
    Objects.requireNonNull(severity);
    Objects.requireNonNull(code);
    Objects.requireNonNull(message);
    ids = List.copyOf(ids);
  }

  public static Diagnostic error(String code, String path, String message, UUID... ids) {
    return new Diagnostic(Severity.ERROR, code, message, path, List.of(ids));
  }

  public static Diagnostic warning(String code, String path, String message, UUID... ids) {
    return new Diagnostic(Severity.WARNING, code, message, path, List.of(ids));
  }

  public boolean isError() {
    return severity == Severity.ERROR;
  }

  @Override
  public String toString() {
    return severity.name().toLowerCase(Locale.ROOT)
        + " "
        + code
        + (path == null ? "" : " " + path)
        + ": "
        + message;
  }
}
