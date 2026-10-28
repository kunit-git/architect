package dev.architect.profile.uml;

import static dev.architect.profile.uml.Uml.*;

import dev.architect.model.generic.Item;
import dev.architect.model.generic.Value;
import dev.architect.profiles.IconImage;
import java.util.*;

/**
 * The queries of UML's namespaces and named elements (clause 7) and of packages and profiles
 * (clause 12) on generic items: qualified names, members and imports, the members a package makes
 * visible, applied profiles and the extensions of stereotypes. Imports and profile applications are
 * items their importing namespace or applying package owns; an extension is an item its stereotype
 * owns and names its metaclass by kind (UB-S3, UB-S4 decisions in profile-milestone-4.md).
 */
public final class UmlNamespaces {
  /** {@code NamedElement::separator()}. */
  public static final String SEPARATOR = "::";

  private final Uml uml;
  private final UmlClassification classification;

  private UmlNamespaces(Uml uml) {
    this.uml = uml;
    this.classification = UmlClassification.of(uml);
  }

  public static UmlNamespaces of(Uml uml) {
    return new UmlNamespaces(uml);
  }

  // ---------------------------------------------------------------- named elements

  /** {@code NamedElement::allNamespaces()}: the enclosing namespaces, nearest first. */
  public List<Item> allNamespaces(Item element) {
    var out = new ArrayList<Item>();
    var seen = new HashSet<UUID>();
    for (var o = uml.owner(element); uml.is(o, "Namespace") && seen.add(o.id()); o = uml.owner(o))
      out.add(o);
    return out;
  }

  /** {@code NamedElement::allOwningPackages()}: the enclosing packages, nearest first. */
  public List<Item> allOwningPackages(Item element) {
    return allNamespaces(element).stream().filter(n -> uml.is(n, "Package")).toList();
  }

  /**
   * {@code NamedElement::qualifiedName}: the names of the enclosing namespaces and the element,
   * outermost first; none when the element or one of them is unnamed.
   */
  public Optional<String> qualifiedName(Item element) {
    var names = new ArrayList<String>();
    names.add(text(element, "name"));
    for (var n : allNamespaces(element)) names.addFirst(text(n, "name"));
    if (names.stream().anyMatch(String::isEmpty)) return Optional.empty();
    return Optional.of(String.join(SEPARATOR, names));
  }

  /** {@code NamedElement::clientDependency}: the dependencies the element is the client of. */
  public List<Item> clientDependencies(Item element) {
    return uml.children(element.id(), "Dependency");
  }

  // ---------------------------------------------------------------- namespaces

  /** {@code Namespace::elementImport}. */
  public List<Item> elementImports(UUID namespace) {
    return uml.children(namespace, "ElementImport");
  }

  /** {@code Namespace::packageImport}. */
  public List<Item> packageImports(UUID namespace) {
    return uml.children(namespace, "PackageImport");
  }

  /**
   * {@code Namespace::member}: the owned and imported members, and a classifier's inherited ones.
   */
  public List<Item> members(UUID namespace) {
    return members(namespace, new HashSet<>());
  }

  private List<Item> members(UUID namespace, Set<UUID> visiting) {
    var out = new ArrayList<Item>();
    var ids = new HashSet<UUID>();
    var all = new ArrayList<>(classification.ownedMembers(namespace));
    all.addAll(importedMembers(namespace, visiting));
    if (uml.is(namespace, "Classifier")) all.addAll(classification.inheritedMembers(namespace));
    for (var m : all) if (ids.add(m.id())) out.add(m);
    return out;
  }

  /**
   * {@code Namespace::importedMember}: the elements imported by element imports and the visible
   * members of imported packages, except those that collide with each other or an owned member.
   */
  public List<Item> importedMembers(UUID namespace) {
    return importedMembers(namespace, new HashSet<>());
  }

  private List<Item> importedMembers(UUID namespace, Set<UUID> visiting) {
    if (!visiting.add(namespace)) return List.of();
    var candidates = new ArrayList<Item>();
    var ids = new HashSet<UUID>();
    for (var i : elementImports(namespace))
      uml.item(ref(i, "importedElement")).filter(e -> ids.add(e.id())).ifPresent(candidates::add);
    for (var i : packageImports(namespace)) {
      var imported = ref(i, "importedPackage");
      if (imported != null)
        for (var m : visibleMembers(imported, visiting)) if (ids.add(m.id())) candidates.add(m);
    }
    visiting.remove(namespace);
    return importMembers(namespace, candidates);
  }

  /**
   * {@code Namespace::importMembers(imps)}: the imports that collide neither with each other nor
   * with an owned member.
   */
  public List<Item> importMembers(UUID namespace, List<Item> imports) {
    var owned = classification.ownedMembers(namespace);
    return excludeCollisions(namespace, imports).stream()
        .filter(i -> owned.stream().allMatch(m -> isDistinguishableFrom(i, m, namespace)))
        .toList();
  }

  /** {@code Namespace::excludeCollisions(imps)}: the imports distinguishable from the others. */
  public List<Item> excludeCollisions(UUID namespace, List<Item> imports) {
    return imports.stream()
        .filter(
            a ->
                imports.stream()
                    .allMatch(b -> a.id().equals(b.id()) || isDistinguishableFrom(a, b, namespace)))
        .toList();
  }

  /**
   * {@code Namespace::getNamesOfMember(element)}: its name when owned; otherwise the aliases or
   * names it is imported by, directly or through imported packages.
   */
  public SortedSet<String> namesOfMember(UUID namespace, Item element) {
    return namesOfMember(namespace, element, new HashSet<>());
  }

  private SortedSet<String> namesOfMember(UUID namespace, Item element, Set<UUID> visiting) {
    var names = new TreeSet<String>();
    if (namespace.equals(element.ownerId())) {
      if (!text(element, "name").isEmpty()) names.add(text(element, "name"));
      return names;
    }
    if (!visiting.add(namespace)) return names;
    for (var i : elementImports(namespace))
      if (element.id().equals(ref(i, "importedElement"))) {
        var name = text(i, "alias").isEmpty() ? text(element, "name") : text(i, "alias");
        if (!name.isEmpty()) names.add(name);
      }
    if (names.isEmpty())
      for (var i : packageImports(namespace)) {
        var imported = ref(i, "importedPackage");
        if (imported != null) names.addAll(namesOfMember(imported, element, visiting));
      }
    visiting.remove(namespace);
    return names;
  }

  /**
   * {@code NamedElement::isDistinguishableFrom(n, ns)}: of unrelated kinds or without a common name
   * in {@code namespace}; behavioral features of one name are distinguishable by their parameter
   * types.
   */
  public boolean isDistinguishableFrom(Item a, Item b, UUID namespace) {
    if (!uml.env.isA(a.stereotype(), b.stereotype())
        && !uml.env.isA(b.stereotype(), a.stereotype())) return true;
    var common = namesOfMember(namespace, a);
    common.retainAll(namesOfMember(namespace, b));
    if (common.isEmpty()) return true;
    if (uml.is(a, "BehavioralFeature") && uml.is(b, "BehavioralFeature"))
      return classification.isDistinguishableFrom(a, b);
    return false;
  }

  /** The pairs of members that cannot be told apart, each pair once. */
  public List<List<Item>> indistinguishableMembers(UUID namespace) {
    var members = members(namespace);
    var out = new ArrayList<List<Item>>();
    for (int i = 0; i < members.size(); i++)
      for (int j = i + 1; j < members.size(); j++)
        if (!isDistinguishableFrom(members.get(i), members.get(j), namespace))
          out.add(List.of(members.get(i), members.get(j)));
    return out;
  }

  /** {@code Namespace::membersAreDistinguishable()}. */
  public boolean membersAreDistinguishable(UUID namespace) {
    return indistinguishableMembers(namespace).isEmpty();
  }

  // ---------------------------------------------------------------- packages

  /** {@code Package::visibleMembers()}: the members the package makes visible. */
  public List<Item> visibleMembers(UUID pkg) {
    return visibleMembers(pkg, new HashSet<>());
  }

  private List<Item> visibleMembers(UUID pkg, Set<UUID> visiting) {
    return members(pkg, visiting).stream()
        .filter(m -> uml.is(m, "PackageableElement") && makesVisible(pkg, m, visiting))
        .toList();
  }

  /**
   * {@code Package::makesVisible(el)}: a public owned member, an element publicly imported, or a
   * member of a publicly imported package.
   */
  public boolean makesVisible(UUID pkg, Item element) {
    return makesVisible(pkg, element, new HashSet<>());
  }

  private boolean makesVisible(UUID pkg, Item element, Set<UUID> visiting) {
    if (pkg.equals(element.ownerId())) return !literal(element, "visibility").equals("private");
    for (var i : elementImports(pkg))
      if (element.id().equals(ref(i, "importedElement")) && isPublic(i)) return true;
    if (!visiting.add(pkg)) return false;
    try {
      for (var i : packageImports(pkg)) {
        var imported = ref(i, "importedPackage");
        if (imported != null
            && isPublic(i)
            && members(imported, visiting).stream().anyMatch(m -> m.id().equals(element.id())))
          return true;
      }
      return false;
    } finally {
      visiting.remove(pkg);
    }
  }

  private static boolean isPublic(Item i) {
    return !literal(i, "visibility").equals("private");
  }

  /** {@code Package::mustBeOwned()}: packages need no owner. */
  public static boolean mustBeOwned(Item pkg) {
    return false;
  }

  /** {@code Package::nestedPackage}. */
  public List<Item> nestedPackages(UUID pkg) {
    return uml.children(pkg, "Package");
  }

  /** {@code Package::nestingPackage}, or null. */
  public Item nestingPackage(Item pkg) {
    var owner = uml.owner(pkg);
    return uml.is(owner, "Package") ? owner : null;
  }

  /** {@code Package::ownedStereotype}. */
  public List<Item> ownedStereotypes(UUID pkg) {
    return uml.children(pkg, "Stereotype");
  }

  /** {@code Package::ownedType}. */
  public List<Item> ownedTypes(UUID pkg) {
    return uml.children(pkg, "Type");
  }

  // ---------------------------------------------------------------- profiles

  /**
   * {@code Package::containingProfile()}, {@code Stereotype::containingProfile()} and {@code
   * Stereotype::profile}: the element itself when a profile, else the nearest enclosing profile; or
   * null.
   */
  public Item containingProfile(Item element) {
    if (uml.is(element, "Profile")) return element;
    for (var n : allNamespaces(element)) if (uml.is(n, "Profile")) return n;
    return null;
  }

  /**
   * {@code Package::allApplicableStereotypes()}: the stereotypes the package and its nested
   * packages own.
   */
  public List<Item> allApplicableStereotypes(UUID pkg) {
    var out = new ArrayList<>(ownedStereotypes(pkg));
    for (var p : nestedPackages(pkg)) out.addAll(allApplicableStereotypes(p.id()));
    return out;
  }

  /** {@code Package::profileApplication}. */
  public List<Item> profileApplications(UUID pkg) {
    return uml.children(pkg, "ProfileApplication");
  }

  /**
   * The profiles applied to the element or a package enclosing it, with the profiles they nest or
   * import: applying a profile applies those recursively.
   */
  public Set<UUID> appliedProfiles(Item element) {
    var out = new LinkedHashSet<UUID>();
    var queue = new ArrayDeque<UUID>();
    var scopes = new ArrayList<Item>();
    if (uml.is(element, "Package")) scopes.add(element);
    scopes.addAll(allOwningPackages(element));
    for (var p : scopes)
      for (var a : profileApplications(p.id())) {
        var profile = ref(a, "appliedProfile");
        if (profile != null) queue.add(profile);
      }
    while (!queue.isEmpty()) {
      var profile = queue.poll();
      if (!uml.is(profile, "Profile") || !out.add(profile)) continue;
      for (var p : nestedPackages(profile)) queue.add(p.id());
      for (var i : packageImports(profile)) {
        var imported = ref(i, "importedPackage");
        if (imported != null) queue.add(imported);
      }
    }
    return out;
  }

  // ---------------------------------------------------------------- stereotypes

  /** The extensions a stereotype owns. */
  public List<Item> extensions(UUID stereotype) {
    return uml.children(stereotype, "Extension");
  }

  /**
   * The metaclasses a stereotype extends, by its own extensions and those of the stereotypes it
   * specializes; an abstract one stands for its specializations.
   */
  public SortedSet<String> metaclasses(UUID stereotype) {
    var out = new TreeSet<String>();
    for (var s : uml.generalsAndSelf(stereotype))
      for (var e : extensions(s))
        if (!literal(e, "metaclass").isEmpty()) out.add(literal(e, "metaclass"));
    return out;
  }

  /**
   * The icon {@code element} shows: the first icon of its applied stereotypes, or of the
   * stereotypes they specialize, that can be drawn, as SVG markup or a {@code data:image/png} URI.
   * An icon is drawable when its content is SVG markup or base64 PNG (format {@code SVG} or {@code
   * PNG}, or a MIME type), or its location is a {@code data:} URI of either; icons at other
   * locations are not fetched.
   */
  public Optional<String> icon(Item element) {
    for (var application : uml.children(element.id(), "StereotypeApplication")) {
      var stereotype = ref(application, "stereotype");
      if (stereotype == null) continue;
      for (var s : uml.generalsAndSelf(stereotype)) {
        var icons = uml.item(s).map(i -> i.values().get("icons")).orElse(null);
        if (!(icons instanceof Value.Many many)) continue;
        for (var v : many.values())
          if (v instanceof Value.Struct image) {
            var drawable = drawable(image);
            if (drawable != null && IconImage.parse(drawable).isPresent())
              return Optional.of(drawable);
          }
      }
    }
    return Optional.empty();
  }

  private static final String PNG_DATA = "data:image/png;base64,";
  private static final String SVG_DATA = "data:image/svg+xml";

  private static String drawable(Value.Struct image) {
    var content = field(image, "content").strip();
    var format = field(image, "format").strip().toLowerCase(Locale.ROOT);
    var location = field(image, "location").strip();
    if (!content.isEmpty()) {
      if ((format.equals("svg") || format.equals("image/svg+xml") || format.isEmpty())
          && content.startsWith("<")) return content;
      if (format.equals("png") || format.equals("image/png"))
        return PNG_DATA + content.replaceAll("\\s", "");
    }
    if (location.startsWith(PNG_DATA)) return location;
    if (location.startsWith(SVG_DATA)) {
      int comma = location.indexOf(',');
      if (comma < 0) return null;
      var data = location.substring(comma + 1);
      try {
        var svg =
            location.substring(0, comma).endsWith(";base64")
                ? new String(
                    Base64.getMimeDecoder().decode(data), java.nio.charset.StandardCharsets.UTF_8)
                : java.net.URLDecoder.decode(data, java.nio.charset.StandardCharsets.UTF_8);
        return svg.strip().startsWith("<") ? svg.strip() : null;
      } catch (IllegalArgumentException e) {
        return null;
      }
    }
    return null;
  }

  private static String field(Value.Struct image, String key) {
    return image.fields().get(key) instanceof Value.Text t ? t.value() : "";
  }

  /**
   * Whether a stereotype may be applied to {@code element}: one of its metaclasses, or one it
   * inherits, is the element's kind or a kind it specializes.
   */
  public boolean extendsElement(UUID stereotype, Item element) {
    for (var s : uml.generalsAndSelf(stereotype))
      for (var e : extensions(s)) if (extendsKindOf(e, element)) return true;
    return false;
  }

  private boolean extendsKindOf(Item extension, Item element) {
    var metaclass = literal(extension, "metaclass");
    return !metaclass.isEmpty() && uml.is(element, metaclass);
  }

  /**
   * The stereotypes the applied profiles require on the element: those with a required extension of
   * its kind. Profiles and their contents are not stereotyped.
   */
  public List<Item> requiredStereotypes(Item element) {
    var out = new ArrayList<Item>();
    if (containingProfile(element) != null) return out;
    for (var profile : appliedProfiles(element))
      for (var s : allApplicableStereotypes(profile))
        for (var e : extensions(s.id()))
          if (bool(e, "isRequired") && extendsKindOf(e, element) && !out.contains(s)) out.add(s);
    return out;
  }
}
