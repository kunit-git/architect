package dev.architect.desktop;

import dev.architect.model.*;
import java.util.*;

/**
 * Palette tools. Node tools create an element and its view where the user clicks; the port tool
 * creates a port of the component clicked, on its boundary. Relationship tools create a
 * relationship and its edge from the pressed node to the released node. Aggregation and composition
 * are associations whose source end (the whole) has shared or composite aggregation. A usage makes
 * the source require the target interface; a connector joins ports and parts inside a component. On
 * use case diagrams a component or class acts as the subject: a use case created inside its shape
 * is owned by it; include and extend run from the including or extending use case. On package
 * diagrams an element created inside a package's shape is owned by that package; package import,
 * access (a private import) and merge run from the importing or receiving package. On deployment
 * diagrams a node, device or execution environment created inside a node's shape is nested in it,
 * and an artifact created there is deployed to it; deployment and manifestation run from the
 * artifact. On activity diagrams an activity node or partition created inside an activity's shape
 * belongs to that activity (elsewhere to the diagram's activity, if it is owned by one), a node
 * created inside a partition's shape is in that partition, and a partition created inside a
 * partition is its subpartition; control and object flows run between nodes of one activity. On
 * state machine diagrams a region created inside a state's or state machine's shape belongs to it;
 * a state, final state or pseudostate created inside a region's shape belongs to that region, and
 * inside a state's or state machine's shape to its first region (created if needed); transitions
 * run between vertices of one state machine and belong to the innermost region containing both.
 * Each pseudostate tool presets the pseudostate's kind. On sequence diagrams a lifeline belongs to
 * the diagram's interaction, and messages and combined fragments go where they are drawn: among the
 * fragments of the innermost operand band at that height, after the ones above it (ADR 0008 §11).
 * Each message tool presets the message sort, each fragment tool the interaction operator. On
 * object diagrams objects may be anonymous; a link run between two objects is an instance of the
 * association between their classifiers when exactly one such association exists (ADR 0008 §13).
 */
enum DiagramTool {
  SELECT("Select", null),
  PACKAGE("Package", ElementKind.PACKAGE),
  CLASS("Class", ElementKind.CLASS),
  INTERFACE("Interface", ElementKind.INTERFACE),
  PRIMITIVE_TYPE("Primitive type", ElementKind.PRIMITIVE_TYPE),
  DATA_TYPE("Data type", ElementKind.DATA_TYPE),
  COMPONENT("Component", ElementKind.COMPONENT),
  PORT("Port", ElementKind.PORT),
  GENERALIZATION("Generalization", ElementKind.GENERALIZATION),
  REALIZATION("Interface realization", ElementKind.INTERFACE_REALIZATION),
  DEPENDENCY("Dependency", ElementKind.DEPENDENCY),
  USAGE("Usage (requires)", ElementKind.USAGE),
  CONNECTOR("Connector", ElementKind.CONNECTOR),
  ACTOR("Actor", ElementKind.ACTOR),
  USE_CASE("Use case", ElementKind.USE_CASE),
  INCLUDE("Include", ElementKind.INCLUDE),
  EXTEND("Extend", ElementKind.EXTEND),
  PACKAGE_IMPORT("Package import", ElementKind.PACKAGE_IMPORT),
  PACKAGE_ACCESS("Package access (private import)", ElementKind.PACKAGE_IMPORT),
  PACKAGE_MERGE("Package merge", ElementKind.PACKAGE_MERGE),
  NODE("Node", ElementKind.NODE),
  DEVICE("Device", ElementKind.DEVICE),
  EXECUTION_ENVIRONMENT("Execution environment", ElementKind.EXECUTION_ENVIRONMENT),
  ARTIFACT("Artifact", ElementKind.ARTIFACT),
  COMMUNICATION_PATH("Communication path", ElementKind.COMMUNICATION_PATH),
  DEPLOYMENT("Deployment", ElementKind.DEPLOYMENT),
  MANIFESTATION("Manifestation", ElementKind.MANIFESTATION),
  ACTIVITY("Activity", ElementKind.ACTIVITY),
  ACTION("Action", ElementKind.OPAQUE_ACTION),
  CALL_BEHAVIOR_ACTION("Call behavior action", ElementKind.CALL_BEHAVIOR_ACTION),
  CALL_OPERATION_ACTION("Call operation action", ElementKind.CALL_OPERATION_ACTION),
  INITIAL_NODE("Initial node", ElementKind.INITIAL_NODE),
  ACTIVITY_FINAL_NODE("Activity final node", ElementKind.ACTIVITY_FINAL_NODE),
  FLOW_FINAL_NODE("Flow final node", ElementKind.FLOW_FINAL_NODE),
  DECISION_NODE("Decision node", ElementKind.DECISION_NODE),
  MERGE_NODE("Merge node", ElementKind.MERGE_NODE),
  FORK_NODE("Fork node", ElementKind.FORK_NODE),
  JOIN_NODE("Join node", ElementKind.JOIN_NODE),
  OBJECT_NODE("Object node", ElementKind.CENTRAL_BUFFER_NODE),
  DATA_STORE("Data store", ElementKind.DATA_STORE_NODE),
  CONTROL_FLOW("Control flow", ElementKind.CONTROL_FLOW),
  OBJECT_FLOW("Object flow", ElementKind.OBJECT_FLOW),
  STATE_MACHINE("State machine", ElementKind.STATE_MACHINE),
  REGION("Region", ElementKind.REGION),
  STATE("State", ElementKind.STATE),
  FINAL_STATE("Final state", ElementKind.FINAL_STATE),
  INITIAL_PSEUDOSTATE("Initial pseudostate", ElementKind.PSEUDOSTATE),
  CHOICE("Choice", ElementKind.PSEUDOSTATE),
  JUNCTION("Junction", ElementKind.PSEUDOSTATE),
  FORK("Fork", ElementKind.PSEUDOSTATE),
  JOIN("Join", ElementKind.PSEUDOSTATE),
  SHALLOW_HISTORY("Shallow history", ElementKind.PSEUDOSTATE),
  DEEP_HISTORY("Deep history", ElementKind.PSEUDOSTATE),
  TERMINATE("Terminate", ElementKind.PSEUDOSTATE),
  TRANSITION("Transition", ElementKind.TRANSITION),
  INTERACTION("Interaction", ElementKind.INTERACTION),
  LIFELINE("Lifeline", ElementKind.LIFELINE),
  ALT("Alt fragment", ElementKind.COMBINED_FRAGMENT),
  OPT("Opt fragment", ElementKind.COMBINED_FRAGMENT),
  LOOP("Loop fragment", ElementKind.COMBINED_FRAGMENT),
  PAR("Par fragment", ElementKind.COMBINED_FRAGMENT),
  BREAK("Break fragment", ElementKind.COMBINED_FRAGMENT),
  SYNCH_MESSAGE("Synchronous message", ElementKind.MESSAGE),
  ASYNCH_MESSAGE("Asynchronous message", ElementKind.MESSAGE),
  REPLY_MESSAGE("Reply message", ElementKind.MESSAGE),
  CREATE_MESSAGE("Create message", ElementKind.MESSAGE),
  DELETE_MESSAGE("Delete message", ElementKind.MESSAGE),
  ASSOCIATION("Association", ElementKind.ASSOCIATION),
  AGGREGATION("Aggregation", ElementKind.ASSOCIATION),
  COMPOSITION("Composition", ElementKind.ASSOCIATION),
  OBJECT("Object", ElementKind.INSTANCE_SPECIFICATION),
  LINK("Link", ElementKind.LINK);

  final String label;
  final ElementKind kind;

  DiagramTool(String label, ElementKind kind) {
    this.label = label;
    this.kind = kind;
  }

  boolean createsNode() {
    return kind != null && !kind.isRelationship();
  }

  boolean createsEdge() {
    return kind != null && kind.isRelationship();
  }

  /** The tools offered for a diagram kind, in palette order. */
  static List<DiagramTool> palette(DiagramKind kind) {
    return switch (kind) {
      case CLASS_DIAGRAM ->
          List.of(
              SELECT,
              PACKAGE,
              CLASS,
              INTERFACE,
              PRIMITIVE_TYPE,
              DATA_TYPE,
              GENERALIZATION,
              REALIZATION,
              ASSOCIATION,
              AGGREGATION,
              COMPOSITION,
              DEPENDENCY,
              USAGE);
      case COMPONENT_DIAGRAM ->
          List.of(
              SELECT,
              PACKAGE,
              COMPONENT,
              PORT,
              INTERFACE,
              CLASS,
              REALIZATION,
              USAGE,
              CONNECTOR,
              DEPENDENCY,
              ASSOCIATION,
              GENERALIZATION);
      case USE_CASE_DIAGRAM ->
          List.of(
              SELECT,
              ACTOR,
              USE_CASE,
              COMPONENT,
              PACKAGE,
              ASSOCIATION,
              INCLUDE,
              EXTEND,
              GENERALIZATION,
              DEPENDENCY);
      case PACKAGE_DIAGRAM ->
          List.of(
              SELECT,
              PACKAGE,
              CLASS,
              INTERFACE,
              COMPONENT,
              PACKAGE_IMPORT,
              PACKAGE_ACCESS,
              PACKAGE_MERGE,
              DEPENDENCY);
      case DEPLOYMENT_DIAGRAM ->
          List.of(
              SELECT,
              NODE,
              DEVICE,
              EXECUTION_ENVIRONMENT,
              ARTIFACT,
              COMPONENT,
              COMMUNICATION_PATH,
              DEPLOYMENT,
              MANIFESTATION,
              DEPENDENCY,
              GENERALIZATION);
      case ACTIVITY_DIAGRAM ->
          List.of(
              SELECT,
              OBJECT,
              CLASS,
              COMPONENT,
              ACTOR,
              ACTIVITY,
              ACTION,
              CALL_BEHAVIOR_ACTION,
              CALL_OPERATION_ACTION,
              INITIAL_NODE,
              ACTIVITY_FINAL_NODE,
              FLOW_FINAL_NODE,
              DECISION_NODE,
              MERGE_NODE,
              FORK_NODE,
              JOIN_NODE,
              OBJECT_NODE,
              DATA_STORE,
              CONTROL_FLOW,
              OBJECT_FLOW);
      case STATE_MACHINE_DIAGRAM ->
          List.of(
              SELECT,
              STATE_MACHINE,
              REGION,
              STATE,
              FINAL_STATE,
              INITIAL_PSEUDOSTATE,
              CHOICE,
              JUNCTION,
              FORK,
              JOIN,
              SHALLOW_HISTORY,
              DEEP_HISTORY,
              TERMINATE,
              TRANSITION);
      case SEQUENCE_DIAGRAM ->
          List.of(
              SELECT,
              LIFELINE,
              ALT,
              OPT,
              LOOP,
              PAR,
              BREAK,
              SYNCH_MESSAGE,
              ASYNCH_MESSAGE,
              REPLY_MESSAGE,
              CREATE_MESSAGE,
              DELETE_MESSAGE);
      case OBJECT_DIAGRAM -> List.of(SELECT, OBJECT, CLASS, PACKAGE, LINK, DEPENDENCY);
    };
  }

  /**
   * Properties a node tool presets on the element it creates: a pseudostate's kind, a combined
   * fragment's operator.
   */
  Map<String, Object> nodeProperties() {
    var operator =
        switch (this) {
          case ALT -> InteractionOperator.ALT;
          case OPT -> InteractionOperator.OPT;
          case LOOP -> InteractionOperator.LOOP;
          case PAR -> InteractionOperator.PAR;
          case BREAK -> InteractionOperator.BREAK;
          default -> null;
        };
    if (operator != null) return Map.of("interactionOperator", operator);
    var kind =
        switch (this) {
          case INITIAL_PSEUDOSTATE -> PseudostateKind.INITIAL;
          case CHOICE -> PseudostateKind.CHOICE;
          case JUNCTION -> PseudostateKind.JUNCTION;
          case FORK -> PseudostateKind.FORK;
          case JOIN -> PseudostateKind.JOIN;
          case SHALLOW_HISTORY -> PseudostateKind.SHALLOW_HISTORY;
          case DEEP_HISTORY -> PseudostateKind.DEEP_HISTORY;
          case TERMINATE -> PseudostateKind.TERMINATE;
          default -> null;
        };
    return kind == null ? Map.of() : Map.of("pseudostateKind", kind);
  }

  /** The sort of message a message tool creates; null for other tools. */
  MessageSort messageSort() {
    return switch (this) {
      case SYNCH_MESSAGE -> MessageSort.SYNCH_CALL;
      case ASYNCH_MESSAGE -> MessageSort.ASYNCH_CALL;
      case REPLY_MESSAGE -> MessageSort.REPLY;
      case CREATE_MESSAGE -> MessageSort.CREATE_MESSAGE;
      case DELETE_MESSAGE -> MessageSort.DELETE_MESSAGE;
      default -> null;
    };
  }

  /**
   * Properties of a relationship created from {@code source}, its owner (ADR 0009), to {@code
   * target}; a message also needs its {@code enclosingId}.
   */
  Map<String, Object> relationshipProperties(UUID source, UUID target) {
    var properties = new LinkedHashMap<String, Object>();
    switch (this) {
      case GENERALIZATION -> properties.put("generalId", target);
      case REALIZATION -> properties.put("contractId", target);
      case USAGE -> properties.put("supplierId", target);
      case INCLUDE -> properties.put("additionId", target);
      case EXTEND -> properties.put("extendedCaseId", target);
      case PACKAGE_IMPORT -> properties.put("importedPackageId", target);
      case PACKAGE_ACCESS -> {
        properties.put("importedPackageId", target);
        properties.put("visibility", Visibility.PRIVATE);
      }
      case PACKAGE_MERGE -> properties.put("mergedPackageId", target);
      case DEPLOYMENT -> properties.put("locationId", target);
      case MANIFESTATION -> properties.put("utilizedElementId", target);
      case CONNECTOR, COMMUNICATION_PATH, CONTROL_FLOW, OBJECT_FLOW, TRANSITION, LINK ->
          properties.put("targetId", target);
      case SYNCH_MESSAGE, ASYNCH_MESSAGE, REPLY_MESSAGE, CREATE_MESSAGE, DELETE_MESSAGE -> {
        properties.put("targetId", target);
        properties.put("messageSort", messageSort());
      }
      case DEPENDENCY -> properties.put("supplierId", target);
      case ASSOCIATION, AGGREGATION, COMPOSITION -> {
        properties.put("ends[0].typeId", source);
        properties.put("ends[1].typeId", target);
        if (this == AGGREGATION) properties.put("ends[0].aggregation", Aggregation.SHARED);
        if (this == COMPOSITION) properties.put("ends[0].aggregation", Aggregation.COMPOSITE);
      }
      default -> throw new IllegalStateException(this + " creates no relationship");
    }
    return properties;
  }
}
