package dev.architect.model;

public enum DiagramKind {
  CLASS_DIAGRAM("ClassDiagram"),
  COMPONENT_DIAGRAM("ComponentDiagram"),
  USE_CASE_DIAGRAM("UseCaseDiagram"),
  PACKAGE_DIAGRAM("PackageDiagram"),
  DEPLOYMENT_DIAGRAM("DeploymentDiagram"),
  ACTIVITY_DIAGRAM("ActivityDiagram"),
  STATE_MACHINE_DIAGRAM("StateMachineDiagram"),
  SEQUENCE_DIAGRAM("SequenceDiagram"),
  OBJECT_DIAGRAM("ObjectDiagram");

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
