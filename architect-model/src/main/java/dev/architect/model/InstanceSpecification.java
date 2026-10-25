package dev.architect.model;

import java.util.*;

/**
 * An object: an instance of the classifier {@code classifierId} (null when unclassified), shown on
 * object diagrams and represented by lifelines (ADR 0008 §13). {@code name} is empty when the
 * object is anonymous ({@code :Type}). Its slots give values to the classifier's attributes.
 */
public record InstanceSpecification(
    UUID id,
    UUID ownerId,
    String name,
    UUID classifierId,
    String documentation,
    Extensions extensions)
    implements Element {
  public InstanceSpecification {
    Element.requireValues(id, ownerId, name, documentation, extensions);
  }

  @Override
  public ElementKind kind() {
    return ElementKind.INSTANCE_SPECIFICATION;
  }

  @Override
  public String label() {
    return name.isEmpty() ? "Object" : name;
  }

  @Override
  public List<Reference> references() {
    return classifierId == null ? List.of() : List.of(new Reference("classifierId", classifierId));
  }
}
