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

  /** Classifiers with structure: types of ports and association ends; owners of members. */
  public static final Set<ElementKind> STRUCTURED =
      Collections.unmodifiableSet(EnumSet.of(CLASS, INTERFACE, COMPONENT));

  public static final Set<ElementKind> DEPENDENCY_ENDS =
      Collections.unmodifiableSet(
          EnumSet.of(
              PACKAGE, CLASS, INTERFACE, PRIMITIVE_TYPE, COMPONENT, ATTRIBUTE, OPERATION, PORT));

  /** Element kinds that a node view may show. Relationships are shown by edge views. */
  /** Kinds a connector may connect: parts (owned components) and ports. */
  public static final Set<ElementKind> CONNECTABLE =
      Collections.unmodifiableSet(EnumSet.of(COMPONENT, PORT));

  public static final Set<ElementKind> NODE_ELEMENTS =
      Collections.unmodifiableSet(
          EnumSet.of(PACKAGE, CLASS, INTERFACE, PRIMITIVE_TYPE, COMPONENT, PORT));

  public static final Set<ElementKind> DIAGRAM_OWNERS =
      Collections.unmodifiableSet(EnumSet.of(MODEL, PACKAGE, CLASS, COMPONENT));

  private static final Map<ElementKind, Set<ElementKind>> OWNERS = new EnumMap<>(ElementKind.class);

  static {
    OWNERS.put(MODEL, EnumSet.noneOf(ElementKind.class));
    OWNERS.put(PACKAGE, CONTAINERS);
    OWNERS.put(CLASS, EnumSet.of(MODEL, PACKAGE, COMPONENT));
    OWNERS.put(INTERFACE, EnumSet.of(MODEL, PACKAGE, COMPONENT));
    OWNERS.put(PRIMITIVE_TYPE, CONTAINERS);
    OWNERS.put(COMPONENT, EnumSet.of(MODEL, PACKAGE, COMPONENT));
    OWNERS.put(ATTRIBUTE, EnumSet.of(CLASS, INTERFACE));
    OWNERS.put(OPERATION, EnumSet.of(CLASS, INTERFACE));
    OWNERS.put(PARAMETER, EnumSet.of(OPERATION));
    OWNERS.put(PORT, EnumSet.of(COMPONENT));
    OWNERS.put(GENERALIZATION, STRUCTURED);
    OWNERS.put(INTERFACE_REALIZATION, EnumSet.of(CLASS, COMPONENT));
    OWNERS.put(DEPENDENCY, CONTAINERS);
    OWNERS.put(ASSOCIATION, CONTAINERS);
    OWNERS.put(USAGE, EnumSet.of(CLASS, COMPONENT));
    OWNERS.put(CONNECTOR, EnumSet.of(COMPONENT));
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
   * target must have its owner's kind, so {@code ownerKind} is needed for it; when the owner is
   * unknown every kind is accepted (the missing owner is reported separately).
   */
  public static Set<ElementKind> referenceTargets(
      ElementKind kind, String field, ElementKind ownerKind) {
    return switch (kind) {
      case PORT, ASSOCIATION -> STRUCTURED;
      case GENERALIZATION ->
          ownerKind == null ? EnumSet.allOf(ElementKind.class) : EnumSet.of(ownerKind);
      case INTERFACE_REALIZATION, USAGE -> EnumSet.of(INTERFACE);
      case CONNECTOR -> CONNECTABLE;
      case DEPENDENCY -> DEPENDENCY_ENDS;
      case ATTRIBUTE, OPERATION, PARAMETER -> TYPES;
      default -> throw new IllegalArgumentException(kind.jsonName() + " has no reference " + field);
    };
  }

  /** Attributes, operations and parameters carry an owner-local order key. */
  public static boolean isOrdered(ElementKind kind) {
    return kind == ATTRIBUTE || kind == OPERATION || kind == PARAMETER;
  }

  /** Kinds whose {@code name} must be a non-blank name (relationships may be unnamed). */
  public static boolean requiresName(ElementKind kind) {
    return !kind.isRelationship();
  }

  /** Generalizations, interface realizations and usages have no name at all. */
  public static boolean hasName(ElementKind kind) {
    return kind != GENERALIZATION && kind != INTERFACE_REALIZATION && kind != USAGE;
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
   * Relationships whose edge views may be drawn in either direction: associations and connectors
   * have no inherent direction; every other relationship is drawn from source to target.
   */
  public static boolean isUndirected(ElementKind kind) {
    return kind == ASSOCIATION || kind == CONNECTOR;
  }

  /**
   * The ends a relationship connects, as {source, target}: specific → general, implementer →
   * contract, client → supplier (dependencies and usages), association end 0 → end 1, connector
   * source → target. Empty for non-relationships.
   */
  public static List<UUID> relationshipEnds(Element e) {
    return switch (e) {
      case Generalization g -> List.of(g.ownerId(), g.generalId());
      case InterfaceRealization r -> List.of(r.ownerId(), r.contractId());
      case Dependency d -> List.of(d.clientId(), d.supplierId());
      case Association a -> List.of(a.ends().get(0).typeId(), a.ends().get(1).typeId());
      case Usage u -> List.of(u.ownerId(), u.supplierId());
      case Connector c -> List.of(c.sourceId(), c.targetId());
      default -> List.of();
    };
  }
}
