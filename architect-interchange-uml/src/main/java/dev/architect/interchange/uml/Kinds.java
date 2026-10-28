package dev.architect.interchange.uml;

import java.util.*;

/**
 * The concrete UML stereotypes the adapter maps, by local name, with the groupings the XMI mapping
 * needs. {@link #ORDER} is the order XMI writes sibling kinds in, kept from the format-1 adapter so
 * that exports of the same content stay byte-identical.
 */
final class Kinds {
  private Kinds() {}

  static final List<String> ORDER =
      List.of(
          "Model",
          "Package",
          "Class",
          "Interface",
          "PrimitiveType",
          "DataType",
          "Enumeration",
          "EnumerationLiteral",
          "Component",
          "Property",
          "Operation",
          "Parameter",
          "Port",
          "Generalization",
          "InterfaceRealization",
          "Dependency",
          "Association",
          "Usage",
          "Connector",
          "Actor",
          "UseCase",
          "ExtensionPoint",
          "Include",
          "Extend",
          "Profile",
          "Stereotype",
          "StereotypeApplication",
          "PackageImport",
          "PackageMerge",
          "ElementImport",
          "ProfileApplication",
          "Extension",
          "Node",
          "Device",
          "ExecutionEnvironment",
          "Artifact",
          "Deployment",
          "Manifestation",
          "CommunicationPath",
          "Activity",
          "ActivityPartition",
          "OpaqueAction",
          "CallBehaviorAction",
          "CallOperationAction",
          "AcceptEventAction",
          "AcceptCallAction",
          "ReplyAction",
          "UnmarshallAction",
          "SendSignalAction",
          "BroadcastSignalAction",
          "SendObjectAction",
          "CreateObjectAction",
          "DestroyObjectAction",
          "ReadSelfAction",
          "ReadExtentAction",
          "ReadIsClassifiedObjectAction",
          "ReclassifyObjectAction",
          "ReduceAction",
          "RaiseExceptionAction",
          "StartClassifierBehaviorAction",
          "StartObjectBehaviorAction",
          "TestIdentityAction",
          "ValueSpecificationAction",
          "ReadStructuralFeatureAction",
          "AddStructuralFeatureValueAction",
          "RemoveStructuralFeatureValueAction",
          "ClearStructuralFeatureAction",
          "ReadVariableAction",
          "AddVariableValueAction",
          "RemoveVariableValueAction",
          "ClearVariableAction",
          "ReadLinkAction",
          "CreateLinkAction",
          "CreateLinkObjectAction",
          "DestroyLinkAction",
          "ClearAssociationAction",
          "ReadLinkObjectEndAction",
          "ReadLinkObjectEndQualifierAction",
          "InitialNode",
          "ActivityFinalNode",
          "FlowFinalNode",
          "DecisionNode",
          "MergeNode",
          "ForkNode",
          "JoinNode",
          "CentralBufferNode",
          "DataStoreNode",
          "ActivityParameterNode",
          "InputPin",
          "OutputPin",
          "ValuePin",
          "ActionInputPin",
          "ExpansionNode",
          "StructuredActivityNode",
          "ConditionalNode",
          "LoopNode",
          "SequenceNode",
          "ExpansionRegion",
          "Clause",
          "InterruptibleActivityRegion",
          "ExceptionHandler",
          "Variable",
          "ControlFlow",
          "ObjectFlow",
          "StateMachine",
          "Region",
          "State",
          "FinalState",
          "Pseudostate",
          "Transition",
          "Interaction",
          "Lifeline",
          "Message",
          "CombinedFragment",
          "ConsiderIgnoreFragment",
          "InteractionOperand",
          "InteractionUse",
          "PartDecomposition",
          "StateInvariant",
          "Continuation",
          "ActionExecutionSpecification",
          "BehaviorExecutionSpecification",
          "Gate",
          "GeneralOrdering",
          "InteractionConstraint",
          "InstanceSpecification",
          "Slot",
          "Link",
          "Comment",
          "Constraint",
          "IntervalConstraint",
          "TimeConstraint",
          "DurationConstraint",
          "LiteralBoolean",
          "LiteralInteger",
          "LiteralReal",
          "LiteralString",
          "LiteralUnlimitedNatural",
          "LiteralNull",
          "InstanceValue",
          "OpaqueExpression",
          "Expression",
          "StringExpression",
          "Interval",
          "DurationInterval",
          "TimeInterval",
          "Duration",
          "TimeExpression",
          "TimeObservation",
          "DurationObservation",
          "GeneralizationSet",
          "Abstraction",
          "Realization",
          "Substitution",
          "ParameterSet",
          "TemplateSignature",
          "RedefinableTemplateSignature",
          "TemplateParameter",
          "ClassifierTemplateParameter",
          "OperationTemplateParameter",
          "ConnectableElementTemplateParameter",
          "TemplateBinding",
          "TemplateParameterSubstitution",
          "Signal",
          "Reception",
          "Collaboration",
          "CollaborationUse",
          "ComponentRealization",
          "AssociationClass",
          "OpaqueBehavior",
          "FunctionBehavior",
          "Trigger",
          "SignalEvent",
          "CallEvent",
          "AnyReceiveEvent",
          "ChangeEvent",
          "TimeEvent",
          "ConnectionPointReference",
          "ProtocolStateMachine",
          "ProtocolTransition",
          "ProtocolConformance",
          "DeploymentSpecification",
          "InformationItem",
          "InformationFlow");

  static final Set<String> ALL = Set.copyOf(ORDER);

  /** Value specifications (UML clause 8); they share one order among their owner's values. */
  static final Set<String> VALUES =
      Set.of(
          "LiteralBoolean",
          "LiteralInteger",
          "LiteralReal",
          "LiteralString",
          "LiteralUnlimitedNatural",
          "LiteralNull",
          "InstanceValue",
          "OpaqueExpression",
          "Expression",
          "StringExpression",
          "Interval",
          "DurationInterval",
          "TimeInterval",
          "Duration",
          "TimeExpression");

  /** Template signatures, parameters, bindings and substitutions (UML clause 7.3). */
  static final Set<String> TEMPLATES =
      Set.of(
          "TemplateSignature",
          "RedefinableTemplateSignature",
          "TemplateParameter",
          "ClassifierTemplateParameter",
          "OperationTemplateParameter",
          "ConnectableElementTemplateParameter",
          "TemplateBinding",
          "TemplateParameterSubstitution");

  /**
   * UML attributes stored as booleans or enumeration literals of the same name, written when they
   * differ from the declared default and read for every kind declaring them.
   */
  static final Set<String> FLAGS =
      Set.of(
          "isLeaf",
          "isFinalSpecialization",
          "isReadOnly",
          "isOrdered",
          "isUnique",
          "isDerived",
          "isDerivedUnion",
          "isID",
          "isQuery",
          "aggregation",
          "concurrency",
          "isException",
          "isStream",
          "effect",
          "isCovering",
          "isDisjoint",
          "isSubstitutable",
          "allowSubstitutable",
          "isActive",
          "isIndirectlyInstantiated",
          "isBehavior",
          "isConjugated",
          "isService",
          "isReentrant",
          "isRelative",
          "isSingleExecution",
          "isDimension",
          "isExternal",
          "ordering",
          "isControlType",
          "isMulticast",
          "isMultireceive",
          "isCombineDuplicate",
          "isControl",
          "isLocallyReentrant",
          "isSynchronous",
          "mustIsolate",
          "isUnmarshall",
          "isReplaceAll",
          "isRemoveDuplicates",
          "isDestroyLinks",
          "isDestroyOwnedObjects",
          "isDirect",
          "isAssured",
          "isDeterminate",
          "isTestedFirst",
          "mode",
          "setting");

  /** UML references stored under their UML name, written and read for every kind declaring them. */
  static final Set<String> REFERENCES =
      Set.of(
          "redefinedClassifier",
          "redefinedProperty",
          "redefinedOperation",
          "subsettedProperty",
          "raisedException",
          "extendedSignature",
          "constrainingClassifier",
          "generalization",
          "powertype",
          "parameter",
          "parameteredElement",
          "default",
          "signature",
          "formal",
          "actual",
          "classifierBehavior",
          "redefinedInterface",
          "redefinedPort",
          "redefinedConnector",
          "collaborationRole",
          "representation",
          "signal",
          "port",
          "specification",
          "redefinedBehavior",
          "submachine",
          "redefinedVertex",
          "redefinedTransition",
          "extendedRegion",
          "generalMachine",
          "protocol",
          "entry",
          "exit",
          "inInterruptibleRegion",
          "redefinedNode",
          "interrupts",
          "redefinedEdge",
          "represents",
          "inState",
          "selection",
          "transformation",
          "decisionInput",
          "decisionInputFlow",
          "handlerBody",
          "exceptionInput",
          "exceptionType",
          "onPort",
          "replyToCall",
          "unmarshallType",
          "structuralFeature",
          "variable",
          "reducer",
          "newClassifier",
          "oldClassifier",
          "decider",
          "bodyOutput",
          "predecessorClause",
          "setupPart",
          "bodyPart",
          "regionAsInput",
          "regionAsOutput",
          "connector",
          "refersTo",
          "covered",
          "returnValueRecipient",
          "action",
          "decomposedAs",
          "message",
          "subject",
          "represented",
          "conveyed",
          "informationSource",
          "informationTarget",
          "realization",
          "realizingActivityEdge",
          "realizingConnector",
          "realizingMessage");

  /** Behaviors (UML clause 13); a behavior's name is optional, but not an activity's. */
  static final Set<String> BEHAVIORS =
      Set.of(
          "Activity",
          "StateMachine",
          "ProtocolStateMachine",
          "Interaction",
          "OpaqueBehavior",
          "FunctionBehavior");

  /** Events (UML clause 13), packaged elements that triggers name. */
  static final Set<String> EVENTS =
      Set.of("SignalEvent", "CallEvent", "AnyReceiveEvent", "ChangeEvent", "TimeEvent");

  static final Set<String> CONSTRAINTS =
      Set.of(
          "Constraint",
          "IntervalConstraint",
          "TimeConstraint",
          "DurationConstraint",
          "InteractionConstraint");
  static final Set<String> OBSERVATIONS = Set.of("TimeObservation", "DurationObservation");

  static final Set<String> CONTAINERS = Set.of("Model", "Package", "Profile");
  static final Set<String> CLASSIFIERS =
      Set.of(
          "Class",
          "Interface",
          "Component",
          "Actor",
          "UseCase",
          "Node",
          "Device",
          "ExecutionEnvironment",
          "Artifact",
          "DeploymentSpecification",
          "InformationItem",
          "Signal",
          "Collaboration",
          "AssociationClass");
  static final Set<String> DEPLOYMENT_TARGETS = Set.of("Node", "Device", "ExecutionEnvironment");
  static final Set<String> ACTIONS =
      union(
          Set.of(
              "OpaqueAction",
              "CallBehaviorAction",
              "CallOperationAction",
              "StructuredActivityNode",
              "ConditionalNode",
              "LoopNode",
              "SequenceNode",
              "ExpansionRegion",
              "ReadLinkObjectEndQualifierAction"),
          Set.of(
              "AcceptEventAction",
              "AcceptCallAction",
              "ReplyAction",
              "UnmarshallAction",
              "SendSignalAction",
              "BroadcastSignalAction",
              "SendObjectAction",
              "CreateObjectAction",
              "DestroyObjectAction",
              "ReadSelfAction",
              "ReadExtentAction",
              "ReadIsClassifiedObjectAction",
              "ReclassifyObjectAction",
              "ReduceAction",
              "RaiseExceptionAction",
              "StartClassifierBehaviorAction",
              "StartObjectBehaviorAction",
              "TestIdentityAction",
              "ValueSpecificationAction",
              "ReadStructuralFeatureAction",
              "AddStructuralFeatureValueAction",
              "RemoveStructuralFeatureValueAction",
              "ClearStructuralFeatureAction",
              "ReadVariableAction",
              "AddVariableValueAction",
              "RemoveVariableValueAction",
              "ClearVariableAction",
              "ReadLinkAction",
              "CreateLinkAction",
              "CreateLinkObjectAction",
              "DestroyLinkAction",
              "ClearAssociationAction",
              "ReadLinkObjectEndAction"));
  static final Set<String> CONTROL_NODES =
      Set.of(
          "InitialNode",
          "ActivityFinalNode",
          "FlowFinalNode",
          "DecisionNode",
          "MergeNode",
          "ForkNode",
          "JoinNode");
  static final Set<String> PINS = Set.of("InputPin", "OutputPin", "ValuePin", "ActionInputPin");
  static final Set<String> OBJECT_NODES =
      union(
          Set.of("CentralBufferNode", "DataStoreNode", "ActivityParameterNode", "ExpansionNode"),
          PINS);
  static final Set<String> ACTIVITY_NODES = union(ACTIONS, CONTROL_NODES, OBJECT_NODES);
  static final Set<String> LANE_KINDS =
      Set.of("Class", "Component", "InstanceSpecification", "Actor");
  static final Set<String> VERTICES =
      Set.of("State", "FinalState", "Pseudostate", "ConnectionPointReference");
  static final Set<String> SUBJECTS = Set.of("Class", "Component");
  static final Set<String> FRAGMENTS =
      Set.of(
          "Message",
          "CombinedFragment",
          "ConsiderIgnoreFragment",
          "InteractionUse",
          "PartDecomposition",
          "StateInvariant",
          "Continuation",
          "ActionExecutionSpecification",
          "BehaviorExecutionSpecification");
  static final Set<String> RELATIONSHIPS =
      Set.of(
          "Generalization",
          "InterfaceRealization",
          "Dependency",
          "Association",
          "Usage",
          "Connector",
          "Include",
          "Extend",
          "PackageImport",
          "PackageMerge",
          "ElementImport",
          "ProfileApplication",
          "Extension",
          "Deployment",
          "Manifestation",
          "CommunicationPath",
          "ControlFlow",
          "ObjectFlow",
          "Transition",
          "ProtocolTransition",
          "ProtocolConformance",
          "Message",
          "Link",
          "Abstraction",
          "Realization",
          "Substitution",
          "ComponentRealization",
          "InformationFlow");
  static final Set<String> UNNAMED =
      Set.of(
          "Generalization",
          "InterfaceRealization",
          "StereotypeApplication",
          "PackageImport",
          "PackageMerge",
          "ElementImport",
          "ProfileApplication",
          "Deployment",
          "Manifestation",
          "Slot",
          "Comment",
          "TemplateSignature",
          "TemplateParameter",
          "ClassifierTemplateParameter",
          "OperationTemplateParameter",
          "ConnectableElementTemplateParameter",
          "TemplateBinding",
          "TemplateParameterSubstitution",
          "ProtocolConformance",
          "ExceptionHandler",
          "Clause");

  /** Every kind a stereotype may extend: all but profiles, stereotypes and applications. */
  static final Set<String> STEREOTYPABLE =
      without(ALL, "Profile", "Stereotype", "StereotypeApplication");

  static int ordinal(String kind) {
    int i = ORDER.indexOf(kind);
    return i < 0 ? ORDER.size() : i;
  }

  /**
   * The kind an ordered member is ordered among: messages and fragments share one order, and so do
   * value specifications, template parameters and the pins of an action.
   */
  static int group(String kind) {
    if (VALUES.contains(kind)) return ordinal("LiteralBoolean");
    if (kind.endsWith("TemplateParameter")) return ordinal("TemplateParameter");
    if (PINS.contains(kind)) return ordinal("InputPin");
    return FRAGMENTS.contains(kind) ? ordinal("Message") : ordinal(kind);
  }

  static boolean hasName(String kind) {
    return !UNNAMED.contains(kind);
  }

  static boolean requiresName(String kind) {
    return hasName(kind)
        && !RELATIONSHIPS.contains(kind)
        && !CONTROL_NODES.contains(kind)
        && !PINS.contains(kind)
        && !VALUES.contains(kind)
        && !CONSTRAINTS.contains(kind)
        && !OBSERVATIONS.contains(kind)
        && !TEMPLATES.contains(kind)
        && !EVENTS.contains(kind)
        && !Set.of(
                "GeneralizationSet",
                "ParameterSet",
                "CollaborationUse",
                "OpaqueBehavior",
                "FunctionBehavior",
                "Trigger")
            .contains(kind)
        && !Set.of(
                "Region",
                "FinalState",
                "Pseudostate",
                "ConnectionPointReference",
                "Lifeline",
                "InstanceSpecification",
                "CombinedFragment",
                "ConsiderIgnoreFragment",
                "InteractionOperand",
                "InteractionUse",
                "PartDecomposition",
                "StateInvariant",
                "Continuation",
                "ActionExecutionSpecification",
                "BehaviorExecutionSpecification",
                "Gate",
                "GeneralOrdering",
                "ActivityParameterNode",
                "ExpansionNode",
                "InterruptibleActivityRegion",
                "Variable")
            .contains(kind);
  }

  @SafeVarargs
  private static Set<String> union(Set<String>... sets) {
    var out = new HashSet<String>();
    for (var s : sets) out.addAll(s);
    return Set.copyOf(out);
  }

  private static Set<String> without(Set<String> all, String... removed) {
    var out = new HashSet<>(all);
    out.removeAll(List.of(removed));
    return Set.copyOf(out);
  }
}
