package dev.architect.profiles.model;

import dev.architect.model.generic.Item;
import dev.architect.profiles.*;
import java.util.*;
import java.util.function.Function;

/**
 * How the diagrams of a model show an item, for Find Usages: a view of the item itself, a view of
 * an item that refers to it (a part or port typed by it, an instance of it), or a view of that
 * item's owner whose compartment lists it (an attribute line "x : X" in a component's box).
 * Relationships that refer to the item are left out: they are drawn only between views of their
 * ends.
 */
public final class ShownIn {
  private final Snapshot drawing;
  private final Index index;
  private final SortedMap<UUID, List<Way>> diagrams = new TreeMap<>();

  private ShownIn(Snapshot drawing, Index index) {
    this.drawing = drawing;
    this.index = index;
  }

  /** How one view shows the item. */
  public enum How {
    /** A view of the item itself. */
    ITSELF,
    /** A view of {@code source}, which refers to the item through {@code property}. */
    THROUGH,
    /** A view of {@code owner}, whose compartment lists {@code source}. */
    LISTED
  }

  /**
   * One view of {@code diagram} that shows the item. For {@link How#THROUGH} and {@link How#LISTED}
   * the item {@code source} refers to it through {@code property} (labelled {@code propertyLabel});
   * for {@link How#LISTED} the view is of {@code owner}, whose compartment lists {@code source}.
   * Names are as the source's model holds them.
   */
  public record Way(
      UUID diagram,
      UUID view,
      How how,
      UUID source,
      String sourceKind,
      String sourceName,
      String property,
      String propertyLabel,
      UUID owner,
      String ownerName) {}

  /** The views of {@code s}'s diagrams that show {@code target}, by diagram, in view order. */
  public static SortedMap<UUID, List<Way>> of(Snapshot s, Index index, UUID target) {
    return of(s, index, target, id -> Optional.empty());
  }

  /** For a foreign shape, read its outgoing references in the model that owns the element. */
  public static SortedMap<UUID, List<Way>> of(
      Snapshot s, Index index, UUID target, Function<UUID, Optional<Snapshot>> model) {
    var search = new ShownIn(s, index);
    for (var view : new TreeSet<>(index.views(target))) search.add(view, null, null);
    var sources = new LinkedHashMap<UUID, Set<String>>();
    for (var u : index.incoming(target))
      sources.computeIfAbsent(u.source(), k -> new LinkedHashSet<>()).add(u.path().key());
    sources.forEach(
        (id, properties) -> {
          var item = s.item(id).orElseThrow();
          for (var property : properties)
            search.referringViews(target, new Referrer(s, item, property));
        });

    for (var entry : s.foreignRefs().entrySet()) {
      var id = entry.getKey();
      if (s.contains(id) || index.views(id).isEmpty()) continue;
      var home = model.apply(entry.getValue().model()).orElse(null);
      var item = home == null ? null : home.itemMap().get(id);
      if (item == null) continue;
      Values.references(home.environment(), item).stream()
          .filter(r -> target.equals(r.target()))
          .map(r -> r.path().key())
          .distinct()
          .forEach(property -> search.referringViews(target, new Referrer(home, item, property)));
    }
    return search.diagrams;
  }

  /** The stored reference, interpreted in the model that owns it. */
  private record Referrer(Snapshot home, Item item, String property) {
    Way way(UUID diagram, UUID view, Item owner) {
      return new Way(
          diagram,
          view,
          owner == null ? How.THROUGH : How.LISTED,
          item.id(),
          Names.kind(home, item.id()),
          Names.name(home, item.id()),
          property,
          home.environment()
              .property(item.stereotype(), property)
              .map(PropertyDescriptor::label)
              .orElse(property),
          owner == null ? null : owner.id(),
          owner == null ? null : Names.name(home, owner.id()));
    }
  }

  private void referringViews(UUID target, Referrer ref) {
    var source = ref.item();
    var home = ref.home();
    if (source.id().equals(target) || home.environment().isConnection(source.stereotype())) return;
    for (var view : new TreeSet<>(index.views(source.id()))) add(view, ref, null);
    if (source.ownerId() == null) return;
    var owner = home.itemMap().get(source.ownerId());
    if (owner == null) return;
    listed(ref, source, owner);
    // A compartment member can display its child's value, e.g. an operation signature
    // includes the types of its parameters. Foreign children are rendered only if shown.
    if (owner.ownerId() != null && (home == drawing || !index.views(owner.id()).isEmpty())) {
      var container = home.itemMap().get(owner.ownerId());
      if (container != null) listed(ref, owner, container);
    }
  }

  private void listed(Referrer ref, Item member, Item container) {
    var views = index.views(container.id());
    if (views.isEmpty()) return;
    var env = drawing.environment();
    var role = Ordering.role(env, ref.home(), member);
    if (role == null) return;
    for (var view : new TreeSet<>(views)) {
      var node = drawing.nodes().get(view);
      if (node == null
          || !(env.notation(node.presentation()).orElse(null) instanceof Notation.Node n)) continue;
      var notation = (Notation.Node) Appearance.effective(env, ref.home(), n, container);
      for (var c : notation.compartments()) {
        if (role.equals(c.children())
            && (member.id().equals(ref.item().id())
                || showsChildProperty(env, member, c.template(), ref.item(), ref.property()))) {
          add(view, ref, container);
          break;
        }
      }
    }
  }

  private static boolean showsChildProperty(
      ProfileEnvironment env, Item member, String template, Item child, String property) {
    for (var key : Templates.placeholders(template)) {
      var descriptor = env.property(member.stereotype(), key).orElse(null);
      if (descriptor != null
          && descriptor.derivation() instanceof PropertyDescriptor.DerivedBy.ByCapability c
          && env.service(c.id(), Derivation.class)
              .filter(d -> d.showsChildProperty(env, member, key, child, property))
              .isPresent()) return true;
    }
    return false;
  }

  private void add(UUID view, Referrer ref, Item owner) {
    var node = drawing.nodes().get(view);
    var edge = drawing.edges().get(view);
    var diagram = node != null ? node.diagramId() : edge != null ? edge.diagramId() : null;
    if (diagram == null || !drawing.diagrams().containsKey(diagram)) return;
    var way =
        ref == null
            ? new Way(diagram, view, How.ITSELF, null, null, null, null, null, null, null)
            : ref.way(diagram, view, owner);
    diagrams.computeIfAbsent(diagram, d -> new ArrayList<>()).add(way);
  }

  /**
   * What a diagram's {@code ways} say, for a list of usages: "shows it", "shows it 2 times", "shows
   * it as the type of property 'x'", "lists property 'x' (type) in 'Y'"; distinct parts joined by
   * "; ".
   */
  public static String describe(List<Way> ways) {
    var parts = new LinkedHashMap<String, Integer>();
    for (var w : ways) {
      var text =
          switch (w.how()) {
            case ITSELF -> "shows it";
            case THROUGH ->
                "shows it as the "
                    + w.propertyLabel().toLowerCase(Locale.ROOT)
                    + " of "
                    + w.sourceKind().toLowerCase(Locale.ROOT)
                    + " '"
                    + w.sourceName()
                    + "'";
            case LISTED ->
                "lists "
                    + w.sourceKind().toLowerCase(Locale.ROOT)
                    + " '"
                    + w.sourceName()
                    + "' ("
                    + w.propertyLabel().toLowerCase(Locale.ROOT)
                    + ") in '"
                    + w.ownerName()
                    + "'";
          };
      parts.merge(text, 1, Integer::sum);
    }
    var out = new ArrayList<String>();
    parts.forEach((text, n) -> out.add(n > 1 ? text + " " + n + " times" : text));
    return String.join("; ", out);
  }
}
