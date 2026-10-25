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
      Collections.unmodifiableSet(
          EnumSet.of(CLASS, INTERFACE, COMPONENT, PRIMITIVE_TYPE, DATA_TYPE));

  /** Owners of operations, whose operations call operation actions may call (ADR 0008 §12). */
  public static final Set<ElementKind> OPERATION_OWNERS =
      Collections.unmodifiableSet(EnumSet.of(CLASS, INTERFACE, DATA_TYPE));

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
      Collections.unmodifiableSet(
          EnumSet.of(PACKAGE, CLASS, INTERFACE, PRIMITIVE_TYPE, DATA_TYPE, COMPONENT));

  /** Actions of an activity (ADR 0008 §9). */
  public static final Set<ElementKind> ACTIONS =
      Collections.unmodifiableSet(
          EnumSet.of(OPAQUE_ACTION, CALL_BEHAVIOR_ACTION, CALL_OPERATION_ACTION));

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
   * Activity nodes: actions, control nodes and object nodes. They are owned by an activity or by
   * any element that may own an activity ({@link #ACTIVITY_CONTENT_OWNERS}), may name the element
   * responsible for them ({@link #LANE_KINDS}), and are the ends of control and object flows.
   */
  public static final Set<ElementKind> ACTIVITY_NODES;

  static {
    var nodes = EnumSet.copyOf(ACTIONS);
    nodes.addAll(CONTROL_NODES);
    nodes.addAll(OBJECT_NODES);
    ACTIVITY_NODES = Collections.unmodifiableSet(nodes);
  }

  /**
   * The ends of control and object flows: activity nodes and activities. UML joins activity nodes
   * only; here a flow may also start or end at an activity, a step that runs that activity's
   * workflow, as a call behavior action does (ADR 0010).
   */
  public static final Set<ElementKind> FLOW_ENDS;

  static {
    var ends = EnumSet.copyOf(ACTIVITY_NODES);
    ends.add(ACTIVITY);
    FLOW_ENDS = Collections.unmodifiableSet(ends);
  }

  /**
   * Kinds whose views are drawn as swimlanes on activity diagrams: the object, class, component or
   * actor responsible for executing the activity nodes drawn in the lane ({@code responsibleId}).
   */
  public static final Set<ElementKind> LANE_KINDS =
      Collections.unmodifiableSet(EnumSet.of(CLASS, COMPONENT, INSTANCE_SPECIFICATION, ACTOR));

  /**
   * Owners of activity nodes and flows: an activity, or anywhere in the containment tree an
   * activity may be owned, so a top-level activity diagram's content can live in a package.
   */
  public static final Set<ElementKind> ACTIVITY_CONTENT_OWNERS =
      Collections.unmodifiableSet(EnumSet.of(MODEL, PACKAGE, CLASS, COMPONENT, USE_CASE, ACTIVITY));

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

  /**
   * Kinds that may classify an object (an instance specification): the classifiers whose instances
   * have identity, which are also the types of lifelines (ADR 0008 §13).
   */
  public static final Set<ElementKind> INSTANCE_CLASSIFIERS = LIFELINE_TYPES;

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
              DATA_TYPE,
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
              INTERACTION,
              INSTANCE_SPECIFICATION));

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
            DATA_TYPE,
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
            COMBINED_FRAGMENT,
            INSTANCE_SPECIFICATION);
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
    OWNERS.put(DATA_TYPE, CONTAINERS);
    OWNERS.put(COMPONENT, EnumSet.of(MODEL, PACKAGE, COMPONENT));
    OWNERS.put(ATTRIBUTE, EnumSet.of(CLASS, INTERFACE, DATA_TYPE, STEREOTYPE));
    OWNERS.put(OPERATION, OPERATION_OWNERS);
    OWNERS.put(PARAMETER, EnumSet.of(OPERATION));
    OWNERS.put(PORT, EnumSet.of(COMPONENT));
    OWNERS.put(GENERALIZATION, CLASSIFIERS);
    OWNERS.put(INTERFACE_REALIZATION, EnumSet.of(CLASS, COMPONENT));
    OWNERS.put(DEPENDENCY, DEPENDENCY_ENDS);
    OWNERS.put(ASSOCIATION, CLASSIFIERS);
    OWNERS.put(USAGE, EnumSet.of(CLASS, COMPONENT));
    OWNERS.put(CONNECTOR, CONNECTABLE);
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
    OWNERS.put(DEPLOYMENT, EnumSet.of(ARTIFACT));
    OWNERS.put(MANIFESTATION, EnumSet.of(ARTIFACT));
    OWNERS.put(COMMUNICATION_PATH, DEPLOYMENT_TARGETS);
    OWNERS.put(ACTIVITY, EnumSet.of(MODEL, PACKAGE, CLASS, COMPONENT, USE_CASE, ACTIVITY));
    OWNERS.put(ACTIVITY_PARTITION, EnumSet.of(ACTIVITY, ACTIVITY_PARTITION));
    for (var kind : ACTIVITY_NODES) OWNERS.put(kind, ACTIVITY_CONTENT_OWNERS);
    OWNERS.put(CONTROL_FLOW, FLOW_ENDS);
    OWNERS.put(OBJECT_FLOW, FLOW_ENDS);
    OWNERS.put(STATE_MACHINE, EnumSet.of(MODEL, PACKAGE, CLASS, COMPONENT, USE_CASE));
    OWNERS.put(REGION, EnumSet.of(STATE_MACHINE, STATE));
    for (var kind : VERTICES) OWNERS.put(kind, EnumSet.of(REGION));
    OWNERS.put(TRANSITION, VERTICES);
    OWNERS.put(INTERACTION, EnumSet.of(MODEL, PACKAGE, CLASS, COMPONENT, USE_CASE));
    OWNERS.put(LIFELINE, EnumSet.of(INTERACTION));
    OWNERS.put(COMBINED_FRAGMENT, EnumSet.of(INTERACTION, INTERACTION_OPERAND));
    OWNERS.put(MESSAGE, EnumSet.of(LIFELINE));
    OWNERS.put(INTERACTION_OPERAND, EnumSet.of(COMBINED_FRAGMENT));
    OWNERS.put(INSTANCE_SPECIFICATION, CONTAINERS);
    OWNERS.put(SLOT, EnumSet.of(INSTANCE_SPECIFICATION));
    OWNERS.put(LINK, EnumSet.of(INSTANCE_SPECIFICATION));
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
      case DEPLOYMENT -> DEPLOYMENT_TARGETS;
      case MANIFESTATION -> MANIFESTABLE;
      case COMMUNICATION_PATH -> DEPLOYMENT_TARGETS;
      case CONTROL_FLOW, OBJECT_FLOW -> FLOW_ENDS;
      case TRANSITION -> VERTICES;
      case MESSAGE ->
          field.equals("enclosingId")
              ? EnumSet.of(INTERACTION, INTERACTION_OPERAND)
              : EnumSet.of(LIFELINE);
      case LIFELINE ->
          field.equals("instanceId") ? EnumSet.of(INSTANCE_SPECIFICATION) : LIFELINE_TYPES;
      case INSTANCE_SPECIFICATION -> INSTANCE_CLASSIFIERS;
      case SLOT -> EnumSet.of(ATTRIBUTE);
      case LINK ->
          field.equals("associationId")
              ? EnumSet.of(ASSOCIATION)
              : EnumSet.of(INSTANCE_SPECIFICATION);
      case CALL_BEHAVIOR_ACTION ->
          switch (field) {
            case "behaviorId" -> EnumSet.of(ACTIVITY);
            case "responsibleId" -> LANE_KINDS;
            default -> EnumSet.of(ACTIVITY_PARTITION);
          };
      case CALL_OPERATION_ACTION ->
          switch (field) {
            case "operationId" -> EnumSet.of(OPERATION);
            case "responsibleId" -> LANE_KINDS;
            default -> EnumSet.of(ACTIVITY_PARTITION);
          };
      case CENTRAL_BUFFER_NODE, DATA_STORE_NODE ->
          switch (field) {
            case "typeId" -> TYPES;
            case "responsibleId" -> LANE_KINDS;
            default -> EnumSet.of(ACTIVITY_PARTITION);
          };
      case OPAQUE_ACTION,
          INITIAL_NODE,
          ACTIVITY_FINAL_NODE,
          FLOW_FINAL_NODE,
          DECISION_NODE,
          MERGE_NODE,
          FORK_NODE,
          JOIN_NODE ->
          field.equals("responsibleId") ? LANE_KINDS : EnumSet.of(ACTIVITY_PARTITION);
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
   * states, pseudostates, lifelines and objects may be unnamed).
   */
  public static boolean requiresName(ElementKind kind) {
    return hasName(kind)
        && !kind.isRelationship()
        && !CONTROL_NODES.contains(kind)
        && kind != REGION
        && kind != FINAL_STATE
        && kind != PSEUDOSTATE
        && kind != LIFELINE
        && kind != INSTANCE_SPECIFICATION;
  }

  /**
   * Generalizations, interface realizations, usages, includes, extends, package imports and merges,
   * deployments, manifestations, stereotype applications, combined fragments, interaction operands
   * and slots have no name at all.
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
        && kind != INTERACTION_OPERAND
        && kind != SLOT;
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
   * either of its ends, a message also with its enclosing interaction or operand, a stereotype
   * application with its stereotype, a slot with its attribute. Every other reference to a deleted
   * element is optional and is cleared instead.
   */
  public static boolean deletedWith(Element source, UUID targetId) {
    if (source instanceof Message m && m.enclosingId().equals(targetId)) return true;
    if (source instanceof StereotypeApplication a) return a.stereotypeId().equals(targetId);
    if (source instanceof Slot s) return s.definingFeatureId().equals(targetId);
    return source.kind().isRelationship() && relationshipEnds(source).contains(targetId);
  }

  /**
   * Relationships whose edge views may be drawn in either direction: associations, connectors,
   * communication paths and links have no inherent direction; every other relationship is drawn
   * from source to target.
   */
  public static boolean isUndirected(ElementKind kind) {
    return kind == ASSOCIATION || kind == CONNECTOR || kind == COMMUNICATION_PATH || kind == LINK;
  }

  /**
   * The ends a relationship connects, as {source, target}. The source is always the owner (ADR
   * 0009): specific → general, implementer → contract, client → supplier (dependencies and usages),
   * association end 0 → end 1, including → addition case, extension → extended case, importing →
   * imported package, receiving → merged package, deployed artifact → location, manifesting
   * artifact → utilized element, and source → target for connectors, communication paths, activity
   * edges, transitions, messages and links. Empty for non-relationships.
   */
  public static List<UUID> relationshipEnds(Element e) {
    return switch (e) {
      case Generalization g -> List.of(g.ownerId(), g.generalId());
      case InterfaceRealization r -> List.of(r.ownerId(), r.contractId());
      case Dependency d -> List.of(d.ownerId(), d.supplierId());
      case Association a -> List.of(a.ownerId(), a.ends().get(1).typeId());
      case Usage u -> List.of(u.ownerId(), u.supplierId());
      case Connector c -> List.of(c.ownerId(), c.targetId());
      case Include i -> List.of(i.ownerId(), i.additionId());
      case Extend x -> List.of(x.ownerId(), x.extendedCaseId());
      case PackageImport i -> List.of(i.ownerId(), i.importedPackageId());
      case PackageMerge m -> List.of(m.ownerId(), m.mergedPackageId());
      case Deployment d -> List.of(d.ownerId(), d.locationId());
      case Manifestation m -> List.of(m.ownerId(), m.utilizedElementId());
      case CommunicationPath c -> List.of(c.ownerId(), c.targetId());
      case ActivityEdge f -> List.of(f.ownerId(), f.targetId());
      case Transition t -> List.of(t.ownerId(), t.targetId());
      case Message m -> List.of(m.ownerId(), m.targetId());
      case Link l -> List.of(l.ownerId(), l.targetId());
      default -> List.of();
    };
  }
}
