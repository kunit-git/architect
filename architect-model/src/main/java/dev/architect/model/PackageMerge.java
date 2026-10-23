package dev.architect.model;

import java.util.*;

/**
 * «merge»: the owning (receiving) package or model is extended with the contents of {@code
 * mergedPackageId}. Owned by the receiving package, as UML specifies.
 */
public record PackageMerge(
    UUID id, UUID ownerId, UUID mergedPackageId, String documentation, Extensions extensions)
    implements Element {
  public PackageMerge {
    Element.requireValues(id, ownerId, mergedPackageId, documentation, extensions);
  }

  @Override
  public ElementKind kind() {
    return ElementKind.PACKAGE_MERGE;
  }

  @Override
  public String label() {
    return "Package merge";
  }

  @Override
  public List<Reference> references() {
    return List.of(new Reference("mergedPackageId", mergedPackageId));
  }
}
