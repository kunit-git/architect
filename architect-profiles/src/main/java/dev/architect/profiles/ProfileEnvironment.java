package dev.architect.profiles;

import dev.architect.model.generic.DiagramTypeId;
import dev.architect.model.generic.Ids;
import dev.architect.model.generic.Item;
import dev.architect.model.generic.ItemLookup;
import dev.architect.model.generic.StereotypeId;
import dev.architect.model.generic.Value;
import java.util.*;

/**
 * A compiled profile environment: the selected root profile and its dependency closure with
 * inheritance resolved, identified by the {@linkplain #digest() digest} of its lock (ADR 0015 §4).
 * Every lookup the generic modules need goes through it, so a file-defined stereotype takes part in
 * every operation without a Java change (docs/format-v2.md). Immutable; build one with {@link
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
  private SortedMap<String, Library> libraries = Collections.emptySortedMap();
  private Map<UUID, Library> libraryOfItem = Map.of();
  private Map<UUID, Item> libraryItems = Map.of();
  private Map<UUID, Item> residentItems = Map.of();
  private Map<UUID, List<Item>> residentChildren = Map.of();
  private final Capabilities capabilities;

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
      List<Constraint> constraints,
      Capabilities capabilities) {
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
    this.capabilities = capabilities;
  }

  /** This environment with its libraries, set once by the compiler after decoding them. */
  ProfileEnvironment withLibraries(SortedMap<String, Library> libraries) {
    this.libraries = Collections.unmodifiableSortedMap(new TreeMap<>(libraries));
    var of = new HashMap<UUID, Library>();
    var items = new HashMap<UUID, Item>();
    for (var l : libraries.values())
      for (var i : l.items()) {
        of.put(i.id(), l);
        items.put(i.id(), i);
      }
    this.libraryOfItem = Map.copyOf(of);
    this.libraryItems = Map.copyOf(items);
    var resident = new HashMap<UUID, Item>();
    var children = new HashMap<UUID, List<Item>>();
    for (var l : libraries.values())
      if (l.resident())
        for (var i : l.items()) {
          resident.put(i.id(), i);
          if (i.ownerId() != null)
            children.computeIfAbsent(i.ownerId(), k -> new ArrayList<>()).add(i);
        }
    children.replaceAll((k, v) -> List.copyOf(v));
    this.residentItems = Map.copyOf(resident);
    this.residentChildren = Map.copyOf(children);
    return this;
  }

  /**
   * An item of a resident library (ADR 0018), which every model of this environment sees by ID
   * without storing it.
   */
  public Optional<Item> residentItem(UUID id) {
    return Optional.ofNullable(residentItems.get(id));
  }

  /** True if {@code id} is an item of a resident library. */
  public boolean isResident(UUID id) {
    return residentItems.containsKey(id);
  }

  /** The items of resident libraries owned by {@code owner}, in definition order. */
  public List<Item> residentChildren(UUID owner) {
    return residentChildren.getOrDefault(owner, List.of());
  }

  /** Every item of the resident libraries, as a lookup (in ID order). */
  public ItemLookup residentLookup() {
    var r = residentLookup;
    if (r == null) residentLookup = r = ItemLookup.of(residentItems.values());
    return r;
  }

  private volatile ItemLookup residentLookup;

  /** The libraries of every package of the environment, by qualified ID. */
  public SortedMap<String, Library> libraries() {
    return libraries;
  }

  public Optional<Library> library(String id) {
    return Optional.ofNullable(libraries.get(id));
  }

  /** The library defining item {@code id}, if it is a library item. */
  public Optional<Library> libraryOf(UUID id) {
    return Optional.ofNullable(libraryOfItem.get(id));
  }

  /** The definition of library item {@code id}, if it is one. */
  public Optional<Item> libraryItem(UUID id) {
    return Optional.ofNullable(libraryItems.get(id));
  }

  /**
   * The capabilities this environment was compiled with, including their implementations; they are
   * not part of the digest, which identifies only the locked capability versions.
   */
  public Capabilities capabilities() {
    return capabilities;
  }

  /**
   * The value of {@code key} of {@code item}: its stored value, or for a derived property the value
   * its derivation computes; empty when there is none or the derivation has no implementation here.
   */
  public Optional<Value> value(ItemLookup model, Item item, String key) {
    var stored = item.values().get(key);
    if (stored != null) return Optional.of(stored);
    return property(item.stereotype(), key)
        .filter(PropertyDescriptor::derived)
        .map(p -> derive(model, item, p));
  }

  /**
   * The edit policies of this environment: those installed for a capability that a package of the
   * closure requires, dependencies first, each once.
   */
  public List<EditPolicy> editPolicies() {
    var out = new ArrayList<EditPolicy>();
    for (var p : packages)
      for (var ref : p.manifest().capabilities()) {
        var policy = capabilities.find(ref, EditPolicy.class).orElse(null);
        if (policy != null && !out.contains(policy)) out.add(policy);
      }
    return out;
  }

  /**
   * The service of capability {@code capabilityId} as {@code contract}, in the one version this
   * closure pins (the lock); empty when the closure does not require the capability or no service
   * of that kind is installed for it.
   */
  public <T> Optional<T> service(String capabilityId, Class<T> contract) {
    for (var ref : lock.capabilities())
      if (ref.id().equals(capabilityId)) return capabilities.find(ref, contract);
    return Optional.empty();
  }

  /**
   * The text notation a text view of {@code type} prints and reads with, when it is installed here.
   */
  public Optional<TextNotation> textNotation(DiagramType type) {
    if (!type.isText() || type.text() == null) return Optional.empty();
    return service(type.text().notation(), TextNotation.class);
  }

  /**
   * The derived value of {@code property} of {@code item}, or null: computed by its capability, or
   * by its expression under one step budget shared with the derivations it reads. A result that
   * does not fit the property, or exceeds the budget, is absent; validation reports why.
   */
  public Value derive(ItemLookup model, Item item, PropertyDescriptor property) {
    return switch (property.derivation()) {
      case null -> null;
      case PropertyDescriptor.DerivedBy.ByCapability c -> {
        var derivation = service(c.id(), Derivation.class).orElse(null);
        yield derivation == null ? null : derivation.derive(this, model, item, property);
      }
      case PropertyDescriptor.DerivedBy.ByExpression e -> {
        try {
          yield new Evaluator(this, model).derive(item, property).value();
        } catch (Evaluator.LimitExceeded tooCostly) {
          yield null;
        }
      }
    };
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

  /**
   * The reference property whose elements a table or matrix scoped to an element of {@code id}
   * lists instead of its children ({@link Stereotype#viewContent}), the nearest declared; empty if
   * none.
   */
  public Optional<String> viewContent(StereotypeId id) {
    for (var s : linearization(id)) {
      var st = stereotypes.get(s);
      if (st != null && st.viewContent() != null) return Optional.of(st.viewContent());
    }
    return Optional.empty();
  }

  /**
   * Per-stereotype answers, computed on first use: the environment never changes once compiled, and
   * validation asks the same questions for every item of a model (PERFORMANCE_PLAN.md).
   */
  private final Map<StereotypeId, Set<StereotypeId>> ancestors =
      new java.util.concurrent.ConcurrentHashMap<>();

  private final Map<StereotypeId, List<Constraint>> constraintsOf =
      new java.util.concurrent.ConcurrentHashMap<>();

  private record Pair(StereotypeId owner, StereotypeId child) {}

  private final Map<Pair, List<String>> ownerRolesOf =
      new java.util.concurrent.ConcurrentHashMap<>();
  private final Map<Pair, List<String>> defaultRolesOf =
      new java.util.concurrent.ConcurrentHashMap<>();

  /** True if {@code id} is {@code general} or specializes it. */
  public boolean isA(StereotypeId id, StereotypeId general) {
    return ancestors.computeIfAbsent(id, k -> Set.copyOf(linearization(k))).contains(general);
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

  private record RoleKey(StereotypeId stereotype, PropertyRole role) {}

  private final Map<RoleKey, Optional<PropertyDescriptor>> roleProperties =
      new java.util.concurrent.ConcurrentHashMap<>();

  /**
   * The property of {@code id} that has {@code role} (ADR 0019 §4): the one the most specific
   * stereotype of the linearization declares it on, otherwise the role's default key ({@code name},
   * {@code documentation}) when that is a single-valued text, and stored for a name; empty when
   * there is none or the stereotype is unknown.
   */
  public Optional<PropertyDescriptor> roleProperty(StereotypeId id, PropertyRole role) {
    return roleProperties.computeIfAbsent(new RoleKey(id, role), k -> resolveRole(id, role));
  }

  private Optional<PropertyDescriptor> resolveRole(StereotypeId id, PropertyRole role) {
    if (!linearization.containsKey(id)) return Optional.empty();
    for (var s : linearization.get(id))
      for (var p : stereotypes.get(s).properties())
        if (p.role() == role) return property(id, p.key());
    if (role.defaultKey() == null) return Optional.empty();
    return property(id, role.defaultKey())
        .filter(
            p ->
                !p.many()
                    && p.type() == ValueType.Primitive.TEXT
                    && (role != PropertyRole.NAME || !p.derived()));
  }

  /** The stored, single-valued text property items of {@code id} are named by, if any. */
  public Optional<PropertyDescriptor> nameProperty(StereotypeId id) {
    return roleProperty(id, PropertyRole.NAME);
  }

  /** The text property shown for items of {@code id}, if it declares one; else the name is. */
  public Optional<PropertyDescriptor> labelProperty(StereotypeId id) {
    return roleProperty(id, PropertyRole.LABEL);
  }

  /** The documentation property of {@code id}, if any; read-only when derived. */
  public Optional<PropertyDescriptor> documentationProperty(StereotypeId id) {
    return roleProperty(id, PropertyRole.DOCUMENTATION);
  }

  /** Guidance follows the property's declaring language, including inherited properties. */
  public FormPresentation.Guidance formPresentation(
      StereotypeId id, PropertyDescriptor property, String rootKey) {
    for (var ancestor : linearization(id)) {
      var declaration = stereotypes.get(ancestor);
      if (declaration.properties().stream().noneMatch(p -> p.key().equals(rootKey))) continue;
      var presentation = capabilities.formPresentations().get(ancestor.profile());
      return presentation == null
          ? FormPresentation.defaults(property)
          : presentation.describe(property);
    }
    return FormPresentation.defaults(property);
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

  /**
   * True if every end of the connection is its owner or a reference property, so it can be created
   * like any other item, under its owner, with its other ends picked (an extension, a protocol
   * conformance). Connections with lists of ends are drawn.
   */
  public boolean hasReferenceEnds(StereotypeId id) {
    return isConnection(id) && roles(id).stream().noneMatch(r -> r instanceof Role.Ends);
  }

  /**
   * The concrete stereotypes the model tree creates under an item of {@code owner}, by ID: those
   * its containment roles hold that are not connections, and the connections with {@link
   * #hasReferenceEnds reference ends} it owns as their owner end.
   */
  public List<StereotypeId> creatable(StereotypeId owner) {
    var held = new HashSet<StereotypeId>();
    for (var c : containments(owner)) held.addAll(c.targets());
    return stereotypes.values().stream()
        .filter(s -> !s.isAbstract())
        .map(Stereotype::id)
        .filter(
            id ->
                isConnection(id)
                    ? hasReferenceEnds(id)
                        && roles(id).stream()
                            .anyMatch(r -> r instanceof Role.Owner o && isAnyOf(owner, o.targets()))
                    : !held.isEmpty() && isAnyOf(id, held))
        .toList();
  }

  /** The containment roles the stereotype offers, inherited ones included. */
  public List<Containment> containments(StereotypeId id) {
    return containments.getOrDefault(id, List.of());
  }

  /** The containment roles of {@code owner} that can hold an item of {@code child}. */
  public List<String> ownerRoles(StereotypeId owner, StereotypeId child) {
    return ownerRolesOf.computeIfAbsent(
        new Pair(owner, child),
        k ->
            containments(owner).stream()
                .filter(c -> isAnyOf(child, c.targets()))
                .map(Containment::role)
                .toList());
  }

  /**
   * The roles an item of {@code child} without a stored role may be held in: those of {@link
   * #ownerRoles} for which no other role names a strictly more specific kind of the child, so a
   * class holds an activity among its owned behaviors rather than its nested classifiers. A stored
   * role may still be any of {@link #ownerRoles}.
   */
  public List<String> defaultRoles(StereotypeId owner, StereotypeId child) {
    return defaultRolesOf.computeIfAbsent(
        new Pair(owner, child), k -> computeDefaultRoles(owner, child));
  }

  private List<String> computeDefaultRoles(StereotypeId owner, StereotypeId child) {
    var matching = new LinkedHashMap<String, Set<StereotypeId>>();
    for (var c : containments(owner)) {
      var kinds = new HashSet<StereotypeId>();
      for (var t : c.targets()) if (isA(child, t)) kinds.add(t);
      var matched = Set.copyOf(kinds);
      kinds.removeIf(k -> matched.stream().anyMatch(o -> !o.equals(k) && isA(o, k)));
      if (!kinds.isEmpty()) matching.put(c.role(), kinds);
    }
    return matching.entrySet().stream()
        .filter(
            e ->
                matching.values().stream()
                    .noneMatch(
                        other ->
                            other.stream()
                                .allMatch(
                                    o ->
                                        e.getValue().stream()
                                            .allMatch(k -> !k.equals(o) && isA(o, k)))))
        .map(Map.Entry::getKey)
        .toList();
  }

  /** The role an item of {@code child} is held in when none is stored, or null when ambiguous. */
  public String defaultRole(StereotypeId owner, StereotypeId child) {
    var roles = defaultRoles(owner, child);
    return roles.size() == 1 ? roles.getFirst() : null;
  }

  /**
   * The containment role {@code owner} holds {@code child} in: the stored {@code ownerRole}, else
   * its {@link #defaultRole}.
   */
  public String ownerRole(Item owner, Item child) {
    if (child.ownerRole() != null) return child.ownerRole();
    return defaultRole(owner.stereotype(), child.stereotype());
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

  /**
   * True if the endpoint field of {@code e} is list-valued: a feature chain whose last reference is
   * the endpoint.
   */
  public boolean endIsChain(StereotypeId stereotype, Role.Ends e) {
    return property(stereotype, e.key())
        .map(PropertyDescriptor::type)
        .filter(ValueType.Structure.class::isInstance)
        .flatMap(s -> ((ValueType.Structure) s).field(e.typeField()))
        .map(PropertyDescriptor::many)
        .orElse(false);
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
        .filter(DiagramType.Nesting::semantic)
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
    return constraintsOf.computeIfAbsent(
        id, k -> constraints.stream().filter(c -> isAnyOf(k, c.targets())).toList());
  }

  /**
   * The default fill of the package defining {@code presentation}: its manifest's {@code
   * defaultFill}, empty when the package sets none.
   */
  public Optional<String> defaultFill(Notation presentation) {
    var namespace = Ids.namespaceOf(presentation.id());
    return packages.stream()
        .filter(p -> p.id().value().equals(namespace))
        .findFirst()
        .map(p -> p.manifest().defaultFill());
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
