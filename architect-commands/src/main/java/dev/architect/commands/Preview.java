package dev.architect.commands;

import dev.architect.model.*;
import java.util.*;

/**
 * What a transaction would do, computed in isolation without changing the session.
 *
 * @param base the state the preview was computed against
 * @param result the state the transaction would produce; it is not part of the session and cannot
 *     be committed later (re-execute against the then-current state instead)
 * @param delta the record-level changes
 * @param created IDs that would be created (fresh IDs are generated again on execution)
 */
public record Preview(ModelState base, ModelState result, ModelDelta delta, List<UUID> created) {
  public Preview {
    created = List.copyOf(created);
  }

  /** Validation findings of the resulting state that the base state does not have. */
  public List<Diagnostic> newDiagnostics() {
    var before = new HashSet<Object>();
    for (var d : base.diagnostics()) before.add(ModelEditor.identity(d));
    return result.diagnostics().stream()
        .filter(d -> !before.contains(ModelEditor.identity(d)))
        .toList();
  }
}
