package dev.architect.model;

import java.util.*;

/**
 * Derived object information shared by validation, diagrams, the desktop and agents (ADR 0008 §13):
 * the attributes an object's slots may give values to, its slots in attribute order, what a
 * lifeline representing an object shows, and how a link's objects play its association's ends.
 */
public final class Instances {
  private Instances() {}

  /**
   * The attributes of a classifier and of every classifier it specializes, most general first, each
   * classifier's in tree order; empty for null.
   */
  public static List<UmlAttribute> features(ComponentRules.Lookup model, UUID classifierId) {
    if (classifierId == null) return List.of();
    var out = new ArrayList<UmlAttribute>();
    for (var id : List.copyOf(ComponentRules.generalsAndSelf(model, classifierId)).reversed())
      model.children(id).stream()
          .filter(UmlAttribute.class::isInstance)
          .map(UmlAttribute.class::cast)
          .sorted(ModelSnapshot.TREE_ORDER)
          .forEach(out::add);
    return out;
  }

  /**
   * The slots of an object in the order of their attributes ({@link #features}); slots of other
   * attributes follow, by attribute label then ID.
   */
  public static List<Slot> slots(ComponentRules.Lookup model, UUID instanceId) {
    var instance = model.element(instanceId).orElse(null);
    var classifier = instance instanceof InstanceSpecification i ? i.classifierId() : null;
    var rank = new HashMap<UUID, Integer>();
    for (var feature : features(model, classifier)) rank.putIfAbsent(feature.id(), rank.size());
    return model.children(instanceId).stream()
        .filter(Slot.class::isInstance)
        .map(Slot.class::cast)
        .sorted(
            Comparator.<Slot>comparingInt(
                    s -> rank.getOrDefault(s.definingFeatureId(), Integer.MAX_VALUE))
                .thenComparing(s -> featureName(model, s))
                .thenComparing(Slot::id))
        .toList();
  }

  /** The name of a slot's attribute, or "?" when it is missing. */
  public static String featureName(ComponentRules.Lookup model, Slot slot) {
    return model.element(slot.definingFeatureId()).map(Element::label).orElse("?");
  }

  /** The object a lifeline represents, if it names one that exists. */
  public static Optional<InstanceSpecification> instanceOf(
      ComponentRules.Lookup model, Lifeline lifeline) {
    if (lifeline.instanceId() == null) return Optional.empty();
    return model
        .element(lifeline.instanceId())
        .filter(InstanceSpecification.class::isInstance)
        .map(InstanceSpecification.class::cast);
  }

  /** A lifeline's name: its own, else the name of the object it represents; may be empty. */
  public static String lifelineName(ComponentRules.Lookup model, Lifeline lifeline) {
    if (!lifeline.name().isEmpty()) return lifeline.name();
    return instanceOf(model, lifeline).map(InstanceSpecification::name).orElse("");
  }

  /**
   * A lifeline's type: the classifier of the object it represents when that object has one, else
   * its own type; null when untyped.
   */
  public static UUID lifelineType(ComponentRules.Lookup model, Lifeline lifeline) {
    return instanceOf(model, lifeline)
        .map(InstanceSpecification::classifierId)
        .orElse(lifeline.typeId());
  }

  /** True when {@code classifierId} is {@code typeId} or specializes it. */
  public static boolean conforms(ComponentRules.Lookup model, UUID classifierId, UUID typeId) {
    return ComponentRules.generalsAndSelf(model, classifierId).contains(typeId);
  }

  /**
   * The index (0 or 1) of the association end a link's source object plays: 0, unless only the
   * reversed assignment fits the objects' classifiers. Also 0 while the link has no association.
   */
  public static int sourceEnd(ComponentRules.Lookup model, Link link) {
    if (link.associationId() == null
        || !(model.element(link.associationId()).orElse(null) instanceof Association a)) return 0;
    boolean straight = fits(model, link.ownerId(), a, 0) && fits(model, link.targetId(), a, 1);
    boolean reversed = fits(model, link.ownerId(), a, 1) && fits(model, link.targetId(), a, 0);
    return !straight && reversed ? 1 : 0;
  }

  /**
   * The associations among {@code elements} whose ends two classified objects may play, in either
   * order, sorted by ID: the associations a new link between them may be an instance of. Empty when
   * either object is unclassified.
   */
  public static List<Association> associations(
      ComponentRules.Lookup model, Collection<Element> elements, UUID sourceId, UUID targetId) {
    var classified =
        List.of(sourceId, targetId).stream()
            .allMatch(
                id ->
                    model.element(id).orElse(null) instanceof InstanceSpecification i
                        && i.classifierId() != null);
    if (!classified) return List.of();
    return elements.stream()
        .filter(Association.class::isInstance)
        .map(Association.class::cast)
        .filter(
            a ->
                (fits(model, sourceId, a, 0) && fits(model, targetId, a, 1))
                    || (fits(model, sourceId, a, 1) && fits(model, targetId, a, 0)))
        .sorted(Comparator.comparing(Association::id))
        .toList();
  }

  /**
   * True when the object {@code instanceId} may play end {@code end} of {@code association}: its
   * classifier conforms to the end's type, or it is unclassified (nothing contradicts it).
   */
  public static boolean fits(
      ComponentRules.Lookup model, UUID instanceId, Association association, int end) {
    if (!(model.element(instanceId).orElse(null) instanceof InstanceSpecification i)) return false;
    return i.classifierId() == null
        || conforms(model, i.classifierId(), association.ends().get(end).typeId());
  }
}
