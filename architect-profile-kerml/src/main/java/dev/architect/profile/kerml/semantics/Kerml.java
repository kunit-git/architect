package dev.architect.profile.kerml.semantics;

import dev.architect.model.generic.Item;
import dev.architect.model.generic.ItemLookup;
import dev.architect.model.generic.StereotypeId;
import dev.architect.model.generic.Value;
import dev.architect.profile.kerml.KermlProfile;
import dev.architect.profiles.ProfileEnvironment;
import java.util.*;

/**
 * The KerML semantic index of a model (ADR 0018, SV2-01): name resolution over items, the model's
 * own and those of the resident libraries. It knows owned memberships (names, short names and
 * aliases, with their visibility), imports (namespace and membership, recursive, with visibility),
 * inheritance (owned specializations, typings, subsettings, redefinitions and conjugations, plus
 * the implicit specializations of {@link Implicit}) and the global namespace (the top-level members
 * of every root namespace). A redefining feature without a name has the name of the feature it
 * redefines.
 *
 * <p>Lookup follows KerML 1.0 §8.2.3: the first segment of a qualified name is looked up in the
 * context namespace, then in each enclosing namespace, then in the global namespace; within a
 * namespace owned memberships come before inherited ones, and those before imported ones; later
 * segments see only what is visible from outside, unless the context is inside that namespace. A
 * feature chain {@code a.b} looks up {@code b} among the features visible in {@code a}. Unresolved
 * and ambiguous names are reported, never guessed.
 */
public final class Kerml {
  /** The outcome of a lookup: the element found, or why there is none. */
  public record Resolution(UUID element, List<UUID> candidates, String problem) {
    public static Resolution found(UUID id) {
      return new Resolution(id, List.of(id), null);
    }

    public static Resolution missing(String problem) {
      return new Resolution(null, List.of(), problem);
    }

    public boolean ok() {
      return element != null;
    }
  }

  /** A membership: the name it gives, its element and its visibility. */
  /** A membership; {@code depth} is how many generalizations away an inherited one comes from. */
  record Membership(String name, UUID element, String visibility, int depth) {
    Membership(String name, UUID element, String visibility) {
      this(name, element, visibility, 0);
    }

    Membership deeper() {
      return new Membership(name, element, visibility, depth + 1);
    }
  }

  /** Roles whose children are not memberships of their owner. */
  static final Set<String> NOT_MEMBERS = Set.of("chainFeatures", "specializations", "crossFeature");

  private final ProfileEnvironment env;
  private final ItemLookup model;
  private final Implicit implicit;
  private final Map<UUID, List<Item>> children = new HashMap<>();
  private final Map<UUID, List<Membership>> owned = new HashMap<>();
  private final Map<UUID, List<UUID>> generals = new HashMap<>();
  private final Map<UUID, String> effectiveNames = new HashMap<>();
  private final Set<UUID> unready;
  private UUID ignored;
  private Set<UUID> redefining = Set.of();
  private boolean includeRedefined;

  /**
   * {@code lookup} seeing inherited features that a general already redefined: the target of a
   * redefinition or subsetting may be any feature of a general type, not only the visible ones.
   */
  public <T> T seeingRedefined(java.util.function.Supplier<T> lookup) {
    var before = includeRedefined;
    includeRedefined = true;
    try {
      return lookup.get();
    } finally {
      includeRedefined = before;
    }
  }

  private List<Membership> global;

  private Kerml(ProfileEnvironment env, ItemLookup model, Implicit implicit, Set<UUID> unready) {
    this.env = env;
    this.model = model;
    this.implicit = implicit;
    this.unready = unready;
  }

  /**
   * The index of {@code model} (which may include resident library items) under {@code env}, with
   * KerML's implicit specializations.
   */
  public static Kerml of(ProfileEnvironment env, ItemLookup model) {
    return new Kerml(
        env, model, dev.architect.profile.kerml.KermlSemantics.implicit(env), Set.of());
  }

  // Values must be weak too: a Kerml holds its model, which is also the weak map's key.
  private static final Map<ItemLookup, java.lang.ref.WeakReference<Kerml>> CACHE =
      Collections.synchronizedMap(new WeakHashMap<>());

  /**
   * The index of {@code model} shared by validation, derivations and edit policies, kept while the
   * snapshot lives (a snapshot never changes). Its lookups fill caches: callers synchronize on it.
   */
  public static Kerml cached(ProfileEnvironment env, ItemLookup model) {
    var reference = CACHE.get(model);
    var cached = reference == null ? null : reference.get();
    if (cached != null && cached.env == env) return cached;
    var kerml = of(env, model);
    CACHE.put(model, new java.lang.ref.WeakReference<>(kerml));
    return kerml;
  }

  /** The index with a language's implicit specializations (SysML's, for SysML models). */
  public static Kerml of(ProfileEnvironment env, ItemLookup model, Implicit implicit) {
    return new Kerml(env, model, implicit, Set.of());
  }

  /**
   * An index for resolving references while they are being read: namespaces in {@code unready}
   * still have unresolved imports or generals, so a lookup that would pass them by without a match
   * is postponed rather than continued outward.
   */
  public static Kerml reading(
      ProfileEnvironment env,
      ItemLookup model,
      Implicit implicit,
      Set<UUID> unready,
      Set<UUID> redefining) {
    var k = new Kerml(env, model, implicit, unready);
    k.redefining = redefining;
    return k;
  }

  /**
   * {@code lookup} with {@code ns} treated as ready: the namespace whose own imports or generals
   * are being resolved does not wait for itself.
   */
  public <T> T ignoring(UUID ns, java.util.function.Supplier<T> lookup) {
    var before = ignored;
    ignored = ns;
    try {
      return lookup.get();
    } finally {
      ignored = before;
    }
  }

  private boolean waits(UUID ns) {
    return !ns.equals(ignored) && unready.contains(ns);
  }

  /**
   * The target of a redefinition, subsetting, reference or cross subsetting (with {@code feature}):
   * what the name denotes as usual, else a feature of a general that another one already redefined
   * (KerML allows redefining it again, {@code assoc InsideOf ... redefines source}).
   */
  public static Resolution featureTarget(
      Kerml kerml, boolean feature, List<String> name, UUID context, UUID exclude) {
    var before = kerml.targetLookup;
    kerml.targetLookup = feature;
    try {
      return featureTargetLookup(kerml, feature, name, context, exclude);
    } finally {
      kerml.targetLookup = before;
    }
  }

  private boolean targetLookup;

  private static Resolution featureTargetLookup(
      Kerml kerml, boolean feature, List<String> name, UUID context, UUID exclude) {
    var r = kerml.resolve(name, context, exclude);
    if (!feature || r.ok() || !r.candidates().isEmpty()) return r;
    var hidden = kerml.seeingRedefined(() -> kerml.resolve(name, context, exclude));
    return hidden.ok() ? hidden : r;
  }

  /** A signal that a lookup must wait for a namespace that is not ready. */
  public static final class Postponed extends RuntimeException {
    Postponed() {
      super(null, null, false, false);
    }
  }

  // ---- structure ------------------------------------------------------------------------------

  public Optional<Item> item(UUID id) {
    return model.item(id).or(() -> env.residentItem(id));
  }

  /** The items owned by {@code id}, in order. */
  public List<Item> children(UUID id) {
    return children.computeIfAbsent(
        id,
        k -> {
          var list = new ArrayList<>(model.children(k));
          for (var r : env.residentChildren(k))
            if (list.stream().noneMatch(i -> i.id().equals(r.id()))) list.add(r);
          list.sort(
              Comparator.comparing(
                      Item::order,
                      Comparator.nullsFirst(
                          Comparator.<dev.architect.model.OrderKey>naturalOrder()))
                  .thenComparing(Item::id));
          return List.copyOf(list);
        });
  }

  /** The environment this semantic model resolves stereotypes in. */
  public ProfileEnvironment environment() {
    return env;
  }

  public boolean isA(UUID id, String kermlStereotype) {
    return item(id).map(i -> isA(i, kermlStereotype)).orElse(false);
  }

  public boolean isA(Item item, String kermlStereotype) {
    return isA(
        item, kermlIds.computeIfAbsent(kermlStereotype, k -> new StereotypeId(KermlProfile.NS, k)));
  }

  public boolean isA(Item item, StereotypeId stereotype) {
    return kinds
        .computeIfAbsent(item.stereotype(), k -> new HashMap<>())
        .computeIfAbsent(
            stereotype,
            s ->
                env.stereotype(item.stereotype()).isPresent()
                    && env.stereotype(s).isPresent()
                    && env.isA(item.stereotype(), s));
  }

  // Kind questions repeat for every element: answered once per index.
  private final Map<String, StereotypeId> kermlIds = new HashMap<>();
  private final Map<StereotypeId, Map<StereotypeId, Boolean>> kinds = new HashMap<>();
  private final Map<List<StereotypeId>, Optional<String>> defaultRoles = new HashMap<>();

  /** True if {@code item} relates exactly two ends: its own end features, or its connector ends. */
  boolean isBinary(Item item) {
    if (item.values().get("ends") instanceof Value.Many m) return m.values().size() == 2;
    int ends = 0;
    for (var c : children(item.id()))
      if (c.values().get("isEnd") instanceof Value.Bool b && b.value()) ends++;
    return ends == 2;
  }

  private final Map<List<String>, Optional<UUID>> implicitTargets = new HashMap<>();

  /** The global element named {@code qualified} (a library type), cached; null when absent. */
  public UUID libraryElement(List<String> qualified) {
    return implicitTarget(qualified);
  }

  /** The library element an implicit specialization names, by its qualified name. */
  UUID implicitTarget(List<String> qualified) {
    var cached = implicitTargets.get(qualified);
    if (cached != null) return cached.orElse(null);
    UUID found = null;
    try {
      var r = resolve(qualified, null, null);
      if (r.ok()) found = r.element();
    } catch (Postponed p) {
      return null;
    }
    implicitTargets.put(qualified, Optional.ofNullable(found));
    return found;
  }

  /** The containment role {@code child} has under its owner. */
  public String role(Item child) {
    if (child.ownerRole() != null) return child.ownerRole();
    if (child.ownerId() == null) return null;
    var owner = item(child.ownerId()).orElse(null);
    if (owner == null) return null;
    return defaultRoles
        .computeIfAbsent(
            List.of(owner.stereotype(), child.stereotype()),
            k -> Optional.ofNullable(env.defaultRole(k.get(0), k.get(1))))
        .orElse(null);
  }

  // ---- names ----------------------------------------------------------------------------------

  static String text(Item i, String key) {
    return i.values().get(key) instanceof Value.Text t ? t.value() : null;
  }

  static List<UUID> refs(Item i, String key) {
    var v = i.values().get(key);
    var out = new ArrayList<UUID>();
    if (v instanceof Value.Ref r) out.add(r.target());
    else if (v instanceof Value.Many m)
      for (var x : m.values()) if (x instanceof Value.Ref r) out.add(r.target());
    return out;
  }

  /**
   * The name of an element: its declared name, else (for a feature that redefines) the effective
   * name of the first feature it redefines.
   */
  public String effectiveName(UUID id) {
    if (effectiveNames.containsKey(id)) return effectiveNames.get(id);
    effectiveNames.put(id, null); // cycle guard
    var item = item(id).orElse(null);
    String name = null;
    if (item != null) {
      name = text(item, "name");
      if (name == null) {
        var redefined = refs(item, "redefines");
        if (!redefined.isEmpty()) name = effectiveName(redefined.getFirst());
      }
      // A chained feature is named by its last chaining feature (KerML 1.0 §8.3.3.3.4); a usage
      // only referencing another (SysML 'perform startVehicle.turnVehicleOn') by what it
      // references.
      var chain = refs(item, "chains");
      if (name == null && !chain.isEmpty()) name = effectiveName(chain.getLast());
      if (name == null)
        for (var key : implicit.referenceProperties()) {
          if (implicit.unnamedReferences().contains(key)) continue;
          var r = refs(item, key);
          if (!r.isEmpty()) {
            name = effectiveName(r.getFirst());
            break;
          }
        }
    }
    effectiveNames.put(id, name);
    return name;
  }

  private static String visibility(Item i) {
    var v = i.values().get("visibility");
    return v instanceof Value.Literal l ? l.name() : "public";
  }

  /** The owned memberships of a namespace: its named members, short names and aliases. */
  List<Membership> owned(UUID ns) {
    return owned.computeIfAbsent(
        ns,
        k -> {
          var out = new ArrayList<Membership>();
          for (var c : children(k)) {
            var role = role(c);
            // A transition's trigger payload is a feature of the transition (SysML 2.0).
            if ("trigger".equals(role)) {
              for (var p : children(c.id()))
                if ("payloadParameter".equals(role(p)) && effectiveName(p.id()) != null)
                  out.add(new Membership(effectiveName(p.id()), p.id(), "public"));
              continue;
            }
            if (role != null && NOT_MEMBERS.contains(role)) continue;
            if (isA(c, "Import")) continue;
            var vis = visibility(c);
            if (isA(c, "Membership")) {
              var target = refs(c, "memberElement");
              if (!target.isEmpty()) {
                if (text(c, "name") != null)
                  out.add(new Membership(text(c, "name"), target.getFirst(), vis));
                if (text(c, "shortName") != null)
                  out.add(new Membership(text(c, "shortName"), target.getFirst(), vis));
              }
              continue;
            }
            var name = effectiveName(c.id());
            if (name != null) out.add(new Membership(name, c.id(), vis));
            var shortName = text(c, "shortName");
            if (shortName != null) out.add(new Membership(shortName, c.id(), vis));
          }
          // A named connector end ('connect lugNutCompositePort ::> wheel1.lugNutCompositePort')
          // is a member of its connector; it stands for the feature it references, whose members
          // a chain through the end reaches.
          var connector = item(k).orElse(null);
          if (connector != null
              && isA(connector, "Connector")
              && connector.values().get("ends") instanceof Value.Many ends)
            for (var end : ends.values())
              if (end instanceof Value.Struct st
                  && st.fields().get("name") instanceof Value.Text n
                  && st.fields().get("chain") instanceof Value.Many chain
                  && !chain.values().isEmpty()
                  && chain.values().getLast() instanceof Value.Ref last)
                out.add(new Membership(n.value(), last.target(), "public"));
          return List.copyOf(out);
        });
  }

  /**
   * The general types of a type: its owned specializations' generals, a feature's types, subsetted,
   * redefined and referenced features, its conjugated type, else its implicit general.
   */
  public List<UUID> generals(UUID type) {
    var cached = generals.get(type);
    if (cached != null) return cached;
    var item = item(type).orElse(null);
    var out = new ArrayList<UUID>();
    if (item != null) {
      for (var c : children(type))
        if (isA(c, "Specialization") && refs(c, "specific").contains(type))
          out.addAll(refs(c, "general"));
      boolean feature = isA(item, "Feature");
      // A feature's typing does not stop its implicit subsetting (of Base::things); its own
      // subsettings, redefinitions, references and chains do.
      int typings = 0;
      if (feature) {
        typings = refs(item, "types").size();
        out.addAll(refs(item, "types"));
      }
      for (var key : List.of("subsets", "redefines", "references", "conjugates"))
        out.addAll(refs(item, key));
      for (var key : implicit.referenceProperties()) out.addAll(refs(item, key));
      if (feature && refs(item, "redefines").isEmpty()) out.addAll(implicitlyRedefined(item));
      var chain = refs(item, "chains");
      if (!chain.isEmpty()) out.add(chain.getLast());
      // The implied general (Parts::Part for a part definition) is added unless the type
      // already specializes it through its own generals (SysML 2.0 §8.4, KerML 1.0 §8.4). A
      // feature keeps KerML's rule: its typings alone do not count.
      // The generals of its context (a composite action of an action subsets subactions) come
      // first; the general of its kind is then usually implied by them.
      var candidates = new ArrayList<UUID>(implicit.contextual(this, item));
      var general = implicit.general(this, item);
      if (general != null) candidates.add(general);
      int explicit = out.size();
      for (var g : candidates) {
        if (g.equals(type)) continue;
        boolean needed =
            feature
                    && isA(item, new StereotypeId(KermlProfile.NS, "Feature"))
                    && implicitOnlyWhenBare(item)
                ? explicit == typings
                : !reaches(type, out, g);
        if (needed) out.add(g);
      }
    }
    var result = List.copyOf(new LinkedHashSet<>(out));
    generals.put(type, result);
    return result;
  }

  /**
   * True if {@code feature} is composite: stored for a KerML feature; for a language's usage
   * (SysML), unless it is a reference, directed or an end.
   */
  public boolean isComposite(Item feature) {
    var v = feature.values();
    if (feature.stereotype().namespace().equals(KermlProfile.NS))
      return v.get("isComposite") instanceof Value.Bool b && b.value();
    if (v.get("isReference") instanceof Value.Bool b && b.value()) return false;
    if (v.get("direction") != null) return false;
    return !(v.get("isEnd") instanceof Value.Bool e && e.value());
  }

  /** KerML features take their implied subsetting only without subsettings of their own. */
  private boolean implicitOnlyWhenBare(Item item) {
    return item.stereotype().namespace().equals(KermlProfile.NS);
  }

  private final Set<UUID> computingGenerals = new HashSet<>();

  /** True if one of {@code from} is {@code target} or specializes it, transitively. */
  private boolean reaches(UUID type, List<UUID> from, UUID target) {
    if (!computingGenerals.add(type)) return true; // a cycle: add nothing more
    try {
      var seen = new HashSet<UUID>();
      var todo = new ArrayDeque<>(from);
      while (!todo.isEmpty()) {
        var g = todo.pop();
        if (g.equals(target)) return true;
        if (!seen.add(g) || computingGenerals.contains(g)) continue;
        todo.addAll(generals(g));
      }
      return false;
    } finally {
      computingGenerals.remove(type);
    }
  }

  /**
   * The memberships {@code type} inherits from its generals: their non-private ones, transitively.
   */
  private final Map<UUID, List<Membership>> inheritedCache = new HashMap<>();

  private final Map<UUID, List<Membership>> inheritedAllCache = new HashMap<>();
  private final Map<UUID, List<Membership>> importedCache = new HashMap<>();

  List<Membership> inherited(UUID type, Set<UUID> visiting) {
    // A complete answer (no postponement, no cycle cut short) is kept for this index.
    var cache = includeRedefined ? inheritedAllCache : inheritedCache;
    var cached = cache.get(type);
    if (cached != null) return cached;
    boolean top = visiting.isEmpty();
    var result = inheritedUncached(type, visiting);
    if (top) cache.put(type, result);
    return result;
  }

  private List<Membership> inheritedUncached(UUID type, Set<UUID> visiting) {
    if (!visiting.add(type)) return List.of();
    var out = new ArrayList<Membership>();
    for (var g : generals(type)) {
      if (waits(g)) throw new Postponed();
      // What g's own features redefine is replaced in g, so it is not inherited through g.
      var hidden = new HashSet<UUID>();
      if (pendingRedefinition(g, null)) throw new Postponed();
      for (var m : owned(g)) hidden.addAll(redefinedBy(m.element()));
      for (var m : owned(g)) if (!m.visibility().equals("private")) out.add(m.deeper());
      for (var m : inherited(g, visiting))
        if (!m.visibility().equals("private")
            && (includeRedefined || !hidden.contains(m.element()))) out.add(m.deeper());
    }
    visiting.remove(type);
    return out;
  }

  /**
   * True if an unnamed member of {@code ns} other than {@code exclude} redefines a feature not
   * resolved yet: its name (and so what it hides) is not known until then.
   */
  private boolean pendingRedefinition(UUID ns, UUID exclude) {
    if (redefining.isEmpty()) return false;
    for (var c : children(ns))
      if (!c.id().equals(exclude)
          && !c.id().equals(ignored)
          && redefining.contains(c.id())
          && text(c, "name") == null) return true;
    return false;
  }

  /** The features {@code feature} redefines, directly or through what those redefine. */
  public Set<UUID> redefinedBy(UUID feature) {
    var out = new LinkedHashSet<UUID>();
    var todo = new ArrayDeque<UUID>(List.of(feature));
    while (!todo.isEmpty()) {
      var f = todo.pop();
      var item = item(f).orElse(null);
      if (item == null) continue;
      var explicit = refs(item, "redefines");
      for (var r : explicit.isEmpty() ? implicitlyRedefined(item) : explicit)
        if (out.add(r)) todo.push(r);
    }
    return out;
  }

  /**
   * The features a feature redefines without saying so: the same-named features of the same kind in
   * the owner's generals for the directed features of a behavior or step and for end features
   * (KerML 1.0 §8.4.4), and for the features of a metadata feature's body (KerML 1.0 §8.4.4.13);
   * the feature in the same role for a language's redefining roles (SysML: a subject).
   */
  List<UUID> implicitlyRedefined(Item feature) {
    if (feature.ownerId() == null) return List.of();
    var owner = item(feature.ownerId()).orElse(null);
    if (owner == null) return List.of();
    boolean directed = feature.values().get("direction") != null;
    boolean end = feature.values().get("isEnd") instanceof Value.Bool b && b.value();
    var role = role(feature);
    boolean byRole = role != null && implicit.redefiningRoles().contains(role);
    boolean metadata = !byRole && isA(owner, "MetadataFeature");
    if (directed && !end && !byRole && !metadata && !(isA(owner, "Behavior") || isA(owner, "Step")))
      directed = false;
    if (!(directed || end || byRole || metadata)) return List.of();
    var name = text(feature, "name");
    if (name == null && !byRole) return List.of();
    var out = new ArrayList<UUID>();
    var seen = new HashSet<UUID>();
    var todo = new ArrayDeque<>(generals(owner.id()));
    while (!todo.isEmpty()) {
      var g = todo.pop();
      if (!seen.add(g)) continue;
      boolean found = false;
      if (byRole) {
        for (var c : children(g))
          if (role.equals(role(c)) && !c.id().equals(feature.id())) {
            out.add(c.id());
            found = true;
          }
      } else
        for (var m : owned(g))
          if (m.name().equals(name) && !m.element().equals(feature.id())) {
            var other = item(m.element()).orElse(null);
            if (other == null) continue;
            boolean otherEnd = other.values().get("isEnd") instanceof Value.Bool ob && ob.value();
            boolean same =
                metadata
                    ? isA(other, "Feature")
                    : end ? otherEnd : other.values().get("direction") != null;
            if (same) {
              out.add(m.element());
              found = true;
            }
          }
      if (!found) todo.addAll(generals(g));
    }
    return out;
  }

  /** The memberships the imports of {@code ns} bring in, with the visibility of each import. */
  List<Membership> imported(UUID ns, Set<UUID> visiting) {
    var cached = importedCache.get(ns);
    if (cached != null) return cached;
    boolean top = visiting.isEmpty();
    var result = importedUncached(ns, visiting);
    if (top) importedCache.put(ns, result);
    return result;
  }

  private List<Membership> importedUncached(UUID ns, Set<UUID> visiting) {
    if (!visiting.add(ns)) return List.of();
    var out = new ArrayList<Membership>();
    for (var c : children(ns)) if (isA(c, "Import")) out.addAll(importedBy(c, visiting));
    visiting.remove(ns);
    return out;
  }

  /**
   * The elements the import {@code importId} imports, in order and without repeats: a namespace
   * import's visible members, a membership import's member, each with what they own and import when
   * it is recursive (a SysML view's exposed elements before its filters). Empty if it is not an
   * import.
   */
  public List<UUID> importedElements(UUID importId) {
    var c = item(importId).orElse(null);
    if (c == null || !isA(c, "Import")) return List.of();
    var out = new LinkedHashSet<UUID>();
    var ns = c.ownerId();
    var visiting = new HashSet<UUID>();
    if (ns != null) visiting.add(ns);
    for (var m : importedBy(c, visiting)) out.add(m.element());
    return List.copyOf(out);
  }

  /** The memberships one import contributes. */
  private List<Membership> importedBy(Item c, Set<UUID> visiting) {
    var out = new ArrayList<Membership>();
    var vis = visibility(c);
    boolean recursive = c.values().get("isRecursive") instanceof Value.Bool b && b.value();
    if (isA(c, "NamespaceImport")) {
      for (var target : refs(c, "importedNamespace")) {
        if (waits(target)) throw new Postponed();
        for (var m : visibleFromOutside(target, visiting)) {
          out.add(new Membership(m.name(), m.element(), vis));
          if (recursive) out.addAll(recursiveMembers(m.element(), vis, new HashSet<>()));
        }
      }
    } else if (isA(c, "MembershipImport")) {
      for (var target : refs(c, "importedMembership")) {
        // An import of an alias imports the alias: its name for its element (SV2-02).
        var imported = item(target).orElse(null);
        if (imported != null && isA(imported, "Membership")) {
          var element = refs(imported, "memberElement");
          if (!element.isEmpty() && text(imported, "name") != null)
            out.add(new Membership(text(imported, "name"), element.getFirst(), vis));
          continue;
        }
        var name = effectiveName(target);
        if (name != null) out.add(new Membership(name, target, vis));
        // The membership is imported with both its names ('import P::mop' for <mop>).
        var shortName = item(target).map(t -> text(t, "shortName")).orElse(null);
        if (shortName != null) out.add(new Membership(shortName, target, vis));
        if (recursive) out.addAll(recursiveMembers(target, vis, new HashSet<>()));
      }
    }
    return out;
  }

  /**
   * The visible memberships of the namespaces {@code ns} owns, recursively (KerML 1.0 §8.3.2.4.5: a
   * recursive import also imports what nested namespaces publicly import).
   */
  private List<Membership> recursiveMembers(UUID ns, String vis, Set<UUID> seen) {
    var out = new ArrayList<Membership>();
    if (!seen.add(ns) || !isA(ns, "Namespace")) return out;
    for (var m : owned(ns))
      if (m.visibility().equals("public")) {
        out.add(new Membership(m.name(), m.element(), vis));
        out.addAll(recursiveMembers(m.element(), vis, seen));
      }
    for (var m : imported(ns, new HashSet<>()))
      if (m.visibility().equals("public"))
        out.add(new Membership(m.name(), m.element(), vis, IMPORTED));
    return out;
  }

  /** What is visible in {@code ns} from outside it: public owned, inherited and imported. */
  List<Membership> visibleFromOutside(UUID ns, Set<UUID> visiting) {
    var out = new ArrayList<Membership>();
    for (var m : owned(ns)) if (m.visibility().equals("public")) out.add(m);
    for (var m : inherited(ns, new HashSet<>())) if (m.visibility().equals("public")) out.add(m);
    // Imported members come after inherited ones.
    for (var m : imported(ns, visiting))
      if (m.visibility().equals("public"))
        out.add(new Membership(m.name(), m.element(), m.visibility(), IMPORTED));
    return out;
  }

  static final int IMPORTED = 1000;

  /** The top-level members of every root namespace, public ones only. */
  List<Membership> global() {
    if (global == null) {
      var out = new ArrayList<Membership>();
      var roots = new ArrayList<UUID>();
      for (var i : model.items()) if (i.ownerId() == null) roots.add(i.id());
      for (var r : env.residentLookup().items())
        if (r.ownerId() == null) {
          var name = effectiveName(r.id());
          if (name != null && visibility(r).equals("public"))
            out.add(new Membership(name, r.id(), "public"));
          var shortName = text(r, "shortName");
          if (shortName != null) out.add(new Membership(shortName, r.id(), "public"));
        }
      for (var root : roots) {
        if (isA(root, "Package") || !isA(root, "Namespace")) {
          var name = effectiveName(root);
          if (name != null) out.add(new Membership(name, root, "public"));
          continue;
        }
        for (var m : owned(root)) if (!m.visibility().equals("private")) out.add(m);
      }
      global = List.copyOf(out);
    }
    return global;
  }

  // ---- lookup ---------------------------------------------------------------------------------

  /** True if {@code context} is {@code ns} or nested in it. */
  public boolean inside(UUID context, UUID ns) {
    for (var c = context; c != null; c = item(c).map(Item::ownerId).orElse(null))
      if (c.equals(ns)) return true;
    return false;
  }

  private static List<UUID> named(List<Membership> ms, String name, UUID exclude) {
    var out = new LinkedHashSet<UUID>();
    for (var m : ms)
      if (m.name().equals(name) && !m.element().equals(exclude)) out.add(m.element());
    return List.copyOf(out);
  }

  private Resolution pick(List<UUID> found, String name) {
    if (found.size() > 1) {
      // A feature found together with one that redefines it is replaced by that one.
      var replaced = new HashSet<UUID>();
      for (var f : found) replaced.addAll(redefinedBy(f));
      var kept = found.stream().filter(f -> !replaced.contains(f)).toList();
      if (!kept.isEmpty()) found = kept;
    }
    if (found.size() == 1) return Resolution.found(found.getFirst());
    var names = found.stream().map(f -> String.valueOf(qualifiedName(f))).toList();
    return new Resolution(null, found, "'" + name + "' is ambiguous: " + names);
  }

  /**
   * The element {@code name} denotes from inside {@code ns} (all visibilities), or null when
   * nothing there has the name. {@code exclude} is never the answer (a feature that redefines a
   * feature of the same name).
   */
  private Resolution local(UUID ns, String name, UUID exclude) {
    var own = named(owned(ns), name, exclude);
    if (!own.isEmpty()) return pick(own, name);
    // An unnamed redefinition still being read may turn out to have the name. A redefinition's
    // own target is inherited, so siblings do not wait for each other.
    if (!targetLookup && pendingRedefinition(ns, exclude)) throw new Postponed();
    var inh = nearest(inherited(ns, new HashSet<>()), name, exclude);
    if (!inh.isEmpty()) return firstOf(inh, name, "generals");
    var imp = named(imported(ns, new HashSet<>()), name, exclude);
    if (!imp.isEmpty()) return firstImported(imp, name);
    if (waits(ns)) throw new Postponed();
    return null;
  }

  /**
   * The elements named {@code name} among inherited memberships that come from the nearest
   * generals: a general's own features before what it inherits (KerML's lookup order).
   */
  private static List<UUID> nearest(List<Membership> ms, String name, UUID exclude) {
    int best = Integer.MAX_VALUE;
    for (var m : ms)
      if (m.name().equals(name) && !m.element().equals(exclude)) best = Math.min(best, m.depth());
    var out = new LinkedHashSet<UUID>();
    for (var m : ms)
      if (m.name().equals(name) && !m.element().equals(exclude) && m.depth() == best)
        out.add(m.element());
    return List.copyOf(out);
  }

  /**
   * Imports that bring in different elements of the same name: the first import's, with a note
   * naming the others (reported, not guessed silently).
   */
  private Resolution firstImported(List<UUID> found, String name) {
    return firstOf(found, name, "imports");
  }

  /**
   * Several {@code from} (generals at the same distance, or imports) bring in different elements
   * named {@code name}: KerML's order decides (the first specialization, the first import), and a
   * note names the others.
   */
  private Resolution firstOf(List<UUID> found, String name, String from) {
    var r = pick(found, name);
    if (r.ok()) return r;
    var names = found.stream().map(f -> String.valueOf(qualifiedName(f))).toList();
    return new Resolution(
        found.getFirst(),
        found,
        "'" + name + "' comes from several " + from + "; the first is used: " + names);
  }

  /**
   * Resolves the qualified name {@code segments} written in {@code context}; {@code exclude} is
   * never the answer.
   *
   * @throws Postponed while reading, when the answer depends on a namespace that is not ready
   */
  public Resolution resolve(List<String> segments, UUID context, UUID exclude) {
    Resolution first = null;
    var name = segments.getFirst();
    for (var ns = context; ns != null; ns = item(ns).map(Item::ownerId).orElse(null)) {
      if (!isA(ns, "Namespace")) continue;
      first = local(ns, name, exclude);
      if (first != null) break;
    }
    if (first == null) {
      var g = named(global(), name, exclude);
      if (g.isEmpty()) return Resolution.missing("'" + name + "' is not visible here");
      first = pick(g, name);
    }
    if (!first.ok()) return first;
    var current = first.element();
    for (int i = 1; i < segments.size(); i++) {
      var next = member(current, segments.get(i), context, exclude);
      if (!next.ok()) return next;
      current = next.element();
    }
    return Resolution.found(current);
  }

  /**
   * The member {@code name} of {@code ns} as seen from {@code context}: everything when the context
   * is inside {@code ns}, else what is visible from outside. For a feature chain step, {@code ns}
   * is the previous feature.
   */
  public Resolution member(UUID ns, String name, UUID context, UUID exclude) {
    if (context != null && inside(context, ns)) {
      var r = local(ns, name, exclude);
      return r != null
          ? r
          : Resolution.missing("'" + name + "' is not a member of " + qualifiedName(ns));
    }
    var visible = visibleFromOutside(ns, new HashSet<>());
    var found = named(visible.stream().filter(m -> m.depth() == 0).toList(), name, exclude);
    if (found.isEmpty()) {
      found = nearest(visible, name, exclude);
      if (!found.isEmpty()) return firstOf(found, name, "generals");
    }
    if (found.isEmpty()) {
      if (waits(ns)) throw new Postponed();
      return Resolution.missing("'" + name + "' is not a visible member of " + qualifiedName(ns));
    }
    return pick(found, name);
  }

  /**
   * What an import by membership of {@code segments} imports: the alias membership when the last
   * name is an alias, else the element (SV2-02: an import of an alias keeps the alias).
   */
  public Resolution importTarget(List<String> segments, UUID context) {
    var r = resolve(segments, context, null);
    if (!r.ok() || segments.size() < 2) return r;
    var ns = resolve(segments.subList(0, segments.size() - 1), context, null);
    if (!ns.ok()) return r;
    var last = segments.getLast();
    for (var c : children(ns.element()))
      if (isA(c, "Membership")
          && last.equals(text(c, "name"))
          && refs(c, "memberElement").contains(r.element())) return Resolution.found(c.id());
    return r;
  }

  // ---- derived features -----------------------------------------------------------------------

  /** The types {@code type} specializes, transitively, itself excluded; nearest first. */
  public List<UUID> supertypes(UUID type) {
    var out = new LinkedHashSet<UUID>();
    var todo = new ArrayDeque<>(generals(type));
    while (!todo.isEmpty()) {
      var t = todo.removeFirst();
      if (!t.equals(type) && out.add(t)) todo.addAll(generals(t));
    }
    return List.copyOf(out);
  }

  /** True if {@code type} is {@code general} or specializes it, transitively. */
  public boolean specializes(UUID type, UUID general) {
    var seen = new HashSet<UUID>();
    var todo = new ArrayDeque<UUID>(List.of(type));
    while (!todo.isEmpty()) {
      var t = todo.pop();
      if (t.equals(general)) return true;
      if (seen.add(t)) todo.addAll(generals(t));
    }
    return false;
  }

  /**
   * The types of a feature (KerML 1.0 §8.3.3.3: Feature::type): its typings and the types of the
   * features it subsets, redefines, references or ends a chain with, transitively; the most
   * specific ones only, in the order found.
   */
  public List<UUID> effectiveTypes(UUID feature) {
    var found = new LinkedHashSet<UUID>();
    var seen = new HashSet<UUID>();
    var todo = new ArrayDeque<UUID>(List.of(feature));
    while (!todo.isEmpty()) {
      var f = todo.removeFirst();
      if (!seen.add(f)) continue;
      var item = item(f).orElse(null);
      if (item == null) continue;
      found.addAll(refs(item, "types"));
      for (var key : List.of("subsets", "redefines", "references")) todo.addAll(refs(item, key));
      for (var key : implicit.referenceProperties()) todo.addAll(refs(item, key));
      var chain = refs(item, "chains");
      if (!chain.isEmpty()) todo.add(chain.getLast());
      if (refs(item, "redefines").isEmpty()) todo.addAll(implicitlyRedefined(item));
    }
    var out = new ArrayList<UUID>();
    for (var t : found) {
      boolean general = false;
      for (var other : found)
        if (!other.equals(t) && specializes(other, t) && !specializes(t, other)) {
          general = true;
          break;
        }
      if (!general) out.add(t);
    }
    return List.copyOf(out);
  }

  /**
   * The features {@code type} inherits (KerML 1.0 §8.3.3.1: Type::inheritedMembership, features
   * only): those of its generals that are not private and that neither a general nor {@code type}
   * itself redefines, each once, nearest generals first.
   */
  public List<UUID> inheritedFeatures(UUID type) {
    var cached = inheritedFeatures.get(type);
    if (cached != null) return cached;
    var result = inheritedFeaturesUncached(type);
    inheritedFeatures.put(type, result);
    return result;
  }

  private final Map<UUID, List<UUID>> inheritedFeatures = new HashMap<>();

  private List<UUID> inheritedFeaturesUncached(UUID type) {
    var hidden = new HashSet<UUID>();
    for (var m : owned(type)) hidden.addAll(redefinedBy(m.element()));
    var out = new LinkedHashSet<UUID>();
    var ms = new ArrayList<>(inherited(type, new HashSet<>()));
    ms.sort(Comparator.comparingInt(Membership::depth));
    for (var m : ms)
      if (!hidden.contains(m.element())
          && isA(m.element(), "Feature")
          // A specialization cycle brings a type's own features back: they are not inherited.
          && !item(m.element()).map(f -> type.equals(f.ownerId())).orElse(false))
        out.add(m.element());
    return List.copyOf(out);
  }

  /**
   * The shortest name {@code target} resolves by from {@code context}: its effective name where
   * that resolves to it, else its qualified name from the outermost namespace; null when neither
   * does (an unnamed element, or one hidden from the context).
   */
  public List<String> nameFrom(UUID target, UUID context) {
    var name = effectiveName(target);
    if (name != null) {
      var r = resolve(List.of(name), context, null);
      if (r != null && r.ok() && target.equals(r.element())) return List.of(name);
    }
    var qualified = new ArrayList<String>();
    for (UUID at = target; at != null; ) {
      var item = item(at).orElse(null);
      if (item == null) return null;
      if (item.ownerId() == null && !isA(item, "Package")) break;
      var n = effectiveName(at);
      if (n == null) return null;
      qualified.addFirst(n);
      at = item.ownerId();
    }
    if (qualified.isEmpty()) return null;
    var r = resolve(qualified, context, null);
    return r != null && r.ok() && target.equals(r.element()) ? qualified : null;
  }

  /** The qualified name of an element, from its outermost named namespace; null for unnamed. */
  public String qualifiedName(UUID id) {
    var parts = new ArrayList<String>();
    for (var c = id; c != null; ) {
      var item = item(c).orElse(null);
      if (item == null) break;
      if (item.ownerId() == null && !isA(item, "Package") && isA(item, "Namespace")) break;
      var name = effectiveName(c);
      if (name == null) return null;
      parts.addFirst(name);
      c = item.ownerId();
    }
    return String.join("::", parts);
  }
}
