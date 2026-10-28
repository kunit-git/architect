package dev.architect.storage;

import dev.architect.model.Diagnostic;
import dev.architect.profiles.model.Snapshot;
import java.util.*;

/**
 * Outcome of reading a format-2 model directory without locking or writing it.
 *
 * @param snapshot the readable content, or null when a stage before record decoding failed (an
 *     unsupported format version, a missing or invalid lock or package, an uncompilable profile):
 *     the model can then only be inspected, and nothing is reinterpreted or rewritten
 * @param diagnostics storage and profile findings, sorted; errors make the model read-only
 * @param baseline SHA-256 of every file that was read, by model-relative path
 */
public record GenericLoad(
    Snapshot snapshot, List<Diagnostic> diagnostics, Map<String, String> baseline) {
  public GenericLoad {
    diagnostics = diagnostics.stream().sorted(Diagnostic.ORDER).toList();
    baseline = Map.copyOf(baseline);
  }

  /** True when the content can be edited and saved: no errors at all. */
  public boolean writable() {
    return snapshot != null && diagnostics.stream().noneMatch(Diagnostic::isError);
  }

  /** Model-relative paths whose bytes differ from the canonical encoding of their record. */
  public List<String> nonCanonicalPaths() {
    return diagnostics.stream()
        .filter(d -> d.code().equals(ModelReader.NON_CANONICAL))
        .map(Diagnostic::path)
        .toList();
  }
}
