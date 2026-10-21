package dev.architect.storage;

import dev.architect.model.Diagnostic;
import java.io.IOException;
import java.util.List;

/** The model has storage errors (or a pending recovery) and can only be opened read-only. */
public final class ModelNotWritableException extends IOException {
  private final List<Diagnostic> diagnostics;

  public ModelNotWritableException(List<Diagnostic> diagnostics) {
    super(
        "The model cannot be opened for editing: "
            + diagnostics.stream().filter(Diagnostic::isError).findFirst().orElseThrow());
    this.diagnostics = List.copyOf(diagnostics);
  }

  public List<Diagnostic> diagnostics() {
    return diagnostics;
  }
}
