package dev.architect.model;

import java.util.UUID;

/**
 * «artifact»: a physical piece of information, such as a file, produced or used by development and
 * deployment. {@code fileName} is empty when the artifact names no concrete file.
 */
public record UmlArtifact(
    UUID id,
    UUID ownerId,
    String name,
    Visibility visibility,
    String fileName,
    String documentation,
    Extensions extensions)
    implements Element {
  public UmlArtifact {
    Element.requireValues(id, ownerId, name, visibility, fileName, documentation, extensions);
  }

  @Override
  public ElementKind kind() {
    return ElementKind.ARTIFACT;
  }

  @Override
  public String label() {
    return name;
  }
}
