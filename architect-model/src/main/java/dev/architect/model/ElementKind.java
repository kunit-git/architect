package dev.architect.model;

/** Element kinds of native format version 1; the persisted name is {@link #jsonName()}. */
public enum ElementKind {
  MODEL("Model"),
  PACKAGE("Package"),
  CLASS("Class"),
  INTERFACE("Interface"),
  PRIMITIVE_TYPE("PrimitiveType"),
  DATA_TYPE("DataType"),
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
  CONNECTOR("Connector"),
  ACTOR("Actor"),
  USE_CASE("UseCase"),
  EXTENSION_POINT("ExtensionPoint"),
  INCLUDE("Include"),
  EXTEND("Extend"),
  PROFILE("Profile"),
  STEREOTYPE("Stereotype"),
  STEREOTYPE_APPLICATION("StereotypeApplication"),
  PACKAGE_IMPORT("PackageImport"),
  PACKAGE_MERGE("PackageMerge"),
  NODE("Node"),
  DEVICE("Device"),
  EXECUTION_ENVIRONMENT("ExecutionEnvironment"),
  ARTIFACT("Artifact"),
  DEPLOYMENT("Deployment"),
  MANIFESTATION("Manifestation"),
  COMMUNICATION_PATH("CommunicationPath"),
  ACTIVITY("Activity"),
  ACTIVITY_PARTITION("ActivityPartition"),
  OPAQUE_ACTION("OpaqueAction"),
  CALL_BEHAVIOR_ACTION("CallBehaviorAction"),
  CALL_OPERATION_ACTION("CallOperationAction"),
  INITIAL_NODE("InitialNode"),
  ACTIVITY_FINAL_NODE("ActivityFinalNode"),
  FLOW_FINAL_NODE("FlowFinalNode"),
  DECISION_NODE("DecisionNode"),
  MERGE_NODE("MergeNode"),
  FORK_NODE("ForkNode"),
  JOIN_NODE("JoinNode"),
  CENTRAL_BUFFER_NODE("CentralBufferNode"),
  DATA_STORE_NODE("DataStoreNode"),
  CONTROL_FLOW("ControlFlow"),
  OBJECT_FLOW("ObjectFlow"),
  STATE_MACHINE("StateMachine"),
  REGION("Region"),
  STATE("State"),
  FINAL_STATE("FinalState"),
  PSEUDOSTATE("Pseudostate"),
  TRANSITION("Transition"),
  INTERACTION("Interaction"),
  LIFELINE("Lifeline"),
  MESSAGE("Message"),
  COMBINED_FRAGMENT("CombinedFragment"),
  INTERACTION_OPERAND("InteractionOperand"),
  INSTANCE_SPECIFICATION("InstanceSpecification"),
  SLOT("Slot"),
  LINK("Link");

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
        || this == CONNECTOR
        || this == INCLUDE
        || this == EXTEND
        || this == PACKAGE_IMPORT
        || this == PACKAGE_MERGE
        || this == DEPLOYMENT
        || this == MANIFESTATION
        || this == COMMUNICATION_PATH
        || this == CONTROL_FLOW
        || this == OBJECT_FLOW
        || this == TRANSITION
        || this == MESSAGE
        || this == LINK;
  }
}
