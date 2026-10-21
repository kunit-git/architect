package dev.architect.storage;

import dev.architect.model.*;
import java.util.*;

/**
 * Outcome of reading a model directory without locking or writing it.
 *
 * @param snapshot the readable records, or null when the manifest is unusable or unsupported
 * @param diagnostics storage findings, sorted; errors make the model read-only
 * @param baseline SHA-256 of every record file that was read, by model-relative path
 */
public record LoadResult(
    ModelSnapshot snapshot, List<Diagnostic> diagnostics, Map<String, String> baseline) {
  public LoadResult {
    diagnostics = diagnostics.stream().sorted(Diagnostic.ORDER).toList();
    baseline = Map.copyOf(baseline);
  }

  /** True when the content can be edited and saved: no storage errors at all. */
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
