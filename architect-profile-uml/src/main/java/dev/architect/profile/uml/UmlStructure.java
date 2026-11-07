package dev.architect.profile.uml;

import static dev.architect.profile.uml.Uml.*;

import dev.architect.model.generic.Item;
import dev.architect.model.generic.Value.*;
import java.util.*;

/**
 * The queries of UML's simple and structured classifiers (clauses 10–11) on generic items: roles
 * and parts of structured classifiers, connector ends and kinds, association ends, opposites and
 * end types, and the classes a class specializes. Ends of connectors and associations are
 * identified structures of their owner (UB-S1, UB-S2 decisions in profile-milestone-4.md); an
 * association's first end is typed by the association's owner.
 */
public final class UmlStructure {
  private final Uml uml;
  private final UmlClassification classification;

  private UmlStructure(Uml uml) {
    this.uml = uml;
    this.classification = UmlClassification.of(uml);
  }

  public static UmlStructure of(Uml uml) {
    return new UmlStructure(uml);
  }

  // ---------------------------------------------------------------- structured classifiers

  /**
   * {@code StructuredClassifier::role}: the owned attributes and ports, and a collaboration's
   * collaboration roles.
   */
  public List<UUID> roles(UUID classifier) {
    var out = new ArrayList<UUID>();
    for (var a : uml.children(classifier, "ConnectableElement"))
      if (uml.is(a, "Property") || uml.is(a, "Port")) out.add(a.id());
    uml.item(classifier)
        .filter(c -> uml.is(c, "Collaboration"))
        .ifPresent(c -> refs(c, "collaborationRole").forEach(r -> add(out, r)));
    return out;
  }

  /**
   * {@code StructuredClassifier::allRoles()}: the connectable features, inherited ones included.
   */
  public List<UUID> allRoles(UUID classifier) {
    var out = new ArrayList<UUID>();
    for (var f : classification.allFeatures(classifier))
      if (uml.is(f, "ConnectableElement")) add(out, f.id());
    return out;
  }

  /** {@code StructuredClassifier::part}: the owned attributes that are composite. */
  public List<UUID> parts(UUID classifier) {
    return uml.children(classifier, "Property").stream()
        .filter(UmlClassification::isComposite)
        .map(Item::id)
        .toList();
  }

  /** {@code Class::superClass}: the generals that are classes. */
  public List<UUID> superClasses(UUID classifier) {
    return classification.parents(classifier).stream().filter(p -> uml.is(p, "Class")).toList();
  }

  // ---------------------------------------------------------------- connectors

  /** A connector end: the element it attaches to, the part whose port that is, its multiplicity. */
  public record End(int index, UUID memberId, UUID role, UUID partWithPort, String multiplicity) {}

  public List<End> ends(Item connector) {
    var out = new ArrayList<End>();
    if (connector != null && connector.values().get("ends") instanceof Many m)
      for (int i = 0; i < m.values().size(); i++)
        if (m.values().get(i) instanceof Struct s)
          out.add(
              new End(
                  i,
                  s.memberId(),
                  s.fields().get("role") instanceof Ref r ? r.target() : null,
                  s.fields().get("partWithPort") instanceof Ref r ? r.target() : null,
                  s.fields().get("multiplicity") instanceof Text t ? t.value() : null));
    return out;
  }

  /** The parts of the connector's owner (or its parents) whose type has the end's port. */
  public List<UUID> candidateParts(Item connector, End end) {
    var out = new ArrayList<UUID>();
    if (end.role() == null || !uml.is(end.role(), "Port")) return out;
    for (var role : allRoles(connector.ownerId())) {
      var part = uml.item(role).orElse(null);
      if (!uml.is(part, "Property")) continue;
      var type = ref(part, "type");
      if (type != null && hasMember(type, end.role())) out.add(role);
    }
    return out;
  }

  /**
   * The end's part with port: the stored one, else, for a port of a part, the only part of the
   * connector's owner typed by a classifier with that port. Null for a port of the owner itself, an
   * ambiguous port, or a part.
   */
  public UUID partWithPort(Item connector, End end) {
    if (end.partWithPort() != null) return end.partWithPort();
    if (end.role() == null || !uml.is(end.role(), "Port")) return null;
    if (allRoles(connector.ownerId()).contains(end.role())) return null;
    var candidates = candidateParts(connector, end);
    return candidates.size() == 1 ? candidates.getFirst() : null;
  }

  /** True when the end is a port of the connector's owner: the outer end of a delegation. */
  public boolean isBoundary(Item connector, End end) {
    return end.role() != null
        && uml.is(end.role(), "Port")
        && partWithPort(connector, end) == null
        && allRoles(connector.ownerId()).contains(end.role());
  }

  /**
   * {@code Connector::kind()}: a delegation when an end is a port of the owner without a part (and
   * not a behavior port), else an assembly; empty without two ends.
   */
  public Optional<String> kind(Item connector) {
    var ends = ends(connector);
    if (ends.size() < 2 || ends.stream().anyMatch(e -> e.role() == null)) return Optional.empty();
    for (var e : ends)
      if (isBoundary(connector, e)
          && !uml.item(e.role()).map(p -> bool(p, "isBehavior")).orElse(false))
        return Optional.of("delegation");
    return Optional.of("assembly");
  }

  /**
   * Which end of a binary assembly connector provides an interface the other requires, for the ball
   * of its ball-and-socket: 1 for the first end, 2 for the second, empty when neither or both do or
   * the connector is not a binary assembly.
   */
  public OptionalInt provider(Item connector) {
    if (!kind(connector).orElse("").equals("assembly")) return OptionalInt.empty();
    var ends = ends(connector);
    if (ends.size() != 2) return OptionalInt.empty();
    var first = offered(ends.get(0));
    var second = offered(ends.get(1));
    if (first == null || second == null) return OptionalInt.empty();
    var a = uml.interfaces(first);
    var b = uml.interfaces(second);
    boolean firstProvides = !uml.matched(a.provided(), b.required()).isEmpty();
    boolean secondProvides = !uml.matched(b.provided(), a.required()).isEmpty();
    if (firstProvides == secondProvides) return OptionalInt.empty();
    return OptionalInt.of(firstProvides ? 1 : 2);
  }

  /** {@code ConnectorEnd::definingEnd()}: the end at the same index of the connector's type. */
  public AssociationEnd definingEnd(Item connector, End end) {
    var type = uml.follow(connector, "type");
    if (!uml.is(type, "Association")) return null;
    var ends = associationEnds(type);
    return end.index() < ends.size() ? ends.get(end.index()) : null;
  }

  /** {@code ConnectableElement::end}: the connectors attached to an element, with the end. */
  public List<Map.Entry<Item, End>> connectorEnds(UUID element) {
    var out = new ArrayList<Map.Entry<Item, End>>();
    for (var connector : uml.model.items())
      if (uml.is(connector, "Connector"))
        for (var e : ends(connector))
          if (element.equals(e.role())) out.add(Map.entry(connector, e));
    return out;
  }

  /** The element whose interfaces an end offers: a port, or a part's type. */
  public UUID offered(End end) {
    var role = uml.item(end.role()).orElse(null);
    if (role == null) return null;
    return uml.is(role, "Port") ? role.id() : ref(role, "type");
  }

  /** The type of what an end attaches to. */
  public UUID typeOf(End end) {
    return uml.item(end.role()).map(r -> ref(r, "type")).orElse(null);
  }

  // ---------------------------------------------------------------- associations

  /** An association end: a member of the association's ends; end 0 is typed by the owner. */
  public record AssociationEnd(
      int index,
      UUID memberId,
      UUID type,
      String name,
      String multiplicity,
      String aggregation,
      boolean navigable,
      List<UUID> qualifiers) {}

  public List<AssociationEnd> associationEnds(Item association) {
    var out = new ArrayList<AssociationEnd>();
    if (association == null || !(association.values().get("ends") instanceof Many m)) return out;
    for (int i = 0; i < m.values().size(); i++) {
      if (!(m.values().get(i) instanceof Struct s)) continue;
      var f = s.fields();
      UUID type =
          i == 0 ? association.ownerId() : f.get("type") instanceof Ref r ? r.target() : null;
      var qualifiers = new ArrayList<UUID>();
      if (f.get("qualifiers") instanceof Many q)
        for (var v : q.values()) if (v instanceof Ref r) qualifiers.add(r.target());
      out.add(
          new AssociationEnd(
              i,
              s.memberId(),
              type,
              f.get("name") instanceof Text t ? t.value() : "",
              f.get("multiplicity") instanceof Text t ? t.value() : "1",
              f.get("aggregation") instanceof Literal l ? l.name() : "none",
              f.get("navigable") instanceof Bool b && b.value(),
              qualifiers));
    }
    return out;
  }

  /** {@code Association::endType}: the types of the ends, in order, without repeats. */
  public List<UUID> endTypes(Item association) {
    var out = new ArrayList<UUID>();
    for (var e : associationEnds(association)) if (e.type() != null) add(out, e.type());
    return out;
  }

  /** {@code Property::opposite}: the other end of a binary association, or null. */
  public AssociationEnd opposite(Item association, int index) {
    var ends = associationEnds(association);
    return ends.size() == 2 ? ends.get(1 - index) : null;
  }

  /** The associations this one specializes. */
  public List<Item> generalAssociations(Item association) {
    return classification.parents(association.id()).stream()
        .map(id -> uml.item(id).orElse(null))
        .filter(a -> uml.is(a, "Association"))
        .toList();
  }

  // ---------------------------------------------------------------- support

  /** {@code Namespace::member} for a classifier: owned and inherited members, by ID. */
  private boolean hasMember(UUID classifier, UUID member) {
    return classification.members(classifier).stream().anyMatch(m -> m.id().equals(member));
  }

  private static void add(List<UUID> out, UUID id) {
    if (id != null && !out.contains(id)) out.add(id);
  }
}
