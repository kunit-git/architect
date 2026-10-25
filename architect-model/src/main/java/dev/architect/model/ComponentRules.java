package dev.architect.model;

import java.util.*;

/**
 * Component semantics of the supported subset (ADR 0006): provided and required interfaces, which
 * are derived rather than stored, and the scope and kind of connectors. The validator, the command
 * engine, the notation, the desktop and the MCP server all use these rules.
 *
 * <ul>
 *   <li>A class or component provides the contracts of its interface realizations and requires the
 *       suppliers of its usages, including those of its generals. A component also provides and
 *       requires what its ports do.
 *   <li>A port typed by an interface provides it; a port typed by a class or component provides and
 *       requires what its type does; an untyped port has neither.
 *   <li>A connector owned by component C may connect C's ports (the boundary), components owned by
 *       C (its parts) and their ports. It is a delegation when exactly one end is on the boundary,
 *       otherwise an assembly.
 * </ul>
 */
public final class ComponentRules {
  private ComponentRules() {}

  /** Read access to the model: elements by ID and owned elements (any order). */
  public interface Lookup {
    Optional<Element> element(UUID id);

    List<Element> children(UUID ownerId);

    /**
     * Elements whose {@code field} reference names {@code targetId} (any order). Messages are found
     * among the fragments of their {@code enclosingId} this way (ADR 0009).
     */
    List<Element> referrers(UUID targetId, String field);
  }

  /** A lookup over one snapshot and its index. */
  public static Lookup lookup(ModelSnapshot snapshot, ModelIndex index) {
    return new Lookup() {
      @Override
      public Optional<Element> element(UUID id) {
        return snapshot.element(id);
      }

      @Override
      public List<Element> children(UUID ownerId) {
        return index.children(ownerId).stream()
            .map(snapshot.elements()::get)
            .filter(Objects::nonNull)
            .toList();
      }

      @Override
      public List<Element> referrers(UUID targetId, String field) {
        return index.incoming(targetId).stream()
            .filter(u -> u.field().equals(field))
            .map(u -> snapshot.elements().get(u.sourceId()))
            .filter(Objects::nonNull)
            .toList();
      }
    };
  }

  /** Interfaces an element provides and requires, each sorted by ID. */
  public record Interfaces(SortedSet<UUID> provided, SortedSet<UUID> required) {
    public static final Interfaces NONE =
        new Interfaces(Collections.emptySortedSet(), Collections.emptySortedSet());

    public Interfaces {
      provided = Collections.unmodifiableSortedSet(new TreeSet<>(provided));
      required = Collections.unmodifiableSortedSet(new TreeSet<>(required));
    }

    public boolean isEmpty() {
      return provided.isEmpty() && required.isEmpty();
    }
  }

  /**
   * The interfaces {@code id} provides and requires: for a class, component or port as described in
   * the class comment; for anything else none.
   */
  public static Interfaces interfaces(Lookup model, UUID id) {
    var provided = new TreeSet<UUID>();
    var required = new TreeSet<UUID>();
    var seen = new HashSet<UUID>();
    var queue = new ArrayDeque<UUID>(List.of(id));
    // Follow generalizations, component ports and port types in one traversal. A shared visited
    // set handles self-typed ports and mutually typed components without losing reachable roles.
    while (!queue.isEmpty()) {
      var next = queue.poll();
      if (!seen.add(next)) continue;
      var element = model.element(next).orElse(null);
      if (element instanceof UmlPort port) {
        var type = port.typeId() == null ? null : model.element(port.typeId()).orElse(null);
        if (type instanceof UmlInterface) provided.add(type.id());
        else if (type instanceof UmlClass || type instanceof UmlComponent) queue.add(type.id());
      } else if (element instanceof UmlClass || element instanceof UmlComponent) {
        for (var child : model.children(next)) {
          switch (child) {
            case InterfaceRealization r -> provided.add(r.contractId());
            case Usage u -> required.add(u.supplierId());
            case Generalization g -> queue.add(g.generalId());
            case UmlPort p -> {
              if (element instanceof UmlComponent) queue.add(p.id());
            }
            default -> {}
          }
        }
      }
    }
    return new Interfaces(provided, required);
  }

  /**
   * Interfaces a classifier realizes and uses directly, without inheritance or ports: what its own
   * interface realizations and usages say. These are the ones drawn in a component's compartments.
   */
  public static Interfaces direct(Lookup model, UUID classifierId) {
    var provided = new TreeSet<UUID>();
    var required = new TreeSet<UUID>();
    for (var child : model.children(classifierId)) {
      if (child instanceof InterfaceRealization r) provided.add(r.contractId());
      if (child instanceof Usage u) required.add(u.supplierId());
    }
    return new Interfaces(provided, required);
  }

  /** {@code interfaceId} and every interface it specializes, transitively. */
  public static Set<UUID> generalsAndSelf(Lookup model, UUID interfaceId) {
    var seen = new LinkedHashSet<UUID>();
    var queue = new ArrayDeque<UUID>(List.of(interfaceId));
    while (!queue.isEmpty()) {
      var id = queue.poll();
      if (!seen.add(id)) continue;
      for (var child : model.children(id))
        if (child instanceof Generalization g) queue.add(g.generalId());
    }
    return seen;
  }

  /**
   * True if {@code provided} satisfies a requirement for {@code required}: same or more specific.
   */
  public static boolean satisfies(Lookup model, UUID provided, UUID required) {
    return generalsAndSelf(model, provided).contains(required);
  }

  /** Requirements in {@code required} that some interface in {@code provided} satisfies, sorted. */
  public static SortedSet<UUID> matched(
      Lookup model, Collection<UUID> provided, Collection<UUID> required) {
    var out = new TreeSet<UUID>();
    for (var r : required)
      for (var p : provided)
        if (satisfies(model, p, r)) {
          out.add(r);
          break;
        }
    return out;
  }

  /** Where a connector end sits relative to a component (the connector's scope). */
  public enum EndRole {
    /** A port of the component itself. */
    BOUNDARY,
    /** A component owned by the component. */
    PART,
    /** A port of a component owned by the component. */
    PART_PORT,
    /** Anything else: the connector may not reach it. */
    OUT_OF_SCOPE
  }

  public static EndRole endRole(Lookup model, UUID ownerId, UUID endId) {
    var end = model.element(endId).orElse(null);
    if (end == null || end.ownerId() == null) return EndRole.OUT_OF_SCOPE;
    if (end instanceof UmlPort && end.ownerId().equals(ownerId)) return EndRole.BOUNDARY;
    if (end instanceof UmlComponent && end.ownerId().equals(ownerId)) return EndRole.PART;
    if (end instanceof UmlPort) {
      var part = model.element(end.ownerId()).orElse(null);
      if (part instanceof UmlComponent && ownerId.equals(part.ownerId())) return EndRole.PART_PORT;
    }
    return EndRole.OUT_OF_SCOPE;
  }

  public enum ConnectorKind {
    ASSEMBLY,
    DELEGATION
  }

  /** Assembly or delegation, from the ends' roles; empty for an invalid connector. */
  public static Optional<ConnectorKind> connectorKind(Lookup model, Connector c) {
    var component = connectorOwner(model, c.ownerId(), c.targetId()).orElse(null);
    if (component == null) return Optional.empty();
    var source = endRole(model, component, c.ownerId());
    var target = endRole(model, component, c.targetId());
    if (source == EndRole.OUT_OF_SCOPE || target == EndRole.OUT_OF_SCOPE) return Optional.empty();
    if (source == EndRole.BOUNDARY && target == EndRole.BOUNDARY) return Optional.empty();
    if (source == EndRole.BOUNDARY || target == EndRole.BOUNDARY)
      return Optional.of(ConnectorKind.DELEGATION);
    return Optional.of(ConnectorKind.ASSEMBLY);
  }

  /** The end of a delegation connector that is on the owner's boundary, or empty. */
  public static Optional<UUID> boundaryEnd(Lookup model, Connector c) {
    if (connectorKind(model, c).orElse(null) != ConnectorKind.DELEGATION) return Optional.empty();
    var component = connectorOwner(model, c.ownerId(), c.targetId()).orElseThrow();
    return Optional.of(
        endRole(model, component, c.ownerId()) == EndRole.BOUNDARY ? c.ownerId() : c.targetId());
  }

  /**
   * The component in whose internal structure a connector between {@code a} and {@code b} lies (its
   * scope; the connector itself is owned by its source end): the innermost component for which both
   * are ports, parts or ports of parts, and not both boundary ports.
   */
  public static Optional<UUID> connectorOwner(Lookup model, UUID a, UUID b) {
    if (a.equals(b)) return Optional.empty();
    var candidates = new LinkedHashSet<UUID>();
    for (var end : List.of(a, b)) {
      var e = model.element(end).orElse(null);
      if (e == null || e.ownerId() == null) return Optional.empty();
      candidates.add(e.ownerId());
      model.element(e.ownerId()).map(Element::ownerId).ifPresent(candidates::add);
    }
    for (var owner : candidates) {
      if (!(model.element(owner).orElse(null) instanceof UmlComponent)) continue;
      var ra = endRole(model, owner, a);
      var rb = endRole(model, owner, b);
      if (ra != EndRole.OUT_OF_SCOPE
          && rb != EndRole.OUT_OF_SCOPE
          && !(ra == EndRole.BOUNDARY && rb == EndRole.BOUNDARY)) return Optional.of(owner);
    }
    return Optional.empty();
  }

  /**
   * Why a valid connector's interfaces do not fit, or empty if they do (ADR 0006): an assembly
   * needs an interface required by one end and provided by the other; a delegation needs the inner
   * end to provide everything the boundary port provides and to require everything it requires.
   * Ends without any interfaces are not checked.
   */
  public static Optional<String> interfaceMismatch(Lookup model, Connector c) {
    var kind = connectorKind(model, c).orElse(null);
    if (kind == null) return Optional.empty();
    var source = interfaces(model, c.ownerId());
    var target = interfaces(model, c.targetId());
    if (source.isEmpty() || target.isEmpty()) return Optional.empty();
    if (kind == ConnectorKind.ASSEMBLY) {
      if (!matched(model, target.provided(), source.required()).isEmpty()
          || !matched(model, source.provided(), target.required()).isEmpty())
        return Optional.empty();
      return Optional.of("neither end provides an interface the other end requires");
    }
    var boundaryId = boundaryEnd(model, c).orElseThrow();
    var boundary = boundaryId.equals(c.ownerId()) ? source : target;
    var inner = boundaryId.equals(c.ownerId()) ? target : source;
    var missingProvided = new TreeSet<>(boundary.provided());
    missingProvided.removeAll(matched(model, inner.provided(), boundary.provided()));
    var missingRequired = new TreeSet<UUID>();
    for (var r : boundary.required())
      if (inner.required().stream().noneMatch(i -> satisfies(model, r, i))) missingRequired.add(r);
    if (missingProvided.isEmpty() && missingRequired.isEmpty()) return Optional.empty();
    var parts = new ArrayList<String>();
    if (!missingProvided.isEmpty())
      parts.add("the inner end does not provide " + labels(model, missingProvided));
    if (!missingRequired.isEmpty())
      parts.add("the inner end does not require " + labels(model, missingRequired));
    return Optional.of(String.join("; ", parts));
  }

  private static String labels(Lookup model, Collection<UUID> ids) {
    return ids.stream()
        .map(id -> "'" + model.element(id).map(Element::label).orElse(id.toString()) + "'")
        .toList()
        .toString();
  }
}
