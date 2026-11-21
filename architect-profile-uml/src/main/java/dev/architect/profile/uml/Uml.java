package dev.architect.profile.uml;

import dev.architect.model.generic.Item;
import dev.architect.model.generic.ItemLookup;
import dev.architect.model.generic.StereotypeId;
import dev.architect.model.generic.Value;
import dev.architect.model.generic.Value.*;
import dev.architect.profiles.Ordering;
import dev.architect.profiles.ProfileEnvironment;
import java.lang.ref.WeakReference;
import java.util.*;

/**
 * A read-only UML view of one generic snapshot for the UML capabilities and adapters: items by UML
 * kind, their values, owned and referring items, and the derived semantics the format-1 helpers
 * computed (provided and required interfaces, connector scope and kind, activity, state machine and
 * interaction membership, object features). Everything is computed from the items and the profile
 * descriptors; nothing is stored. A view is cached per snapshot, which is immutable.
 */
public final class Uml {
  public static final String NS = UmlProfile.ID.value();

  // Values must be weak too: a Uml holds its snapshot, which is also the weak map's key.
  private static final Map<ItemLookup, WeakReference<Uml>> CACHE =
      Collections.synchronizedMap(new WeakHashMap<>());

  public final ProfileEnvironment env;
  public final ItemLookup model;
  private volatile Map<String, Map<UUID, List<Item>>> referrers;

  private Uml(ProfileEnvironment env, ItemLookup model) {
    this.env = env;
    this.model = model;
  }

  public static Uml of(ProfileEnvironment env, ItemLookup model) {
    var reference = CACHE.get(model);
    var cached = reference == null ? null : reference.get();
    if (cached != null && cached.env == env) return cached;
    var uml = new Uml(env, model);
    CACHE.put(model, new WeakReference<>(uml));
    return uml;
  }

  /**
   * The UML metaclass an item is an instance of: its stereotype's name in UML, else the nearest UML
   * stereotype it specializes, so a profile derived from UML (a SysML part property specializes
   * Property) gets UML's labels and signatures.
   */
  public String metaclass(Item item) {
    if (item.stereotype().namespace().equals(NS)) return item.stereotype().name();
    for (var s : env.linearization(item.stereotype()))
      if (s.namespace().equals(NS)) return s.name();
    return item.stereotype().name();
  }

  public static StereotypeId id(String name) {
    return new StereotypeId(NS, name);
  }

  // ---------------------------------------------------------------- items and values

  public Optional<Item> item(UUID id) {
    return id == null ? Optional.empty() : model.item(id);
  }

  public boolean is(Item item, String kind) {
    return item != null && env.isA(item.stereotype(), id(kind));
  }

  public boolean is(UUID id, String kind) {
    return item(id).map(i -> is(i, kind)).orElse(false);
  }

  /** The exact (most specific) UML kind's local name. */
  public static String kind(Item item) {
    return item.stereotype().name();
  }

  public static String text(Item item, String key) {
    return item.values().get(key) instanceof Text t ? t.value() : "";
  }

  public static String literal(Item item, String key) {
    return item.values().get(key) instanceof Literal l ? l.name() : "";
  }

  public static boolean bool(Item item, String key) {
    return item.values().get(key) instanceof Bool b && b.value();
  }

  public static UUID ref(Item item, String key) {
    return item.values().get(key) instanceof Ref r ? r.target() : null;
  }

  /** The targets of a single or many-valued reference, as stored. */
  public static List<UUID> refs(Item item, String key) {
    return targets(item.values().get(key));
  }

  private static List<UUID> targets(Value value) {
    return switch (value) {
      case Ref r -> List.of(r.target());
      case Many m ->
          m.values().stream().filter(v -> v instanceof Ref).map(v -> ((Ref) v).target()).toList();
      case null, default -> List.of();
    };
  }

  /** The targets of a reference, including references computed by the profile. */
  public List<UUID> references(Item item, String key) {
    return item == null ? List.of() : targets(env.value(model, item, key).orElse(null));
  }

  /** An object's classifiers (UML allows several, UB-S9), or an enumeration literal's. */
  public List<UUID> classifiers(Item instance) {
    return references(instance, "classifier");
  }

  /** A reference value, including references computed by the profile. */
  public UUID reference(Item item, String key) {
    return item != null && env.value(model, item, key).orElse(null) instanceof Ref r
        ? r.target()
        : null;
  }

  public Item follow(Item item, String key) {
    return item(reference(item, key)).orElse(null);
  }

  public Item owner(Item item) {
    return item == null ? null : item(item.ownerId()).orElse(null);
  }

  public String name(UUID id) {
    return item(id).map(i -> text(i, "name")).orElse("?");
  }

  /** The items {@code owner} owns of UML kind {@code kind}, in order (key, then ID). */
  public List<Item> children(UUID owner, String kind) {
    return contents(owner).stream().filter(i -> is(i, kind)).sorted(Ordering.ORDER).toList();
  }

  /**
   * What UML's queries read in {@code owner}: its children, or for an element of another model the
   * model references, only what that element exposes ({@link #exposed}). Never for ownership:
   * {@link #parts} and the generic structure use the model's own children.
   */
  public List<Item> contents(UUID owner) {
    var own = model.children(owner);
    if (!own.isEmpty()) return own;
    var foreign = model.foreignChildren(owner);
    return foreign.isEmpty() ? own : foreign.stream().filter(this::exposed).toList();
  }

  /**
   * True if another model sees this child of a foreign element: a port, generalization, interface
   * realization or usage that is neither private nor package-visible, which is the element's
   * contract (its ports and its provided and required interfaces, inherited ones included). Its
   * parts, connectors, behaviors and nested elements stay hidden.
   */
  public boolean exposed(Item child) {
    if (!is(child, "Port")
        && !is(child, "Generalization")
        && !is(child, "InterfaceRealization")
        && !is(child, "Usage")) return false;
    var visibility = literal(child, "visibility");
    return !visibility.equals("private") && !visibility.equals("package");
  }

  /** The items {@code owner} holds in containment role {@code role}, in order (key, then ID). */
  public List<Item> parts(Item owner, String role) {
    if (owner == null) return List.of();
    return model.children(owner.id()).stream()
        .filter(i -> role.equals(env.ownerRole(owner, i)))
        .sorted(Ordering.ORDER)
        .toList();
  }

  /** The first item {@code owner} holds in role {@code role}, or null. */
  public Item part(Item owner, String role) {
    var parts = parts(owner, role);
    return parts.isEmpty() ? null : parts.getFirst();
  }

  /** Items whose top-level reference {@code key} names {@code target}, by ID. */
  public List<Item> referrers(UUID target, String key) {
    var index = referrers;
    if (index == null) {
      var built = new HashMap<String, Map<UUID, List<Item>>>();
      for (var i : model.items())
        i.values()
            .forEach(
                (k, v) -> {
                  if (v instanceof Ref r)
                    built
                        .computeIfAbsent(k, x -> new HashMap<>())
                        .computeIfAbsent(r.target(), x -> new ArrayList<>())
                        .add(i);
                });
      referrers = index = built;
    }
    return index.getOrDefault(key, Map.of()).getOrDefault(target, List.of());
  }

  // ---------------------------------------------------------------- classifiers and components

  /** {@code id} and every classifier it specializes, transitively, nearest first. */
  public Set<UUID> generalsAndSelf(UUID id) {
    var seen = new LinkedHashSet<UUID>();
    var queue = new ArrayDeque<UUID>(List.of(id));
    while (!queue.isEmpty()) {
      var next = queue.poll();
      if (!seen.add(next)) continue;
      for (var g : children(next, "Generalization")) {
        var general = ref(g, "general");
        if (general != null) queue.add(general);
      }
    }
    return seen;
  }

  public record Interfaces(SortedSet<UUID> provided, SortedSet<UUID> required) {
    boolean isEmpty() {
      return provided.isEmpty() && required.isEmpty();
    }
  }

  /**
   * What a class, component, port or part provides and requires (ADR 0006): a class or component
   * its realizations' contracts and usages' suppliers, its generals' too, and a component what its
   * ports do; a port its interface type, or what its class or component type does, the other way
   * round when it is conjugated; a part what its type does.
   */
  public Interfaces interfaces(UUID id) {
    return interfaces(id, new HashSet<>());
  }

  private Interfaces interfaces(UUID id, Set<UUID> seen) {
    var provided = new TreeSet<UUID>();
    var required = new TreeSet<UUID>();
    var queue = new ArrayDeque<UUID>(List.of(id));
    while (!queue.isEmpty()) {
      var next = queue.poll();
      if (!seen.add(next)) continue;
      var element = item(next).orElse(null);
      if (element == null) continue;
      if (is(element, "Port")) {
        var type = follow(element, "type");
        var own = new Interfaces(new TreeSet<>(), new TreeSet<>());
        if (is(type, "Interface")) own.provided().add(type.id());
        else if (is(type, "Class") || is(type, "Component")) own = interfaces(type.id(), seen);
        boolean conjugated = bool(element, "isConjugated");
        provided.addAll(conjugated ? own.required() : own.provided());
        required.addAll(conjugated ? own.provided() : own.required());
      } else if (is(element, "Property")) {
        var type = ref(element, "type");
        if (type != null) queue.add(type);
      } else if (is(element, "Class") || is(element, "Component")) {
        for (var child : contents(next)) {
          if (is(child, "InterfaceRealization") && ref(child, "contract") != null)
            provided.add(ref(child, "contract"));
          else if (is(child, "Usage") && ref(child, "supplier") != null)
            required.add(ref(child, "supplier"));
          else if (is(child, "Generalization") && ref(child, "general") != null)
            queue.add(ref(child, "general"));
          else if (is(child, "Port") && is(element, "Component")) {
            var port = interfaces(child.id(), seen);
            provided.addAll(port.provided());
            required.addAll(port.required());
          }
        }
      }
    }
    return new Interfaces(provided, required);
  }

  /** What a classifier's own realizations and usages say, without inheritance or ports. */
  public Interfaces direct(UUID classifier) {
    var provided = new TreeSet<UUID>();
    var required = new TreeSet<UUID>();
    for (var child : contents(classifier)) {
      if (is(child, "InterfaceRealization") && ref(child, "contract") != null)
        provided.add(ref(child, "contract"));
      if (is(child, "Usage") && ref(child, "supplier") != null)
        required.add(ref(child, "supplier"));
    }
    return new Interfaces(provided, required);
  }

  public boolean satisfies(UUID provided, UUID required) {
    return generalsAndSelf(provided).contains(required);
  }

  public SortedSet<UUID> matched(Collection<UUID> provided, Collection<UUID> required) {
    var out = new TreeSet<UUID>();
    for (var r : required)
      for (var p : provided)
        if (satisfies(p, r)) {
          out.add(r);
          break;
        }
    return out;
  }

  /** "assembly" or "delegation" ({@link UmlStructure#kind}); empty without two attached ends. */
  public Optional<String> connectorKind(Item connector) {
    return UmlStructure.of(this).kind(connector);
  }

  // ---------------------------------------------------------------- behaviors

  /**
   * The activity a flow end is in ({@code containingActivity()}): its owner, through the action
   * owning a pin and the structured activity nodes enclosing a node; null outside activities.
   */
  public UUID activityOfNode(Item end) {
    var seen = new HashSet<UUID>();
    var owner = owner(end);
    while (is(owner, "Action") && seen.add(owner.id())) owner = owner(owner);
    return is(owner, "Activity") ? owner.id() : null;
  }

  /** The activity a partition belongs to, through enclosing partitions. */
  public Optional<UUID> activityOfPartition(UUID partition) {
    var seen = new HashSet<UUID>();
    var current = item(partition).orElse(null);
    while (is(current, "ActivityPartition") && seen.add(current.id())) current = owner(current);
    return is(current, "Activity") ? Optional.of(current.id()) : Optional.empty();
  }

  /** The state machine a region, vertex or transition belongs to. */
  public Optional<UUID> machineOf(UUID element) {
    var seen = new HashSet<UUID>();
    var current = item(element).orElse(null);
    while (current != null
        && !is(current, "StateMachine")
        && (is(current, "Region") || is(current, "Vertex") || is(current, "Transition"))
        && seen.add(current.id())) current = owner(current);
    return is(current, "StateMachine") ? Optional.of(current.id()) : Optional.empty();
  }

  /**
   * The interaction a lifeline, message, gate, fragment, operand, general ordering or guard belongs
   * to.
   */
  public Optional<UUID> interactionOf(UUID element) {
    var seen = new HashSet<UUID>();
    var current = item(element).orElse(null);
    while (current != null
        && !is(current, "Interaction")
        && (is(current, "Lifeline")
            || is(current, "Message")
            || is(current, "Gate")
            || is(current, "InteractionFragment")
            || is(current, "GeneralOrdering")
            || is(current, "Constraint"))
        && seen.add(current.id())) current = owner(current);
    return is(current, "Interaction") ? Optional.of(current.id()) : Optional.empty();
  }

  /**
   * The fragments of an interaction or operand, in order: the combined fragments, interaction uses,
   * state invariants, continuations and execution specifications it owns and the messages it
   * encloses, compared by key then ID (one order group, ADR 0008 §11).
   */
  public List<Item> fragments(UUID owner) {
    var out = new ArrayList<Item>();
    for (var f : children(owner, "InteractionFragment"))
      if (!is(f, "InteractionOperand") && !is(f, "Interaction")) out.add(f);
    for (var m : referrers(owner, "enclosing")) if (is(m, "Message")) out.add(m);
    out.sort(Ordering.ORDER);
    return out;
  }

  public List<Item> operands(UUID fragment) {
    return children(fragment, "InteractionOperand");
  }

  /** The messages of an interaction or operand depth first, in diagram order. */
  public List<Item> messages(UUID owner) {
    var out = new ArrayList<Item>();
    collect(owner, out, new HashSet<>());
    return out;
  }

  private void collect(UUID owner, List<Item> out, Set<UUID> seen) {
    if (!seen.add(owner)) return;
    for (var f : fragments(owner)) {
      if (is(f, "Message")) out.add(f);
      else for (var operand : operands(f.id())) collect(operand.id(), out, seen);
    }
  }

  // ---------------------------------------------------------------- objects

  public Item instanceOf(Item lifeline) {
    var i = follow(lifeline, "instance");
    return is(i, "InstanceSpecification") ? i : null;
  }

  public String lifelineName(Item lifeline) {
    var own = text(lifeline, "name");
    if (!own.isEmpty()) return own;
    var instance = instanceOf(lifeline);
    return instance == null ? "" : text(instance, "name");
  }

  public UUID lifelineType(Item lifeline) {
    var instance = instanceOf(lifeline);
    var classifiers = classifiers(instance);
    var type = ref(lifeline, "type");
    if (classifiers.isEmpty() || classifiers.contains(type)) return type;
    return classifiers.getFirst();
  }

  /** The attributes of a classifier and its generals, most general first. */
  public List<Item> features(UUID classifier) {
    if (classifier == null) return List.of();
    var out = new ArrayList<Item>();
    for (var id : List.copyOf(generalsAndSelf(classifier)).reversed())
      out.addAll(children(id, "Property"));
    return out;
  }

  /** True when object {@code instance} may play the end typed by {@code type}. */
  public boolean fits(UUID instance, UUID type) {
    var i = item(instance).orElse(null);
    if (!is(i, "InstanceSpecification")) return false;
    var classifiers = classifiers(i);
    return classifiers.isEmpty()
        || type == null
        || classifiers.stream().anyMatch(c -> generalsAndSelf(c).contains(type));
  }

  /** The end types of an association, in end order: the owner, then each end's stored type. */
  public List<UUID> endTypes(Item association) {
    var types = new ArrayList<UUID>();
    types.add(association.ownerId());
    if (association.values().get("ends") instanceof Many m)
      for (var v : m.values().subList(Math.min(1, m.values().size()), m.values().size()))
        types.add(
            v instanceof Struct s && s.fields().get("type") instanceof Ref r ? r.target() : null);
    if (types.size() < 2) types.add(null);
    return types;
  }

  /**
   * Where UML owns a transition: the innermost region enclosing both vertices, else the source's
   * owner; empty when the ends are not vertices of one state machine.
   */
  public Optional<UUID> transitionOwner(UUID source, UUID target) {
    var s = item(source).orElse(null);
    var t = item(target).orElse(null);
    if (!is(s, "Vertex") || !is(t, "Vertex")) return Optional.empty();
    var machine = machineOf(source);
    if (machine.isEmpty() || !machine.equals(machineOf(target))) return Optional.empty();
    var sourceRegions = enclosingRegions(s);
    var targetRegions = enclosingRegions(t);
    for (var region : targetRegions) if (sourceRegions.contains(region)) return Optional.of(region);
    // A machine's connection point is in no region: the transition is in the other end's
    // outermost region, as UML owns every transition in a region.
    if (sourceRegions.isEmpty() && !targetRegions.isEmpty())
      return Optional.of(targetRegions.getLast());
    if (targetRegions.isEmpty() && !sourceRegions.isEmpty())
      return Optional.of(sourceRegions.getLast());
    return Optional.of(s.ownerId());
  }

  /** The regions enclosing a vertex, innermost first. */
  private List<UUID> enclosingRegions(Item vertex) {
    var out = new ArrayList<UUID>();
    var current = owner(vertex);
    while (current != null && !out.contains(current.id())) {
      if (is(current, "Region")) out.add(current.id());
      else if (!is(current, "State")) break;
      current = owner(current);
    }
    return out;
  }

  /**
   * Which end of its association a link's source object plays: 1 when only the reversed reading
   * fits the end types, else 0.
   */
  public int sourceEnd(Item link) {
    var association = follow(link, "association");
    if (!is(association, "Association")) return 0;
    var types = endTypes(association);
    var target = ref(link, "target");
    boolean straight = fits(link.ownerId(), types.get(0)) && fits(target, types.get(1));
    boolean reversed = fits(link.ownerId(), types.get(1)) && fits(target, types.get(0));
    return !straight && reversed ? 1 : 0;
  }

  public static Value refs(Collection<UUID> ids) {
    return ids.isEmpty() ? null : new Many(ids.stream().map(id -> (Value) new Ref(id)).toList());
  }
}
