package dev.architect.model;

import java.util.*;

/**
 * «extend»: the owning (extension) use case may add behavior to {@code extendedCaseId}, at {@code
 * extensionPointId} (an extension point owned by the extended case, or null when unspecified) when
 * {@code condition} holds ({@code ""} = unconditionally).
 */
public record Extend(
    UUID id,
    UUID ownerId,
    UUID extendedCaseId,
    UUID extensionPointId,
    String condition,
    String documentation,
    Extensions extensions)
    implements Element {
  public Extend {
    Element.requireValues(id, ownerId, extendedCaseId, condition, documentation, extensions);
  }

  @Override
  public ElementKind kind() {
    return ElementKind.EXTEND;
  }

  @Override
  public String label() {
    return "Extend";
  }

  @Override
  public List<Reference> references() {
    return extensionPointId == null
        ? List.of(new Reference("extendedCaseId", extendedCaseId))
        : List.of(
            new Reference("extendedCaseId", extendedCaseId),
            new Reference("extensionPointId", extensionPointId));
  }
}
