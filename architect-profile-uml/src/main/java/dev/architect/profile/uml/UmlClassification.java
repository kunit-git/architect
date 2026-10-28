package dev.architect.profile.uml;

import static dev.architect.profile.uml.Uml.*;

import dev.architect.model.generic.Item;
import java.util.*;

/**
 * The queries of UML classification (clause 9) and templates (clause 7.3) on generic items: the
 * bounds of multiplicity elements, return parameters, inherited members, conformance, redefinition
 * and subsetting, interfaces, substitutability and template parameters. Rules and checks of the
 * profile read them; the coverage map names them for UML's derived properties and queries.
 *
 * <p>Two choices differ from the letter of UML. A classifier argument is compatible with any
 * parametered classifier ({@code ParameterableElement::isCompatibleWith} would require the kind of
 * the parametered classifier, so a class parameter could not be bound to a primitive type);
 * constraining classifiers restrict arguments. A redefinition between elements of a kind without
 * its own consistency rule is consistent when the redefining element is of the redefined element's
 * kind (UML's default {@code isConsistentWith} is {@code false}).
 */
public final class UmlClassification {
  private final Uml uml;

  private UmlClassification(Uml uml) {
    this.uml = uml;
  }

  public static UmlClassification of(Uml uml) {
    return new UmlClassification(uml);
  }

  // ---------------------------------------------------------------- multiplicity elements

  /** The bounds of the native multiplicity text {@code L} or {@code L..U}; 1 when invalid. */
  public static int[] bounds(Item element) {
    return bounds(text(element, "multiplicity"));
  }

  /** The bounds of a multiplicity text, as {@link #bounds(Item)}; 1 when empty or invalid. */
  public static int[] bounds(String text) {
    if (text == null || text.isEmpty()) return new int[] {1, 1};
    try {
      if (text.equals("*")) return new int[] {0, -1};
      int dots = text.indexOf("..");
      if (dots < 0) {
        int n = Integer.parseInt(text);
        return new int[] {n, n};
      }
      int lower = Integer.parseInt(text.substring(0, dots));
      var u = text.substring(dots + 2);
      return new int[] {lower, u.equals("*") ? -1 : Integer.parseInt(u)};
    } catch (NumberFormatException e) {
      return new int[] {1, 1};
    }
  }

  /** {@code MultiplicityElement::lower()} and {@code lowerBound()}. */
  public static int lower(Item element) {
    return bounds(element)[0];
  }

  /** {@code MultiplicityElement::upper()} and {@code upperBound()}; -1 for {@code *}. */
  public static int upper(Item element) {
    return bounds(element)[1];
  }

  /** {@code MultiplicityElement::isMultivalued()}. */
  public static boolean isMultivalued(Item element) {
    var upper = upper(element);
    return upper == -1 || upper > 1;
  }

  /** {@code MultiplicityElement::is(lowerbound, upperbound)}. */
  public static boolean is(Item element, int lower, int upper) {
    return lower(element) == lower && upper(element) == upper;
  }

  /** {@code MultiplicityElement::includesMultiplicity(m)}: m's bounds lie within the element's. */
  public static boolean includesMultiplicity(Item element, Item m) {
    return lower(element) <= lower(m) && within(upper(m), upper(element));
  }

  /**
   * {@code MultiplicityElement::compatibleWith(other)}: the element's bounds lie within other's.
   */
  public static boolean compatibleWith(Item element, Item other) {
    return lower(other) <= lower(element) && within(upper(element), upper(other));
  }

  private static boolean within(int upper, int limit) {
    return limit == -1 || (upper != -1 && upper <= limit);
  }

  // ---------------------------------------------------------------- behavioral features

  public List<Item> parameters(Item feature) {
    return feature == null ? List.of() : uml.children(feature.id(), "Parameter");
  }

  /** {@code Operation::returnResult()}: the first return parameter, or null. */
  public Item returnResult(Item operation) {
    for (var p : parameters(operation)) if (literal(p, "direction").equals("return")) return p;
    return null;
  }

  /** {@code Operation::type()}: the type of the return parameter, or null. */
  public UUID type(Item operation) {
    var result = returnResult(operation);
    return result == null ? null : ref(result, "type");
  }

  /** {@code BehavioralFeature::inputParameters()}: in and inout parameters, in order. */
  public List<Item> inputParameters(Item feature) {
    return directed(feature, Set.of("in", "inout"));
  }

  /** {@code BehavioralFeature::outputParameters()}: out, inout and return parameters, in order. */
  public List<Item> outputParameters(Item feature) {
    return directed(feature, Set.of("out", "inout", "return"));
  }

  private List<Item> directed(Item feature, Set<String> directions) {
    return parameters(feature).stream()
        .filter(p -> directions.contains(literal(p, "direction")))
        .toList();
  }

  /**
   * {@code NamedElement::isDistinguishableFrom(n, ns)}: of unrelated kinds or differently named;
   * behavioral features of one name are distinguishable by their parameter types.
   */
  public boolean isDistinguishableFrom(Item a, Item b) {
    if (!uml.env.isA(a.stereotype(), b.stereotype())
        && !uml.env.isA(b.stereotype(), a.stereotype())) return true;
    var name = text(a, "name");
    if (name.isEmpty() || !name.equals(text(b, "name"))) return true;
    if (uml.is(a, "BehavioralFeature") && uml.is(b, "BehavioralFeature"))
      return !parameterTypes(a).equals(parameterTypes(b));
    return false;
  }

  private List<UUID> parameterTypes(Item feature) {
    return parameters(feature).stream().map(p -> ref(p, "type")).toList();
  }

  // ---------------------------------------------------------------- classifiers

  /** {@code Classifier::parents()}: the generals of the classifier's generalizations. */
  public List<UUID> parents(UUID classifier) {
    var out = new ArrayList<UUID>();
    for (var g : uml.children(classifier, "Generalization")) {
      var general = ref(g, "general");
      if (general != null && !out.contains(general)) out.add(general);
    }
    return out;
  }

  /** {@code Classifier::allParents()}, nearest first. */
  public Set<UUID> allParents(UUID classifier) {
    var all = new LinkedHashSet<>(uml.generalsAndSelf(classifier));
    all.remove(classifier);
    return all;
  }

  /** {@code Type::conformsTo(other)}: the same type, or a classifier specializing it. */
  public boolean conformsTo(UUID type, UUID other) {
    if (type == null || other == null) return type == null && other == null;
    return type.equals(other) || allParents(type).contains(other);
  }

  /** {@code Namespace::ownedMember}: the named elements a namespace owns, in order. */
  public List<Item> ownedMembers(UUID namespace) {
    return uml.children(namespace, "NamedElement");
  }

  /** {@code Namespace::member} of a classifier: its owned and inherited members. */
  public List<Item> members(UUID classifier) {
    var out = new ArrayList<>(ownedMembers(classifier));
    out.addAll(inheritedMembers(classifier));
    return out;
  }

  /** {@code Classifier::hasVisibilityOf(n)}: an inherited member is visible unless private. */
  public boolean hasVisibilityOf(UUID classifier, Item member) {
    return !literal(member, "visibility").equals("private")
        || ownedMembers(classifier).stream().anyMatch(m -> m.id().equals(member.id()));
  }

  /** {@code Classifier::inheritableMembers(c)}: the members of a classifier visible to c. */
  public List<Item> inheritableMembers(UUID classifier, UUID specific) {
    return members(classifier).stream().filter(m -> hasVisibilityOf(specific, m)).toList();
  }

  /** {@code Classifier::inherit(inhs)}: those not redefined by an owned member. */
  public List<Item> inherit(UUID classifier, List<Item> inherited) {
    var redefined = new HashSet<UUID>();
    for (var m : ownedMembers(classifier)) redefined.addAll(redefinedElements(m));
    return inherited.stream().filter(m -> !redefined.contains(m.id())).toList();
  }

  /** {@code Classifier::inheritedMember}: the visible, unredefined members of the parents. */
  public List<Item> inheritedMembers(UUID classifier) {
    return inheritedMembers(classifier, new HashSet<>());
  }

  private List<Item> inheritedMembers(UUID classifier, Set<UUID> seen) {
    if (!seen.add(classifier)) return List.of();
    var inherited = new ArrayList<Item>();
    var ids = new HashSet<UUID>();
    for (var parent : parents(classifier)) {
      var members = new ArrayList<>(ownedMembers(parent));
      members.addAll(inheritedMembers(parent, seen));
      for (var m : members) if (hasVisibilityOf(classifier, m) && ids.add(m.id())) inherited.add(m);
    }
    return inherit(classifier, inherited);
  }

  /** {@code Classifier::feature}: the features a classifier owns. */
  public List<Item> features(UUID classifier) {
    return uml.children(classifier, "Feature");
  }

  /** {@code Classifier::allFeatures()}: owned and inherited features. */
  public List<Item> allFeatures(UUID classifier) {
    return members(classifier).stream().filter(m -> uml.is(m, "Feature")).toList();
  }

  /** {@code Classifier::attribute}: the properties a classifier owns. */
  public List<Item> attributes(UUID classifier) {
    return uml.children(classifier, "Property");
  }

  /** {@code Classifier::allAttributes()}: the attributes of the classifier and all its parents. */
  public List<Item> allAttributes(UUID classifier) {
    var out = new ArrayList<Item>();
    var ids = new HashSet<UUID>();
    for (var c : uml.generalsAndSelf(classifier))
      for (var a : attributes(c)) if (ids.add(a.id())) out.add(a);
    return out;
  }

  /** {@code Classifier::allSlottableFeatures()}: all attributes and the ports of the classifier. */
  public List<Item> allSlottableFeatures(UUID classifier) {
    var out = new ArrayList<>(allAttributes(classifier));
    for (var c : uml.generalsAndSelf(classifier)) out.addAll(uml.children(c, "Port"));
    return out;
  }

  /** {@code Classifier::directlyRealizedInterfaces()}. */
  public SortedSet<UUID> directlyRealizedInterfaces(UUID classifier) {
    return uml.direct(classifier).provided();
  }

  /** {@code Classifier::directlyUsedInterfaces()}. */
  public SortedSet<UUID> directlyUsedInterfaces(UUID classifier) {
    return uml.direct(classifier).required();
  }

  /** {@code Classifier::allRealizedInterfaces()}: those of the classifier and its parents. */
  public SortedSet<UUID> allRealizedInterfaces(UUID classifier) {
    var out = new TreeSet<UUID>();
    for (var c : uml.generalsAndSelf(classifier)) out.addAll(directlyRealizedInterfaces(c));
    return out;
  }

  /** {@code Classifier::allUsedInterfaces()}: those of the classifier and its parents. */
  public SortedSet<UUID> allUsedInterfaces(UUID classifier) {
    var out = new TreeSet<UUID>();
    for (var c : uml.generalsAndSelf(classifier)) out.addAll(directlyUsedInterfaces(c));
    return out;
  }

  /** {@code Classifier::isSubstitutableFor(contract)}: it or a parent substitutes for contract. */
  public boolean isSubstitutableFor(UUID classifier, UUID contract) {
    for (var c : uml.generalsAndSelf(classifier))
      for (var s : uml.children(c, "Substitution"))
        if (contract.equals(ref(s, "supplier"))) return true;
    return false;
  }

  // ---------------------------------------------------------------- redefinition and subsetting

  /**
   * {@code RedefinableElement::redefinedElement}: the union of the element's {@code redefined…}
   * references ({@code redefinedClassifier}, {@code redefinedProperty}, {@code redefinedOperation}
   * and those of later kinds, a region's {@code extendedRegion} included).
   */
  public List<UUID> redefinedElements(Item element) {
    var out = new ArrayList<UUID>();
    for (var p : uml.env.properties(element.stereotype()))
      if ((p.key().startsWith("redefined") || p.key().equals("extendedRegion")) && !p.derived())
        for (var id : refs(element, p.key())) if (!out.contains(id)) out.add(id);
    return out;
  }

  /**
   * {@code RedefinableElement::redefinitionContext}: the nearest classifier owning the element; for
   * a region, vertex or transition, its state machine or the machine's context ({@link
   * UmlStateMachines#redefinitionContext}).
   */
  public Item redefinitionContext(Item element) {
    var machines = UmlStateMachines.of(uml);
    if (machines.isPart(element)) return machines.redefinitionContext(element);
    var seen = new HashSet<UUID>();
    var current = uml.owner(element);
    while (current != null && seen.add(current.id())) {
      if (uml.is(current, "Classifier")) return current;
      current = uml.owner(current);
    }
    return null;
  }

  /**
   * {@code RedefinableElement::isRedefinitionContextValid(redefinedElement)}: the redefined
   * element's context is a parent of the redefining element's. A region, vertex or transition may
   * also redefine one of a state machine its own machine extends, an activity node or flow one of
   * an activity its own activity extends.
   */
  public boolean isRedefinitionContextValid(Item element, Item redefined) {
    var machines = UmlStateMachines.of(uml);
    if (machines.isPart(element) && machines.isPart(redefined)) {
      var mine = machines.containingStateMachine(element);
      var theirs = machines.containingStateMachine(redefined);
      if (mine != null && theirs != null && machines.extendedMachines(mine).contains(theirs.id()))
        return true;
    }
    var activities = UmlActivities.of(uml);
    if (activityPart(element) && activityPart(redefined)) {
      var mine = activities.containingActivity(element);
      var theirs = activities.containingActivity(redefined);
      if (mine != null && theirs != null && machines.extendedMachines(mine).contains(theirs.id()))
        return true;
    }
    var context = redefinitionContext(element);
    var redefinedContext = redefinitionContext(redefined);
    if (context == null || redefinedContext == null) return false;
    return allParents(context.id()).contains(redefinedContext.id());
  }

  private boolean activityPart(Item element) {
    return uml.is(element, "ActivityNode") || uml.is(element, "ActivityEdge");
  }

  /** {@code RedefinableElement::isConsistentWith(redefiningElement)}, per kind. */
  public boolean isConsistentWith(Item redefined, Item redefining) {
    if (!uml.env.isA(redefining.stereotype(), redefined.stereotype())) return false;
    if (uml.is(redefined, "Property")) {
      if (!conformsTo(ref(redefining, "type"), ref(redefined, "type"))
          && ref(redefined, "type") != null) return false;
      if (lower(redefining) < lower(redefined)) return false;
      if (!within(upper(redefining), upper(redefined))) return false;
      return !isComposite(redefined) || isComposite(redefining);
    }
    if (uml.is(redefined, "Operation")) {
      var mine = parameters(redefined);
      var theirs = parameters(redefining);
      if (mine.size() != theirs.size()) return false;
      for (int i = 0; i < mine.size(); i++)
        if (!consistent(mine.get(i), theirs.get(i))) return false;
      return true;
    }
    return true;
  }

  private boolean consistent(Item redefined, Item redefining) {
    var direction = literal(redefining, "direction");
    if (!direction.equals(literal(redefined, "direction"))) return false;
    if (bool(redefining, "isUnique") != bool(redefined, "isUnique")) return false;
    if (bool(redefining, "isOrdered") != bool(redefined, "isOrdered")) return false;
    var a = ref(redefining, "type");
    var b = ref(redefined, "type");
    if (!conformsTo(a, b) && !conformsTo(b, a)) return false;
    return switch (direction) {
      case "inout" ->
          compatibleWith(redefined, redefining) && compatibleWith(redefining, redefined);
      case "in" -> compatibleWith(redefined, redefining);
      default -> compatibleWith(redefining, redefined);
    };
  }

  /** {@code Property::isComposite}: its aggregation is composite. */
  public static boolean isComposite(Item property) {
    return literal(property, "aggregation").equals("composite");
  }

  /** {@code Property::isAttribute()}: the property is owned by a classifier. */
  public boolean isAttribute(Item property) {
    return uml.is(uml.owner(property), "Classifier");
  }

  /** {@code Property::subsettingContext()}: the classifier owning the property, if any. */
  public List<UUID> subsettingContext(Item property) {
    var owner = uml.owner(property);
    return uml.is(owner, "Classifier") ? List.of(owner.id()) : List.of();
  }

  /** {@code Property::isConsistentWith} for subsetting: type and upper bound fit. */
  public boolean subsets(Item property, Item subsetted) {
    var type = ref(property, "type");
    var general = ref(subsetted, "type");
    return (general == null || conformsTo(type, general))
        && within(upper(property), upper(subsetted));
  }

  // ---------------------------------------------------------------- templates

  /** {@code TemplateableElement::isTemplate()}; a classifier is also a template by a parent. */
  public boolean isTemplate(Item element) {
    if (uml.part(element, "ownedTemplateSignature") != null) return true;
    if (!uml.is(element, "Classifier")) return false;
    for (var parent : allParents(element.id()))
      if (uml.item(parent).map(p -> uml.part(p, "ownedTemplateSignature") != null).orElse(false))
        return true;
    return false;
  }

  /** {@code TemplateableElement::parameterableElements()}: owned parameterable elements, deep. */
  public List<Item> parameterableElements(Item element) {
    var out = new ArrayList<Item>();
    var queue = new ArrayDeque<>(uml.model.children(element.id()));
    var seen = new HashSet<UUID>();
    while (!queue.isEmpty()) {
      var next = queue.poll();
      if (!seen.add(next.id())) continue;
      if (uml.is(next, "ParameterableElement")) out.add(next);
      queue.addAll(uml.model.children(next.id()));
    }
    return out;
  }

  /** {@code ParameterableElement::templateParameter}: the parameter exposing it, or null. */
  public Item templateParameter(Item element) {
    for (var r : uml.referrers(element.id(), "parameteredElement"))
      if (uml.is(r, "TemplateParameter")) return r;
    return null;
  }

  /** {@code ParameterableElement::isTemplateParameter()}. */
  public boolean isTemplateParameter(Item element) {
    return templateParameter(element) != null;
  }

  /** {@code TemplateSignature::parameter}: owned parameters, then inherited ones. */
  public List<Item> signatureParameters(Item signature) {
    var out = new ArrayList<>(uml.parts(signature, "ownedParameters"));
    out.addAll(inheritedParameters(signature));
    return out;
  }

  /** {@code RedefinableTemplateSignature::inheritedParameter}: the extended signatures'. */
  public List<Item> inheritedParameters(Item signature) {
    var out = new ArrayList<Item>();
    var seen = new HashSet<UUID>(List.of(signature.id()));
    var queue = new ArrayDeque<>(refs(signature, "extendedSignature"));
    while (!queue.isEmpty()) {
      var next = uml.item(queue.poll()).orElse(null);
      if (next == null || !seen.add(next.id())) continue;
      out.addAll(uml.parts(next, "ownedParameters"));
      queue.addAll(refs(next, "extendedSignature"));
    }
    return out;
  }

  /** The signatures {@code signature} extends, transitively. */
  public Set<UUID> extendedSignatures(Item signature) {
    var out = new LinkedHashSet<UUID>();
    var queue = new ArrayDeque<>(refs(signature, "extendedSignature"));
    while (!queue.isEmpty()) {
      var next = queue.poll();
      if (out.add(next)) uml.item(next).ifPresent(s -> queue.addAll(refs(s, "extendedSignature")));
    }
    return out;
  }

  /**
   * {@code ParameterableElement::isCompatibleWith(p)}: of p's kind or a specialization (any
   * classifier for a classifier), for typed elements of a conforming type, and an attribute for an
   * attribute.
   */
  public boolean isCompatibleWith(Item argument, Item parametered) {
    if (argument == null || parametered == null) return true;
    if (uml.is(parametered, "Classifier")) return uml.is(argument, "Classifier");
    if (!uml.env.isA(argument.stereotype(), parametered.stereotype())) return false;
    // Property::binding_to_attribute: an attribute is bound to an attribute.
    if (uml.is(parametered, "Property") && isAttribute(parametered) && !isAttribute(argument))
      return false;
    var type = ref(parametered, "type");
    return type == null || conformsTo(ref(argument, "type"), type);
  }
}
