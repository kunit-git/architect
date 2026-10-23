package dev.architect.model;

import java.util.*;

/**
 * «import» or, when private, «access»: the owning (importing) package or model sees the public
 * members of {@code importedPackageId} by their unqualified names. Owned by the importing
 * namespace, as UML specifies. Visibility is public or private only (UML {@code
 * PackageImport::public_or_private}).
 */
public record PackageImport(
    UUID id,
    UUID ownerId,
    UUID importedPackageId,
    Visibility visibility,
    String documentation,
    Extensions extensions)
    implements Element {
  public PackageImport {
    Element.requireValues(id, ownerId, importedPackageId, visibility, documentation, extensions);
    checkVisibility(visibility);
  }

  /** The visibilities a package import may have, in display order. */
  public static final Visibility[] VISIBILITIES = {Visibility.PUBLIC, Visibility.PRIVATE};

  /** Returns {@code visibility} if a package import may have it, else throws. */
  public static Visibility checkVisibility(Visibility visibility) {
    if (visibility != Visibility.PUBLIC && visibility != Visibility.PRIVATE)
      throw new IllegalArgumentException(
          "A package import is public or private, not " + visibility.jsonName());
    return visibility;
  }

  @Override
  public ElementKind kind() {
    return ElementKind.PACKAGE_IMPORT;
  }

  @Override
  public String label() {
    return "Package import";
  }

  @Override
  public List<Reference> references() {
    return List.of(new Reference("importedPackageId", importedPackageId));
  }
}
