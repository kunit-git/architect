package dev.architect.model;

import java.util.UUID;

/**
 * A package of stereotypes that extend the supported element kinds (ADR 0008). Profiles are user
 * model content: they diff, merge and are deleted like any other element, and their stereotypes can
 * be applied anywhere in the model.
 */
public record UmlProfile(
    UUID id,
    UUID ownerId,
    String name,
    Visibility visibility,
    String documentation,
    Extensions extensions)
    implements Element {
  public UmlProfile {
    Element.requireValues(id, ownerId, name, visibility, documentation, extensions);
  }

  @Override
  public ElementKind kind() {
    return ElementKind.PROFILE;
  }

  @Override
  public String label() {
    return name;
  }
}
