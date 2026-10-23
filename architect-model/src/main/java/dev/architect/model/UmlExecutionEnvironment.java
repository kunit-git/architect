package dev.architect.model;

import java.util.UUID;

/**
 * «executionEnvironment»: a node offering an environment for deployed artifacts, usually nested in
 * a device or node.
 */
public record UmlExecutionEnvironment(
    UUID id,
    UUID ownerId,
    String name,
    Visibility visibility,
    boolean isAbstract,
    String documentation,
    Extensions extensions)
    implements Element {
  public UmlExecutionEnvironment {
    Element.requireValues(id, ownerId, name, visibility, documentation, extensions);
  }

  @Override
  public ElementKind kind() {
    return ElementKind.EXECUTION_ENVIRONMENT;
  }

  @Override
  public String label() {
    return name;
  }
}
