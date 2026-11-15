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
  record Membership(String name, UUID element, String visibility) {}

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
    return new Kerml(env, model, Implicit.kerml(), Set.of());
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

  public boolean isA(UUID id, String kermlStereotype) {
    return item(id).map(i -> isA(i, kermlStereotype)).orElse(false);
  }

  public boolean isA(Item item, String kermlStereotype) {
    return isA(item, new StereotypeId(KermlProfile.NS, kermlStereotype));
  }

  public boolean isA(Item item, StereotypeId stereotype) {
    return env.stereotype(item.stereotype()).isPresent()
        && env.stereotype(stereotype).isPresent()
        && env.isA(item.stereotype(), stereotype);
  }

  private final Map<List<String>, Optional<UUID>> implicitTargets = new HashMap<>();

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
    return owner == null ? null : env.defaultRole(owner.stereotype(), child.stereotype());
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
            if (NOT_MEMBERS.contains(role(c))) continue;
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
      if (feature && refs(item, "redefines").isEmpty()) out.addAll(implicitlyRedefined(item));
      var chain = refs(item, "chains");
      if (!chain.isEmpty()) out.add(chain.getLast());
      if (out.size() == typings) {
        var general = implicit.general(this, item);
        if (general != null && !general.equals(type)) out.add(general);
      }
    }
    var result = List.copyOf(new LinkedHashSet<>(out));
    generals.put(type, result);
    return result;
  }

  /**
   * The memberships {@code type} inherits from its generals: their non-private ones, transitively.
   */
  List<Membership> inherited(UUID type, Set<UUID> visiting) {
    if (!visiting.add(type)) return List.of();
    var out = new ArrayList<Membership>();
    for (var g : generals(type)) {
      if (waits(g)) throw new Postponed();
      // What g's own features redefine is replaced in g, so it is not inherited through g.
      var hidden = new HashSet<UUID>();
      for (var m : owned(g)) {
        if (redefining.contains(m.element())) throw new Postponed();
        hidden.addAll(redefinedBy(m.element()));
      }
      for (var m : owned(g)) if (!m.visibility().equals("private")) out.add(m);
      for (var m : inherited(g, visiting))
        if (!m.visibility().equals("private")
            && (includeRedefined || !hidden.contains(m.element()))) out.add(m);
    }
    visiting.remove(type);
    return out;
  }

  /** The features {@code feature} redefines, directly or through what those redefine. */
  Set<UUID> redefinedBy(UUID feature) {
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
   * The features a feature redefines without saying so (KerML 1.0 §8.4.4: the directed features of
   * a behavior or step redefine those of its generals, and end features redefine the ends of their
   * owner's generals): the same-named features of the same kind in the owner's generals.
   */
  List<UUID> implicitlyRedefined(Item feature) {
    boolean directed = feature.values().get("direction") != null;
    boolean end = feature.values().get("isEnd") instanceof Value.Bool b && b.value();
    if (feature.ownerId() == null || !(directed || end)) return List.of();
    var name = text(feature, "name");
    var owner = item(feature.ownerId()).orElse(null);
    if (name == null || owner == null) return List.of();
    if (directed && !end && !(isA(owner, "Behavior") || isA(owner, "Step"))) return List.of();
    var out = new ArrayList<UUID>();
    var seen = new HashSet<UUID>();
    var todo = new ArrayDeque<>(generals(owner.id()));
    while (!todo.isEmpty()) {
      var g = todo.pop();
      if (!seen.add(g)) continue;
      boolean found = false;
      for (var m : owned(g))
        if (m.name().equals(name) && !m.element().equals(feature.id())) {
          var other = item(m.element()).orElse(null);
          if (other == null) continue;
          boolean otherEnd = other.values().get("isEnd") instanceof Value.Bool ob && ob.value();
          if (end ? otherEnd : other.values().get("direction") != null) {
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
    if (!visiting.add(ns)) return List.of();
    var out = new ArrayList<Membership>();
    for (var c : children(ns)) {
      if (!isA(c, "Import")) continue;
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
          var name = effectiveName(target);
          if (name != null) out.add(new Membership(name, target, vis));
          if (recursive) out.addAll(recursiveMembers(target, vis, new HashSet<>()));
        }
      }
    }
    visiting.remove(ns);
    return out;
  }

  private List<Membership> recursiveMembers(UUID ns, String vis, Set<UUID> seen) {
    var out = new ArrayList<Membership>();
    if (!seen.add(ns) || !isA(ns, "Namespace")) return out;
    for (var m : owned(ns))
      if (m.visibility().equals("public")) {
        out.add(new Membership(m.name(), m.element(), vis));
        out.addAll(recursiveMembers(m.element(), vis, seen));
      }
    return out;
  }

  /** What is visible in {@code ns} from outside it: public owned, inherited and imported. */
  List<Membership> visibleFromOutside(UUID ns, Set<UUID> visiting) {
    var out = new ArrayList<Membership>();
    for (var m : owned(ns)) if (m.visibility().equals("public")) out.add(m);
    for (var m : inherited(ns, new HashSet<>())) if (m.visibility().equals("public")) out.add(m);
    for (var m : imported(ns, visiting)) if (m.visibility().equals("public")) out.add(m);
    return out;
  }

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
    var inh = named(inherited(ns, new HashSet<>()), name, exclude);
    if (!inh.isEmpty()) return pick(inh, name);
    var imp = named(imported(ns, new HashSet<>()), name, exclude);
    if (!imp.isEmpty()) return pick(imp, name);
    if (waits(ns)) throw new Postponed();
    return null;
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
    var found = named(visibleFromOutside(ns, new HashSet<>()), name, exclude);
    if (found.isEmpty()) {
      if (waits(ns)) throw new Postponed();
      return Resolution.missing("'" + name + "' is not a visible member of " + qualifiedName(ns));
    }
    return pick(found, name);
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
