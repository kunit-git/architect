package dev.architect.profiles;

import java.util.*;

/**
 * A compiled profile environment: the selected root profile and its dependency closure with
 * inheritance resolved, identified by the {@linkplain #digest() digest} of its lock (ADR 0015 §4).
 * Every lookup the generic modules need goes through it, so a file-defined stereotype takes part in
 * every operation without a Java change (PLAN_PROFILE.md §6.1). Immutable; build one with {@link
 * Compiler}.
 */
public final class ProfileEnvironment {
  private final ProfileLock lock;
  private final List<ProfilePackage> packages;
  private final SortedMap<StereotypeId, Stereotype> stereotypes;
  private final Map<StereotypeId, List<StereotypeId>> linearization;
  private final Map<StereotypeId, List<PropertyDescriptor>> properties;
  private final Map<StereotypeId, List<Role>> roles;
  private final Map<StereotypeId, List<Containment>> containments;
  private final Map<StereotypeId, OrderScope> orderScopes;
  private final SortedMap<DiagramTypeId, DiagramType> diagramTypes;
  private final List<DiagramTypeId> entryDiagrams;
  private final SortedMap<String, Notation> notations;
  private final List<Constraint> constraints;

  ProfileEnvironment(
      ProfileLock lock,
      List<ProfilePackage> packages,
      SortedMap<StereotypeId, Stereotype> stereotypes,
      Map<StereotypeId, List<StereotypeId>> linearization,
      Map<StereotypeId, List<PropertyDescriptor>> properties,
      Map<StereotypeId, List<Role>> roles,
      Map<StereotypeId, List<Containment>> containments,
      Map<StereotypeId, OrderScope> orderScopes,
      SortedMap<DiagramTypeId, DiagramType> diagramTypes,
      List<DiagramTypeId> entryDiagrams,
      SortedMap<String, Notation> notations,
      List<Constraint> constraints) {
    this.lock = lock;
    this.packages = List.copyOf(packages);
    this.stereotypes = Collections.unmodifiableSortedMap(stereotypes);
    this.linearization = Map.copyOf(linearization);
    this.properties = Map.copyOf(properties);
    this.roles = Map.copyOf(roles);
    this.containments = Map.copyOf(containments);
    this.orderScopes = Map.copyOf(orderScopes);
    this.diagramTypes = Collections.unmodifiableSortedMap(diagramTypes);
    this.entryDiagrams = List.copyOf(entryDiagrams);
    this.notations = Collections.unmodifiableSortedMap(notations);
    this.constraints = List.copyOf(constraints);
  }

  public ProfileLock lock() {
    return lock;
  }

  /** The environment digest: that of the canonical lock. */
  public String digest() {
    return lock.digest();
  }

  /** The packages of the closure, dependencies first and the root last. */
  public List<ProfilePackage> packages() {
    return packages;
  }

  public ProfileManifest root() {
    return packages.getLast().manifest();
  }

  /** The stereotype of the root item of a model selecting this profile. */
  public StereotypeId rootStereotype() {
    return root().rootStereotype();
  }

  public Optional<Stereotype> stereotype(StereotypeId id) {
    return Optional.ofNullable(stereotypes.get(id));
  }

  /** Every stereotype of the closure, by ID. */
  public Collection<Stereotype> stereotypes() {
    return stereotypes.values();
  }

  /** {@code id} and its ancestors in C3 order, most specific first. */
  public List<StereotypeId> linearization(StereotypeId id) {
    return linearization.getOrDefault(id, List.of());
  }

  /** True if {@code id} is {@code general} or specializes it. */
  public boolean isA(StereotypeId id, StereotypeId general) {
    return linearization(id).contains(general);
  }

  /** True if {@code id} is or specializes one of {@code generals}; any stereotype if empty. */
  public boolean isAnyOf(StereotypeId id, Set<StereotypeId> generals) {
    return generals.isEmpty() || generals.stream().anyMatch(g -> isA(id, g));
  }

  /** The concrete stereotypes that are or specialize one of {@code generals}, by ID. */
  public List<StereotypeId> concrete(Set<StereotypeId> generals) {
    return stereotypes.values().stream()
        .filter(s -> !s.isAbstract() && isAnyOf(s.id(), generals))
        .map(Stereotype::id)
        .toList();
  }

  /**
   * Own and inherited properties in linearized order: the most general declarations first, each
   * stereotype's in declaration order; a redeclaration takes the place of what it overrides.
   */
  public List<PropertyDescriptor> properties(StereotypeId id) {
    return properties.getOrDefault(id, List.of());
  }

  public Optional<PropertyDescriptor> property(StereotypeId id, String key) {
    return properties(id).stream().filter(p -> p.key().equals(key)).findFirst();
  }

  /** The roles of a connection stereotype, inherited ones included, in declaration order. */
  public List<Role> roles(StereotypeId id) {
    return roles.getOrDefault(id, List.of());
  }

  public Optional<Role> role(StereotypeId id, String roleId) {
    return roles(id).stream().filter(r -> r.id().equals(roleId)).findFirst();
  }

  public boolean isConnection(StereotypeId id) {
    return !roles(id).isEmpty();
  }

  /** The containment roles the stereotype offers, inherited ones included. */
  public List<Containment> containments(StereotypeId id) {
    return containments.getOrDefault(id, List.of());
  }

  /** The containment roles of {@code owner} that can hold an item of {@code child}. */
  public List<String> ownerRoles(StereotypeId owner, StereotypeId child) {
    return containments(owner).stream()
        .filter(c -> isAnyOf(child, c.targets()))
        .map(Containment::role)
        .toList();
  }

  /**
   * True if an item of {@code child} may be owned by an item of {@code owner}: through a
   * containment role, or because the child is a connection whose owner is one of its ends (ADR
   * 0009), which needs no containment role.
   */
  public boolean canOwn(StereotypeId owner, StereotypeId child) {
    if (!ownerRoles(owner, child).isEmpty()) return true;
    for (var role : roles(child))
      switch (role) {
        case Role.Owner o -> {
          if (isAnyOf(owner, o.targets())) return true;
        }
        case Role.Ends e -> {
          if (e.firstIsOwner() && isAnyOf(owner, endTargets(child, e))) return true;
        }
        case Role.Property p -> {}
      }
    return false;
  }

  /** The stereotypes an ends role's endpoints may have, from its reference field. */
  public Set<StereotypeId> endTargets(StereotypeId stereotype, Role.Ends e) {
    return property(stereotype, e.key())
        .map(PropertyDescriptor::type)
        .filter(ValueType.Structure.class::isInstance)
        .flatMap(s -> ((ValueType.Structure) s).field(e.typeField()))
        .map(f -> f.type() instanceof ValueType.Reference r ? r.targets() : Set.<StereotypeId>of())
        .orElse(Set.of());
  }

  /** The stereotypes a role's endpoint may have. */
  public Set<StereotypeId> roleTargets(StereotypeId stereotype, Role role) {
    return switch (role) {
      case Role.Owner o -> o.targets();
      case Role.Property p ->
          property(stereotype, p.key())
              .map(
                  d ->
                      d.type() instanceof ValueType.Reference r
                          ? r.targets()
                          : Set.<StereotypeId>of())
              .orElse(Set.of());
      case Role.Ends e -> endTargets(stereotype, e);
    };
  }

  public Optional<OrderScope> orderScope(StereotypeId id) {
    return Optional.ofNullable(orderScopes.get(id));
  }

  public Collection<DiagramType> diagramTypes() {
    return diagramTypes.values();
  }

  public Optional<DiagramType> diagramType(DiagramTypeId id) {
    return Optional.ofNullable(diagramTypes.get(id));
  }

  /**
   * The nesting rule of {@code type} that lets shapes of {@code child} be drawn inside shapes of
   * {@code parent}, if any; inherited stereotypes match, and a rule that makes the parent the
   * child's owner is preferred, in declaration order otherwise.
   */
  public Optional<DiagramType.Nesting> nesting(
      DiagramType type, StereotypeId parent, StereotypeId child) {
    var matches =
        type.nesting().stream()
            .filter(n -> isA(parent, n.parent()) && isA(child, n.child()))
            .toList();
    return matches.stream()
        .filter(DiagramType.Nesting::ownsChild)
        .findFirst()
        .or(() -> matches.stream().findFirst());
  }

  /** The diagram types offered for new diagrams. */
  public List<DiagramTypeId> entryDiagrams() {
    return entryDiagrams;
  }

  public Collection<Notation> notations() {
    return notations.values();
  }

  public Optional<Notation> notation(String presentationId) {
    return Optional.ofNullable(notations.get(presentationId));
  }

  /**
   * The presentations that can show an item of {@code id}: those for it and for its ancestors, the
   * most specific stereotype's first, by ID within one stereotype.
   */
  public List<Notation> presentations(StereotypeId id) {
    var result = new ArrayList<Notation>();
    for (var s : linearization(id))
      for (var n : notations.values()) if (n.stereotype().equals(s)) result.add(n);
    return result;
  }

  public List<Constraint> constraints() {
    return constraints;
  }

  /** The constraints that apply to items of {@code id}. */
  public List<Constraint> constraints(StereotypeId id) {
    return constraints.stream().filter(c -> isAnyOf(id, c.targets())).toList();
  }

  /** A static asset of the package defining {@code presentation}, for example its symbol. */
  public Optional<byte[]> asset(Notation presentation, String path) {
    var namespace = Ids.namespaceOf(presentation.id());
    return packages.stream()
        .filter(p -> p.id().value().equals(namespace))
        .findFirst()
        .flatMap(
            p -> p.manifest().files().assets().contains(path) ? p.bytes(path) : Optional.empty());
  }
}
