package dev.architect.model;

import static dev.architect.model.ElementKind.*;

import java.util.*;

/**
 * The supported UML subset's structural rules: which kinds may own which, which kinds a reference
 * may target, which elements diagrams may show, and the value rules for names and text. The
 * validator and the command engine both use these rules, so a model produced by commands and a
 * model checked after a Git merge are judged identically.
 */
public final class UmlRules {
  public static final Set<ElementKind> CONTAINERS =
      Collections.unmodifiableSet(EnumSet.of(MODEL, PACKAGE));

  /** Kinds that may type attributes, operation results and parameters. */
  public static final Set<ElementKind> TYPES =
      Collections.unmodifiableSet(EnumSet.of(CLASS, INTERFACE, COMPONENT, PRIMITIVE_TYPE));

  /** Classifiers with structure: types of ports; owners of members. */
  public static final Set<ElementKind> STRUCTURED =
      Collections.unmodifiableSet(EnumSet.of(CLASS, INTERFACE, COMPONENT));

  /**
   * Classifiers that may be generalized and may type association ends: the structured classifiers
   * plus actors, use cases, nodes and artifacts (ADR 0008).
   */
  public static final Set<ElementKind> CLASSIFIERS =
      Collections.unmodifiableSet(
          EnumSet.of(
              CLASS,
              INTERFACE,
              COMPONENT,
              ACTOR,
              USE_CASE,
              NODE,
              DEVICE,
              EXECUTION_ENVIRONMENT,
              ARTIFACT));

  /**
   * Deployment targets: nodes, devices and execution environments, which may nest each other, own
   * deployments and be joined by communication paths (ADR 0008 §8).
   */
  public static final Set<ElementKind> DEPLOYMENT_TARGETS =
      Collections.unmodifiableSet(EnumSet.of(NODE, DEVICE, EXECUTION_ENVIRONMENT));

  /** Elements an artifact may manifest: packageable elements of the supported subset. */
  public static final Set<ElementKind> MANIFESTABLE =
      Collections.unmodifiableSet(EnumSet.of(PACKAGE, CLASS, INTERFACE, PRIMITIVE_TYPE, COMPONENT));

  /** Actions of an activity (ADR 0008 §9). */
  public static final Set<ElementKind> ACTIONS =
      Collections.unmodifiableSet(EnumSet.of(OPAQUE_ACTION, CALL_BEHAVIOR_ACTION));

  /** Control nodes of an activity: initial, final, decision, merge, fork and join nodes. */
  public static final Set<ElementKind> CONTROL_NODES =
      Collections.unmodifiableSet(
          EnumSet.of(
              INITIAL_NODE,
              ACTIVITY_FINAL_NODE,
              FLOW_FINAL_NODE,
              DECISION_NODE,
              MERGE_NODE,
              FORK_NODE,
              JOIN_NODE));

  /** Object nodes of an activity: central buffer and data store nodes. */
  public static final Set<ElementKind> OBJECT_NODES =
      Collections.unmodifiableSet(EnumSet.of(CENTRAL_BUFFER_NODE, DATA_STORE_NODE));

  /**
   * Activity nodes: actions, control nodes and object nodes. They are owned by an activity, may be
   * in one of its partitions, and are the ends of control and object flows.
   */
  public static final Set<ElementKind> ACTIVITY_NODES;

  static {
    var nodes = EnumSet.copyOf(ACTIONS);
    nodes.addAll(CONTROL_NODES);
    nodes.addAll(OBJECT_NODES);
    ACTIVITY_NODES = Collections.unmodifiableSet(nodes);
  }

  /**
   * Vertices of a state machine: states, final states and pseudostates. They are owned by a region
   * and are the ends of transitions (ADR 0008 §10).
   */
  public static final Set<ElementKind> VERTICES =
      Collections.unmodifiableSet(EnumSet.of(STATE, FINAL_STATE, PSEUDOSTATE));

  /**
   * Fragments of an interaction or interaction operand: messages and combined fragments. They are
   * ordered together, as UML's {@code Interaction::fragment} (ADR 0008 §11).
   */
  public static final Set<ElementKind> FRAGMENTS =
      Collections.unmodifiableSet(EnumSet.of(MESSAGE, COMBINED_FRAGMENT));

  /** Kinds that may type a lifeline: the classifiers whose instances take part in interactions. */
  public static final Set<ElementKind> LIFELINE_TYPES =
      Collections.unmodifiableSet(
          EnumSet.of(
              CLASS, INTERFACE, COMPONENT, ACTOR, NODE, DEVICE, EXECUTION_ENVIRONMENT, ARTIFACT));

  /** Classifiers that may be the subject of the use cases they own. */
  public static final Set<ElementKind> SUBJECTS =
      Collections.unmodifiableSet(EnumSet.of(CLASS, COMPONENT));

  public static final Set<ElementKind> DEPENDENCY_ENDS =
      Collections.unmodifiableSet(
          EnumSet.of(
              PACKAGE,
              CLASS,
              INTERFACE,
              PRIMITIVE_TYPE,
              COMPONENT,
              ATTRIBUTE,
              OPERATION,
              PORT,
              ACTOR,
              USE_CASE,
              NODE,
              DEVICE,
              EXECUTION_ENVIRONMENT,
              ARTIFACT,
              ACTIVITY,
              STATE_MACHINE,
              INTERACTION));

  /** Kinds a connector may connect: parts (owned components) and ports. */
  public static final Set<ElementKind> CONNECTABLE =
      Collections.unmodifiableSet(EnumSet.of(COMPONENT, PORT));

  /** Element kinds that a node view may show. Relationships are shown by edge views. */
  public static final Set<ElementKind> NODE_ELEMENTS;

  static {
    var kinds =
        EnumSet.of(
            PACKAGE,
            CLASS,
            INTERFACE,
            PRIMITIVE_TYPE,
            COMPONENT,
            PORT,
            ACTOR,
            USE_CASE,
            NODE,
            DEVICE,
            EXECUTION_ENVIRONMENT,
            ARTIFACT,
            ACTIVITY,
            ACTIVITY_PARTITION,
            STATE_MACHINE,
            REGION,
            INTERACTION,
            LIFELINE,
            COMBINED_FRAGMENT);
    kinds.addAll(ACTIVITY_NODES);
    kinds.addAll(VERTICES);
    NODE_ELEMENTS = Collections.unmodifiableSet(kinds);
  }

  /**
   * Kinds a stereotype may extend (its metaclasses): every kind except profile content and
   * stereotype applications themselves (ADR 0008).
   */
  public static final Set<ElementKind> STEREOTYPABLE =
      Collections.unmodifiableSet(
          EnumSet.complementOf(EnumSet.of(PROFILE, STEREOTYPE, STEREOTYPE_APPLICATION)));

  public static final Set<ElementKind> DIAGRAM_OWNERS =
      Collections.unmodifiableSet(
          EnumSet.of(MODEL, PACKAGE, CLASS, COMPONENT, ACTIVITY, STATE_MACHINE, INTERACTION));

  private static final Map<ElementKind, Set<ElementKind>> OWNERS = new EnumMap<>(ElementKind.class);

  static {
    OWNERS.put(MODEL, EnumSet.noneOf(ElementKind.class));
    OWNERS.put(PACKAGE, CONTAINERS);
    OWNERS.put(CLASS, EnumSet.of(MODEL, PACKAGE, COMPONENT));
    OWNERS.put(INTERFACE, EnumSet.of(MODEL, PACKAGE, COMPONENT));
    OWNERS.put(PRIMITIVE_TYPE, CONTAINERS);
    OWNERS.put(COMPONENT, EnumSet.of(MODEL, PACKAGE, COMPONENT));
    OWNERS.put(ATTRIBUTE, EnumSet.of(CLASS, INTERFACE, STEREOTYPE));
    OWNERS.put(OPERATION, EnumSet.of(CLASS, INTERFACE));
    OWNERS.put(PARAMETER, EnumSet.of(OPERATION));
    OWNERS.put(PORT, EnumSet.of(COMPONENT));
    OWNERS.put(GENERALIZATION, CLASSIFIERS);
    OWNERS.put(INTERFACE_REALIZATION, EnumSet.of(CLASS, COMPONENT));
    OWNERS.put(DEPENDENCY, CONTAINERS);
    OWNERS.put(ASSOCIATION, CONTAINERS);
    OWNERS.put(USAGE, EnumSet.of(CLASS, COMPONENT));
    OWNERS.put(CONNECTOR, EnumSet.of(COMPONENT));
    OWNERS.put(ACTOR, CONTAINERS);
    OWNERS.put(USE_CASE, EnumSet.of(MODEL, PACKAGE, CLASS, COMPONENT));
    OWNERS.put(EXTENSION_POINT, EnumSet.of(USE_CASE));
    OWNERS.put(INCLUDE, EnumSet.of(USE_CASE));
    OWNERS.put(EXTEND, EnumSet.of(USE_CASE));
    OWNERS.put(PROFILE, CONTAINERS);
    OWNERS.put(STEREOTYPE, EnumSet.of(PROFILE));
    OWNERS.put(STEREOTYPE_APPLICATION, STEREOTYPABLE);
    OWNERS.put(PACKAGE_IMPORT, CONTAINERS);
    OWNERS.put(PACKAGE_MERGE, CONTAINERS);
    var nodeOwners = EnumSet.of(MODEL, PACKAGE, NODE, DEVICE, EXECUTION_ENVIRONMENT);
    OWNERS.put(NODE, nodeOwners);
    OWNERS.put(DEVICE, nodeOwners);
    OWNERS.put(EXECUTION_ENVIRONMENT, nodeOwners);
    OWNERS.put(ARTIFACT, CONTAINERS);
    OWNERS.put(DEPLOYMENT, DEPLOYMENT_TARGETS);
    OWNERS.put(MANIFESTATION, EnumSet.of(ARTIFACT));
    OWNERS.put(COMMUNICATION_PATH, CONTAINERS);
    OWNERS.put(ACTIVITY, EnumSet.of(MODEL, PACKAGE, CLASS, COMPONENT, USE_CASE));
    OWNERS.put(ACTIVITY_PARTITION, EnumSet.of(ACTIVITY, ACTIVITY_PARTITION));
    for (var kind : ACTIVITY_NODES) OWNERS.put(kind, EnumSet.of(ACTIVITY));
    OWNERS.put(CONTROL_FLOW, EnumSet.of(ACTIVITY));
    OWNERS.put(OBJECT_FLOW, EnumSet.of(ACTIVITY));
    OWNERS.put(STATE_MACHINE, EnumSet.of(MODEL, PACKAGE, CLASS, COMPONENT, USE_CASE));
    OWNERS.put(REGION, EnumSet.of(STATE_MACHINE, STATE));
    for (var kind : VERTICES) OWNERS.put(kind, EnumSet.of(REGION));
    OWNERS.put(TRANSITION, EnumSet.of(REGION));
    OWNERS.put(INTERACTION, EnumSet.of(MODEL, PACKAGE, CLASS, COMPONENT, USE_CASE));
    OWNERS.put(LIFELINE, EnumSet.of(INTERACTION));
    for (var kind : FRAGMENTS) OWNERS.put(kind, EnumSet.of(INTERACTION, INTERACTION_OPERAND));
    OWNERS.put(INTERACTION_OPERAND, EnumSet.of(COMBINED_FRAGMENT));
    OWNERS.replaceAll((k, v) -> Collections.unmodifiableSet(EnumSet.copyOf(v)));
  }

  private UmlRules() {}

  /** Kinds that may own an element of {@code kind}; empty for the model root. */
  public static Set<ElementKind> allowedOwners(ElementKind kind) {
    return OWNERS.get(kind);
  }

  public static boolean canOwn(ElementKind owner, ElementKind child) {
    return OWNERS.get(child).contains(owner);
  }

  /**
   * Kinds that reference {@code field} of an element of {@code kind} may target. A generalization's
   * target must have its owner's kind, and a tag definition (an attribute of a stereotype) is typed
   * by primitive types only, so {@code ownerKind} is needed for them; when the owner is unknown
   * every kind is accepted (the missing owner is reported separately).
   */
  public static Set<ElementKind> referenceTargets(
      ElementKind kind, String field, ElementKind ownerKind) {
    return switch (kind) {
      case PORT -> STRUCTURED;
      case ASSOCIATION -> CLASSIFIERS;
      case GENERALIZATION ->
          ownerKind == null ? EnumSet.allOf(ElementKind.class) : EnumSet.of(ownerKind);
      case INTERFACE_REALIZATION, USAGE -> EnumSet.of(INTERFACE);
      case CONNECTOR -> CONNECTABLE;
      case INCLUDE -> EnumSet.of(USE_CASE);
      case PACKAGE_IMPORT, PACKAGE_MERGE -> EnumSet.of(PACKAGE);
      case DEPLOYMENT -> EnumSet.of(ARTIFACT);
      case MANIFESTATION -> MANIFESTABLE;
      case COMMUNICATION_PATH -> DEPLOYMENT_TARGETS;
      case CONTROL_FLOW, OBJECT_FLOW -> ACTIVITY_NODES;
      case TRANSITION -> VERTICES;
      case MESSAGE -> EnumSet.of(LIFELINE);
      case LIFELINE -> LIFELINE_TYPES;
      case CALL_BEHAVIOR_ACTION ->
          field.equals("behaviorId") ? EnumSet.of(ACTIVITY) : EnumSet.of(ACTIVITY_PARTITION);
      case CENTRAL_BUFFER_NODE, DATA_STORE_NODE ->
          field.equals("typeId") ? TYPES : EnumSet.of(ACTIVITY_PARTITION);
      case OPAQUE_ACTION,
          INITIAL_NODE,
          ACTIVITY_FINAL_NODE,
          FLOW_FINAL_NODE,
          DECISION_NODE,
          MERGE_NODE,
          FORK_NODE,
          JOIN_NODE ->
          EnumSet.of(ACTIVITY_PARTITION);
      case EXTEND ->
          field.equals("extensionPointId") ? EnumSet.of(EXTENSION_POINT) : EnumSet.of(USE_CASE);
      case DEPENDENCY -> DEPENDENCY_ENDS;
      case ATTRIBUTE -> ownerKind == STEREOTYPE ? EnumSet.of(PRIMITIVE_TYPE) : TYPES;
      case OPERATION, PARAMETER -> TYPES;
      case STEREOTYPE_APPLICATION ->
          field.equals("stereotypeId") ? EnumSet.of(STEREOTYPE) : EnumSet.of(ATTRIBUTE);
      default -> throw new IllegalArgumentException(kind.jsonName() + " has no reference " + field);
    };
  }

  /**
   * Attributes, operations, parameters, messages, combined fragments and interaction operands carry
   * an owner-local order key.
   */
  public static boolean isOrdered(ElementKind kind) {
    return kind == ATTRIBUTE
        || kind == OPERATION
        || kind == PARAMETER
        || kind == INTERACTION_OPERAND
        || FRAGMENTS.contains(kind);
  }

  /**
   * The kinds an ordered member of {@code kind} is ordered among: messages and combined fragments
   * share one order (ADR 0008 §11); every other ordered kind is ordered among its own kind.
   */
  public static Set<ElementKind> orderGroup(ElementKind kind) {
    return FRAGMENTS.contains(kind) ? FRAGMENTS : EnumSet.of(kind);
  }

  /**
   * Kinds whose {@code name} must be a non-blank name (relationships, control nodes, regions, final
   * states, pseudostates and lifelines may be unnamed).
   */
  public static boolean requiresName(ElementKind kind) {
    return hasName(kind)
        && !kind.isRelationship()
        && !CONTROL_NODES.contains(kind)
        && kind != REGION
        && kind != FINAL_STATE
        && kind != PSEUDOSTATE
        && kind != LIFELINE;
  }

  /**
   * Generalizations, interface realizations, usages, includes, extends, package imports and merges,
   * deployments, manifestations, stereotype applications, combined fragments and interaction
   * operands have no name at all.
   */
  public static boolean hasName(ElementKind kind) {
    return kind != GENERALIZATION
        && kind != INTERFACE_REALIZATION
        && kind != USAGE
        && kind != INCLUDE
        && kind != EXTEND
        && kind != STEREOTYPE_APPLICATION
        && kind != PACKAGE_IMPORT
        && kind != PACKAGE_MERGE
        && kind != DEPLOYMENT
        && kind != MANIFESTATION
        && kind != COMBINED_FRAGMENT
        && kind != INTERACTION_OPERAND;
  }

  /**
   * A stereotype's metaclasses: stereotypable kinds, as an immutable set. Throws
   * IllegalArgumentException for any other kind.
   */
  public static Set<ElementKind> checkMetaclasses(Set<ElementKind> metaclasses) {
    Objects.requireNonNull(metaclasses, "metaclasses");
    var out = EnumSet.noneOf(ElementKind.class);
    for (var kind : metaclasses) {
      if (!STEREOTYPABLE.contains(Objects.requireNonNull(kind, "metaclass")))
        throw new IllegalArgumentException(
            "A stereotype cannot extend " + kind.jsonName() + " elements");
      out.add(kind);
    }
    return Collections.unmodifiableSet(out);
  }

  /** The format's {@code name} type: non-blank, without control characters. */
  public static String checkName(String name) {
    Objects.requireNonNull(name, "name");
    if (name.isBlank()) throw new IllegalArgumentException("A name must not be blank");
    checkNoControl(name);
    return name;
  }

  /** A relationship or association-end name: empty means unnamed, otherwise a name. */
  public static String checkOptionalName(String name) {
    Objects.requireNonNull(name, "name");
    return name.isEmpty() ? name : checkName(name);
  }

  /** The format's {@code text} type: anything except CR and NUL (use LF line endings). */
  public static String checkText(String text) {
    Objects.requireNonNull(text, "text");
    if (text.indexOf('\r') >= 0 || text.indexOf('\0') >= 0)
      throw new IllegalArgumentException("Text must not contain CR or NUL (use LF line endings)");
    return text;
  }

  private static void checkNoControl(String value) {
    for (int i = 0; i < value.length(); i++) {
      char c = value.charAt(i);
      if (c < 0x20 || c == 0x7f)
        throw new IllegalArgumentException("A name must not contain control characters");
    }
  }

  /**
   * True when deleting {@code targetId} also deletes {@code source}: a relationship is deleted with
   * either of its ends, a stereotype application with its stereotype. Every other reference to a
   * deleted element is optional and is cleared instead.
   */
  public static boolean deletedWith(Element source, UUID targetId) {
    if (source instanceof StereotypeApplication a) return a.stereotypeId().equals(targetId);
    return source.kind().isRelationship() && relationshipEnds(source).contains(targetId);
  }

  /**
   * Relationships whose edge views may be drawn in either direction: associations, connectors and
   * communication paths have no inherent direction; every other relationship is drawn from source
   * to target.
   */
  public static boolean isUndirected(ElementKind kind) {
    return kind == ASSOCIATION || kind == CONNECTOR || kind == COMMUNICATION_PATH;
  }

  /**
   * The ends a relationship connects, as {source, target}: specific → general, implementer →
   * contract, client → supplier (dependencies and usages), association end 0 → end 1, connector
   * source → target, including → addition case, extension → extended case, importing → imported
   * package, receiving → merged package, deployed artifact → deployment target (the owner),
   * manifesting artifact → utilized element, communication path, activity edge, transition and
   * message source → target. Empty for non-relationships.
   */
  public static List<UUID> relationshipEnds(Element e) {
    return switch (e) {
      case Generalization g -> List.of(g.ownerId(), g.generalId());
      case InterfaceRealization r -> List.of(r.ownerId(), r.contractId());
      case Dependency d -> List.of(d.clientId(), d.supplierId());
      case Association a -> List.of(a.ends().get(0).typeId(), a.ends().get(1).typeId());
      case Usage u -> List.of(u.ownerId(), u.supplierId());
      case Connector c -> List.of(c.sourceId(), c.targetId());
      case Include i -> List.of(i.ownerId(), i.additionId());
      case Extend x -> List.of(x.ownerId(), x.extendedCaseId());
      case PackageImport i -> List.of(i.ownerId(), i.importedPackageId());
      case PackageMerge m -> List.of(m.ownerId(), m.mergedPackageId());
      case Deployment d -> List.of(d.deployedArtifactId(), d.ownerId());
      case Manifestation m -> List.of(m.ownerId(), m.utilizedElementId());
      case CommunicationPath c -> List.of(c.sourceId(), c.targetId());
      case ActivityEdge f -> List.of(f.sourceId(), f.targetId());
      case Transition t -> List.of(t.sourceId(), t.targetId());
      case Message m -> List.of(m.sourceId(), m.targetId());
      default -> List.of();
    };
  }
}
