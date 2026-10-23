package dev.architect.model;

import java.util.*;

/** A semantic model element of native format version 1. Instances are immutable values. */
public sealed interface Element
    permits UmlModel,
        UmlPackage,
        UmlClass,
        UmlInterface,
        UmlPrimitiveType,
        UmlComponent,
        UmlAttribute,
        UmlOperation,
        UmlParameter,
        UmlPort,
        Generalization,
        InterfaceRealization,
        Dependency,
        Association,
        Usage,
        Connector,
        UmlActor,
        UmlUseCase,
        ExtensionPoint,
        Include,
        Extend,
        UmlProfile,
        UmlStereotype,
        StereotypeApplication,
        PackageImport,
        PackageMerge,
        UmlNode,
        UmlDevice,
        UmlExecutionEnvironment,
        UmlArtifact,
        Deployment,
        Manifestation,
        CommunicationPath,
        UmlActivity,
        ActivityPartition,
        OpaqueAction,
        CallBehaviorAction,
        ControlNode,
        ObjectNode,
        ActivityEdge,
        UmlStateMachine,
        Region,
        UmlState,
        FinalState,
        Pseudostate,
        Transition,
        UmlInteraction,
        Lifeline,
        Message,
        CombinedFragment,
        InteractionOperand {
  UUID id();

  ElementKind kind();

  /** The single semantic owner; null only for the {@link UmlModel} root. */
  UUID ownerId();

  String documentation();

  Extensions extensions();

  /** Display label: the name, or the kind for unnamed relationships. */
  String label();

  /** Non-owner references held by this element, in schema order. Null references omitted. */
  default List<Reference> references() {
    return List.of();
  }

  /** A typed reference from a field of an element to another element. */
  record Reference(String field, UUID targetId) {}

  /** Elements that hold an owner-local order key. */
  sealed interface Ordered
      permits UmlAttribute,
          UmlOperation,
          UmlParameter,
          Message,
          CombinedFragment,
          InteractionOperand {
    OrderKey order();
  }

  static void requireValues(Object... values) {
    for (var value : values) Objects.requireNonNull(value);
  }
}
