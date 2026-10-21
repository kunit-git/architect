package dev.architect.model;

public enum DiagramKind {
  CLASS_DIAGRAM("ClassDiagram"),
  COMPONENT_DIAGRAM("ComponentDiagram");

  private final String jsonName;

  DiagramKind(String jsonName) {
    this.jsonName = jsonName;
  }

  public String jsonName() {
    return jsonName;
  }

  public static DiagramKind fromJson(String name) {
    for (var kind : values()) if (kind.jsonName.equals(name)) return kind;
    throw new IllegalArgumentException("Unknown diagram kind: " + name);
  }
}
