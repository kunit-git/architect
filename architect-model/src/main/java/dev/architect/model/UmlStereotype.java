package dev.architect.model;

import java.util.*;

/**
 * A stereotype of a profile: it may be applied to elements of its {@code metaclasses} (an unordered
 * set of element kinds, persisted sorted by kind name). Its owned attributes are its tag
 * definitions.
 */
public record UmlStereotype(
    UUID id,
    UUID ownerId,
    String name,
    Set<ElementKind> metaclasses,
    String documentation,
    Extensions extensions)
    implements Element {
  public UmlStereotype {
    Element.requireValues(id, ownerId, name, metaclasses, documentation, extensions);
    metaclasses = UmlRules.checkMetaclasses(metaclasses);
  }

  @Override
  public ElementKind kind() {
    return ElementKind.STEREOTYPE;
  }

  @Override
  public String label() {
    return name;
  }
}
