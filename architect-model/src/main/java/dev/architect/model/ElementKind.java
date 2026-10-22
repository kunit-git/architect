package dev.architect.model;

/** Element kinds of native format version 1; the persisted name is {@link #jsonName()}. */
public enum ElementKind {
  MODEL("Model"),
  PACKAGE("Package"),
  CLASS("Class"),
  INTERFACE("Interface"),
  PRIMITIVE_TYPE("PrimitiveType"),
  COMPONENT("Component"),
  ATTRIBUTE("Attribute"),
  OPERATION("Operation"),
  PARAMETER("Parameter"),
  PORT("Port"),
  GENERALIZATION("Generalization"),
  INTERFACE_REALIZATION("InterfaceRealization"),
  DEPENDENCY("Dependency"),
  ASSOCIATION("Association"),
  USAGE("Usage"),
  CONNECTOR("Connector");

  private final String jsonName;

  ElementKind(String jsonName) {
    this.jsonName = jsonName;
  }

  public String jsonName() {
    return jsonName;
  }

  public static ElementKind fromJson(String name) {
    for (var kind : values()) if (kind.jsonName.equals(name)) return kind;
    throw new IllegalArgumentException("Unknown element kind: " + name);
  }

  public boolean isRelationship() {
    return this == GENERALIZATION
        || this == INTERFACE_REALIZATION
        || this == DEPENDENCY
        || this == ASSOCIATION
        || this == USAGE
        || this == CONNECTOR;
  }
}
