package dev.architect.storage;

import java.util.List;

/** Model-relative paths written and deleted by one save, sorted. Both empty for a no-op. */
public record SaveResult(List<String> written, List<String> deleted) {
  public SaveResult {
    written = List.copyOf(written);
    deleted = List.copyOf(deleted);
  }

  public boolean isEmpty() {
    return written.isEmpty() && deleted.isEmpty();
  }
}
