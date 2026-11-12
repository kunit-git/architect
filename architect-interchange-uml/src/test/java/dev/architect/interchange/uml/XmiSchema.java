package dev.architect.interchange.uml;

import dev.architect.model.json.JsonValue.*;
import dev.architect.model.json.StrictJson;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.*;

/**
 * Validates an XMI document against the official machine-readable metamodels of the pinned UML
 * 2.5.1 baseline (docs/standards/artifacts.json): {@code UML.xmi}, {@code PrimitiveTypes.xmi},
 * {@code StandardProfile.xmi}, {@code UMLDI.xmi} and DD 1.1's {@code DI.xmi} and {@code DC.xmi},
 * read from {@code target/standards} where {@code scripts/standards.py fetch} puts them. Validation
 * does not use Architect's reader or writer; profile name escaping uses the shared NCName helper.
 *
 * <p>The XMI 2.5.1 serialization rules checked: every element's type is a concrete metaclass of a
 * known namespace (from its tag or {@code xmi:type}) conforming to the property that holds it;
 * every attribute and child element is a non-derived property of that type or of a general,
 * composite properties are child elements and the container end of a composition is never written;
 * primitive values are well formed, enumeration values are literals, references resolve to elements
 * (or {@code href}s to elements of the pinned documents) whose type conforms to the property's
 * type; no property has more values than its upper bound, and a required property without a default
 * has a value; XML IDs are unique. Stereotype applications are checked against the profiles defined
 * in the document and the standard profile: the stereotype exists, its {@code base_} reference
 * names an element of the extended metaclass, and every other attribute is one of its properties.
 */
final class XmiSchema {
  static final String XMI = "http://www.omg.org/spec/XMI/20131001";
  static final String UML = "http://www.omg.org/spec/UML/20161101";
  static final Path CACHE = Path.of("..", "target", "standards", "UML-2.5.1");

  /** The pinned documents by the URLs other documents use for them, and their files. */
  private static final Map<String, String> DOCUMENTS =
      Map.of(
          UML + "/UML.xmi",
          "UML.xmi",
          UML + "/PrimitiveTypes.xmi",
          "PrimitiveTypes.xmi",
          "http://www.omg.org/spec/UML/20131001/PrimitiveTypes.xmi",
          "PrimitiveTypes.xmi",
          UML + "/StandardProfile.xmi",
          "StandardProfile.xmi",
          UML + "/UMLDI.xmi",
          "UMLDI.xmi",
          "http://www.omg.org/spec/DD/20131001/DI.xmi",
          "DD-DI.xmi",
          "http://www.omg.org/spec/DD/20131001/DC.xmi",
          "DD-DC.xmi");

  /** A metaclass, data type, enumeration, primitive type or stereotype. */
  static final class Type {
    final String key;
    final String name;
    final String metaclass;
    String namespace;
    boolean isAbstract;
    final List<String> generals = new ArrayList<>();
    final Map<String, Prop> own = new LinkedHashMap<>();
    final Set<String> literals = new HashSet<>();

    Type(String key, String name, String metaclass) {
      this.key = key;
      this.name = name;
      this.metaclass = metaclass;
    }

    boolean isValue() {
      return metaclass.equals("Enumeration") || metaclass.equals("PrimitiveType");
    }

    @Override
    public String toString() {
      return name;
    }
  }

  /** A property: its type, bounds and how XMI serializes it. */
  static final class Prop {
    String key;
    String name;
    String type;
    int lower = 1;
    int upper = 1;
    boolean derived;
    boolean composite;
    boolean hasDefault;
    String association;
    final List<String> redefines = new ArrayList<>();
    final List<String> subsets = new ArrayList<>();

    /** A composite property subsetting a composite one: written by reference to its element. */
    boolean subsetsComposite;

    /** The opposite end of a composition: its value is the container, never written. */
    boolean container;
  }

  private final Map<String, Type> types = new HashMap<>();
  private final Map<String, Type> byNamespace = new HashMap<>();
  private final Map<String, Set<String>> ids = new HashMap<>();
  private final Map<String, String> externalMetaclasses = new HashMap<>();
  private final Map<String, Prop> props = new HashMap<>();
  private final Map<String, List<String>> associationEnds = new HashMap<>();

  private XmiSchema() {}

  /** True when the pinned metamodels have been fetched. */
  static boolean available() {
    return DOCUMENTS.values().stream().allMatch(f -> Files.isRegularFile(CACHE.resolve(f)));
  }

  private static XmiSchema instance;

  static synchronized XmiSchema load() throws Exception {
    if (instance != null) return instance;
    var manifest =
        (JsonObject)
            StrictJson.parse(
                Files.readAllBytes(Path.of("..", "docs", "standards", "artifacts.json")));
    for (var entry : ((JsonArray) manifest.members().get("artifacts")).elements()) {
      var fields = ((JsonObject) entry).members();
      var path = ((JsonString) fields.get("path")).value();
      if (!path.startsWith("UML-2.5.1/")
          || !DOCUMENTS.containsValue(Path.of(path).getFileName().toString())) continue;
      var file = CACHE.resolve(Path.of(path).getFileName());
      var actual =
          HexFormat.of()
              .formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file)));
      if (!actual.equals(((JsonString) fields.get("sha256")).value()))
        throw new IllegalStateException(
            "Changed metamodel: "
                + file
                + "; run scripts/standards.py fetch --standard UML --metamodels-only");
    }
    var schema = new XmiSchema();
    for (var file : new TreeSet<>(DOCUMENTS.values())) schema.read(file);
    schema.resolve();
    instance = schema;
    return schema;
  }

  // ---------------------------------------------------------------- the metamodels

  private void read(String file) throws Exception {
    var doc = parse(Files.readAllBytes(CACHE.resolve(file)));
    var fileIds = new HashSet<String>();
    var all = doc.getElementsByTagName("*");
    for (int i = 0; i < all.getLength(); i++) {
      var element = (Element) all.item(i);
      var id = element.getAttributeNS(XMI, "id");
      if (!id.isEmpty()) {
        fileIds.add(id);
        var metaclass = element.getAttributeNS(XMI, "type");
        if (metaclass.startsWith("uml:"))
          externalMetaclasses.put(file + "#" + id, metaclass.substring(4));
        else if (UML.equals(element.getNamespaceURI()))
          externalMetaclasses.put(file + "#" + id, element.getLocalName());
      }
    }
    ids.put(file, fileIds);
    for (var pkg : children(doc.getDocumentElement()))
      readPackage(file, pkg, pkg.getAttribute("URI"));
  }

  private void readPackage(String file, Element pkg, String uri) {
    for (var e : children(pkg)) {
      var xmiType = e.getAttributeNS(XMI, "type");
      var metaclass = xmiType.substring(xmiType.indexOf(':') + 1);
      switch (metaclass) {
        case "Package", "Profile" ->
            readPackage(file, e, e.getAttribute("URI").isEmpty() ? uri : e.getAttribute("URI"));
        case "Class", "DataType", "Enumeration", "PrimitiveType", "Stereotype" -> {
          var key = file + "#" + e.getAttributeNS(XMI, "id");
          var t = new Type(key, e.getAttribute("name"), metaclass);
          t.namespace = uri;
          t.isAbstract = "true".equals(e.getAttribute("isAbstract"));
          for (var c : children(e))
            switch (c.getLocalName()) {
              case "generalization" -> t.generals.add(ref(file, c, "general"));
              case "ownedAttribute" -> {
                var p = property(file, c);
                t.own.put(p.name, p);
              }
              case "ownedLiteral" -> t.literals.add(c.getAttribute("name"));
              default -> {}
            }
          types.put(key, t);
          if (!uri.isEmpty()) byNamespace.putIfAbsent(uri + "#" + t.name, t);
        }
        case "Association" -> {
          var key = file + "#" + e.getAttributeNS(XMI, "id");
          var ends = refs(file, e, "memberEnd");
          for (var c : children(e)) if (c.getLocalName().equals("ownedEnd")) property(file, c);
          associationEnds.put(key, ends);
        }
        default -> {}
      }
    }
  }

  private Prop property(String file, Element e) {
    var p = new Prop();
    p.key = file + "#" + e.getAttributeNS(XMI, "id");
    p.name = e.getAttribute("name");
    p.type = ref(file, e, "type");
    p.derived = "true".equals(e.getAttribute("isDerived"));
    p.composite = "composite".equals(e.getAttribute("aggregation"));
    p.association = ref(file, e, "association");
    p.redefines.addAll(refs(file, e, "redefinedProperty"));
    p.subsets.addAll(refs(file, e, "subsettedProperty"));
    for (var c : children(e))
      switch (c.getLocalName()) {
        case "lowerValue" -> p.lower = Integer.parseInt(value(c, "0"));
        case "upperValue" -> {
          var v = value(c, "0");
          p.upper = v.equals("*") ? Integer.MAX_VALUE : Integer.parseInt(v);
        }
        case "defaultValue" -> p.hasDefault = true;
        default -> {}
      }
    props.put(p.key, p);
    return p;
  }

  private static String value(Element e, String absent) {
    return e.hasAttribute("value") ? e.getAttribute("value") : absent;
  }

  /** A reference attribute or {@code href} child, as {@code file#id}. */
  private static String ref(String file, Element e, String name) {
    var all = refs(file, e, name);
    return all.isEmpty() ? null : all.getFirst();
  }

  /** The references of a property: attribute IDs, {@code xmi:idref} or {@code href} children. */
  private static List<String> refs(String file, Element e, String name) {
    var out = new ArrayList<String>();
    if (e.hasAttribute(name))
      for (var id : e.getAttribute(name).trim().split("\\s+"))
        if (!id.isEmpty()) out.add(file + "#" + id);
    for (var c : children(e))
      if (c.getLocalName().equals(name)) {
        if (c.hasAttribute("href")) out.add(href(c.getAttribute("href")));
        else if (c.hasAttributeNS(XMI, "idref"))
          out.add(file + "#" + c.getAttributeNS(XMI, "idref"));
      }
    return out;
  }

  private static String href(String href) {
    int hash = href.indexOf('#');
    var file = DOCUMENTS.get(href.substring(0, hash));
    return (file == null ? href.substring(0, hash) : file) + "#" + href.substring(hash + 1);
  }

  private void resolve() {
    for (var p : props.values())
      if (p.composite)
        for (var s : p.subsets)
          if (props.containsKey(s) && props.get(s).composite) p.subsetsComposite = true;
    for (var p : props.values()) {
      if (p.association == null) continue;
      for (var other : associationEnds.getOrDefault(p.association, List.of()))
        if (!other.equals(p.key) && props.containsKey(other) && props.get(other).composite)
          p.container = true;
    }
  }

  // ---------------------------------------------------------------- types

  boolean conforms(Type t, String to) {
    if (t == null || to == null) return false;
    if (t.key.equals(to)) return true;
    for (var g : t.generals) if (conforms(types.get(g), to)) return true;
    return false;
  }

  /**
   * Every property of {@code t} by name, the most specific declaration first. A property another
   * one redefines anywhere in the hierarchy is left out, whichever path reaches it first.
   */
  Map<String, Prop> properties(Type t) {
    var ancestors = new ArrayList<Type>();
    var queue = new ArrayDeque<Type>(List.of(t));
    var seen = new HashSet<String>();
    while (!queue.isEmpty()) {
      var next = queue.poll();
      if (next == null || !seen.add(next.key)) continue;
      ancestors.add(next);
      for (var g : next.generals) queue.add(types.get(g));
    }
    var redefined = new HashSet<String>();
    for (var a : ancestors) for (var p : a.own.values()) redefined.addAll(p.redefines);
    var out = new LinkedHashMap<String, Prop>();
    for (var a : ancestors)
      for (var entry : a.own.entrySet()) {
        var p = entry.getValue();
        if (p.key != null && redefined.contains(p.key)) continue;
        out.putIfAbsent(entry.getKey(), p);
      }
    return out;
  }

  Type type(String namespace, String name) {
    return byNamespace.get(namespace + "#" + name);
  }

  /**
   * The properties XMI writes for UML's concrete metaclasses, as {@code Owner::name}: declared by
   * the metaclass or a general, neither derived nor the container end of a composition.
   */
  SortedSet<String> writable() {
    var out = new TreeSet<String>();
    for (var t : types.values()) {
      if (!UML.equals(t.namespace) || !t.metaclass.equals("Class") || t.isAbstract) continue;
      for (var p : properties(t).values())
        if (!p.derived && !p.container)
          for (var o : types.values())
            if (o.own.get(p.name) == p && UML.equals(o.namespace)) out.add(o.name + "::" + p.name);
    }
    return out;
  }

  /** The concrete UML metaclasses. */
  Set<String> umlMetaclasses() {
    var out = new TreeSet<String>();
    for (var t : types.values())
      if (UML.equals(t.namespace) && t.metaclass.equals("Class") && !t.isAbstract) out.add(t.name);
    return out;
  }

  // ---------------------------------------------------------------- documents

  /**
   * What a validation found: {@code problems} make the document invalid XMI of the metamodels;
   * {@code incomplete} lists required values a model under construction may still lack (XMI's
   * schema production makes every property optional, so they are model findings, not document
   * errors); {@code features} are the (type::property) pairs the document uses.
   */
  record Result(List<String> problems, List<String> incomplete, SortedSet<String> features) {}

  Result validate(String xml) throws Exception {
    // Document-local profile definitions must not leak into a later validation (or another test).
    var scope = new XmiSchema();
    scope.types.putAll(types);
    scope.byNamespace.putAll(byNamespace);
    scope.ids.putAll(ids);
    scope.externalMetaclasses.putAll(externalMetaclasses);
    scope.props.putAll(props);
    scope.associationEnds.putAll(associationEnds);
    return scope.new Run(parse(xml.getBytes(StandardCharsets.UTF_8))).run();
  }

  private final class Run {
    final Document doc;
    final List<String> problems = new ArrayList<>();
    final List<String> incomplete = new ArrayList<>();
    final SortedSet<String> features = new TreeSet<>();
    final Map<String, Element> byId = new HashMap<>();
    final Map<Element, Type> typeOf = new HashMap<>();
    final Map<String, Type> stereotypes = new HashMap<>();
    final List<Runnable> deferred = new ArrayList<>();

    Run(Document doc) {
      this.doc = doc;
    }

    Result run() {
      var all = doc.getElementsByTagName("*");
      for (int i = 0; i < all.getLength(); i++) {
        var e = (Element) all.item(i);
        var id = e.getAttributeNS(XMI, "id");
        if (!id.isEmpty() && byId.put(id, e) != null) problems.add("duplicate xmi:id " + id);
      }
      var root = doc.getDocumentElement();
      if (!XMI.equals(root.getNamespaceURI()) || !root.getLocalName().equals("XMI"))
        problems.add("the root is not xmi:XMI");
      profiles(root);
      for (var top : children(root)) {
        if (XMI.equals(top.getNamespaceURI())) continue;
        var t = stereotypes.get(top.getNamespaceURI() + "#" + top.getLocalName());
        if (t != null) {
          application(top, t);
          continue;
        }
        var type = type(top.getNamespaceURI(), top.getLocalName());
        if (type == null) {
          problems.add("unknown top-level element " + top.getTagName());
          continue;
        }
        element(top, type, null);
      }
      deferred.forEach(Runnable::run);
      return new Result(problems, incomplete, features);
    }

    /** Stereotypes of the profiles in the document and of the standard profile, by namespace. */
    void profiles(Element root) {
      for (var t : types.values())
        if (t.metaclass.equals("Stereotype")) stereotypes.put(t.namespace + "#" + t.name, t);
      var all = root.getElementsByTagName("*");
      for (int i = 0; i < all.getLength(); i++) {
        var e = (Element) all.item(i);
        if (!"uml:Profile".equals(e.getAttributeNS(XMI, "type"))
            && !(UML.equals(e.getNamespaceURI()) && e.getLocalName().equals("Profile"))) continue;
        var id = e.getAttributeNS(XMI, "id");
        var uri =
            e.hasAttribute("URI")
                ? e.getAttribute("URI")
                : "http://architect.dev/xmi/profiles/" + id;
        var local = new HashMap<String, Type>();
        for (var s : descendants(e))
          if ("uml:Stereotype".equals(s.getAttributeNS(XMI, "type"))) {
            var t =
                new Type(
                    "doc#" + s.getAttributeNS(XMI, "id"), s.getAttribute("name"), "Stereotype");
            t.namespace = uri;
            for (var c : children(s))
              if (c.getLocalName().equals("ownedAttribute")) {
                var p = new Prop();
                p.name = c.getAttribute("name");
                p.upper = 1;
                p.lower = 0;
                t.own.put(p.name, p);
              } else if (c.getLocalName().equals("generalization"))
                t.generals.add("doc#" + c.getAttribute("general"));
            local.put(t.key, t);
            stereotypes.put(uri + "#" + Xmi.ncName(t.name), t);
            for (var p : List.copyOf(t.own.values())) t.own.putIfAbsent(Xmi.ncName(p.name), p);
          }
        types.putAll(local);
      }
    }

    void application(Element e, Type stereotype) {
      var props = properties(stereotype);
      for (var a : attributes(e)) {
        var name = a.getLocalName() == null ? a.getName() : a.getLocalName();
        if (a.getNamespaceURI() != null) continue;
        if (name.startsWith("base_")) {
          if (!props.containsKey(name)) {
            problems.add(where(e) + ": «" + stereotype.name + "» has no property " + name);
            continue;
          }
          var metaclass = type(UML, name.substring(5));
          var target = byId.get(a.getValue());
          if (target == null) problems.add(where(e) + ": " + name + " names no element");
          else if (metaclass != null)
            deferred.add(
                () -> {
                  if (!conforms(typeOf.get(target), metaclass.key))
                    problems.add(where(e) + ": " + name + " names a " + typeOf.get(target));
                });
          continue;
        }
        if (!props.containsKey(name) && !props.containsKey(unescape(name)))
          problems.add(where(e) + ": «" + stereotype.name + "» has no property " + name);
      }
    }

    void element(Element e, Type declared, Prop holder) {
      var type = declared;
      var xmiType = e.getAttributeNS(XMI, "type");
      if (!xmiType.isEmpty()) {
        int colon = xmiType.indexOf(':');
        var ns = colon < 0 ? null : e.lookupNamespaceURI(xmiType.substring(0, colon));
        type = type(ns, xmiType.substring(colon + 1));
        if (type == null) {
          problems.add(where(e) + ": unknown xmi:type " + xmiType);
          return;
        }
        if (declared != null && !conforms(type, declared.key))
          problems.add(
              where(e)
                  + ": a "
                  + type
                  + " cannot be a "
                  + declared
                  + (holder == null ? "" : " (" + holder.name + ")"));
      }
      if (type == null) {
        problems.add(where(e) + ": no type");
        return;
      }
      if (type.isAbstract) problems.add(where(e) + ": " + type + " is abstract");
      typeOf.put(e, type);
      var props = properties(type);
      var counts = new HashMap<String, Integer>();
      for (var a : attributes(e)) {
        if (a.getNamespaceURI() != null) {
          if (XMI.equals(a.getNamespaceURI())
              && !Set.of("id", "uuid", "type", "label").contains(a.getLocalName()))
            problems.add(where(e) + ": xmi:" + a.getLocalName() + " on an element");
          continue;
        }
        var name = a.getName();
        if (name.startsWith("xmlns")) continue;
        var p = props.get(name);
        if (p == null) {
          problems.add(where(e) + ": " + type + " has no property " + name);
          continue;
        }
        features.add(owner(p) + "::" + p.name);
        check(e, type, p, a.getValue(), counts);
      }
      for (var c : children(e)) {
        if (XMI.equals(c.getNamespaceURI())) continue;
        if (c.getNamespaceURI() != null) {
          problems.add(where(c) + ": a namespaced element " + c.getTagName() + " inside " + type);
          continue;
        }
        var p = props.get(c.getLocalName());
        if (p == null) {
          problems.add(where(c) + ": " + type + " has no property " + c.getLocalName());
          continue;
        }
        features.add(owner(p) + "::" + p.name);
        counts.merge(p.name, 1, Integer::sum);
        if (p.derived) problems.add(where(c) + ": " + p.name + " is derived and not written");
        if (p.container) problems.add(where(c) + ": " + p.name + " is a container and not written");
        var valueType = types.get(p.type);
        if (c.hasAttribute("href") || c.hasAttributeNS(XMI, "idref")) {
          if (p.composite && !p.subsetsComposite)
            problems.add(where(c) + ": composite " + p.name + " by reference");
          if (c.hasAttribute("href")) href(c, p, c.getAttribute("href"));
          else reference(c, p, c.getAttributeNS(XMI, "idref"));
          continue;
        }
        if (valueType != null && valueType.isValue()) {
          literal(c, p, valueType, c.getTextContent());
          continue;
        }
        if (!p.composite && (valueType == null || !valueType.metaclass.equals("DataType")))
          problems.add(where(c) + ": " + p.name + " is not composite, so it is a reference");
        element(c, valueType, p);
      }
      for (var p : props.values()) {
        int n = counts.getOrDefault(p.name, 0);
        if (n > p.upper) problems.add(where(e) + ": " + n + " values of " + p.name);
        if (n < p.lower && !p.derived && !p.container && !p.hasDefault && !redefinedAway(type, p))
          incomplete.add(where(e) + ": " + type + " needs " + p.name);
      }
    }

    /** UMLDI's {@code UMLNameLabel::modeElement} misspells the property it redefines. */
    boolean redefinedAway(Type type, Prop p) {
      return p.name.equals("modeElement");
    }

    void check(Element e, Type type, Prop p, String value, Map<String, Integer> counts) {
      if (p.derived) problems.add(where(e) + ": " + p.name + " is derived and not written");
      if (p.container) problems.add(where(e) + ": " + p.name + " is a container and not written");
      if (p.composite && !p.subsetsComposite)
        problems.add(where(e) + ": composite " + p.name + " written as an attribute");
      var valueType = types.get(p.type);
      if (valueType != null && valueType.isValue()) {
        counts.merge(p.name, 1, Integer::sum);
        literal(e, p, valueType, value);
        return;
      }
      for (var token : value.trim().split("\\s+")) {
        if (token.isEmpty()) continue;
        counts.merge(p.name, 1, Integer::sum);
        reference(e, p, token);
      }
    }

    void literal(Element e, Prop p, Type t, String value) {
      if (t.metaclass.equals("Enumeration")) {
        if (!t.literals.contains(value))
          problems.add(where(e) + ": " + value + " is no literal of " + t + " (" + p.name + ")");
        return;
      }
      var ok =
          switch (t.name) {
            case "Boolean" -> value.equals("true") || value.equals("false");
            case "Integer" -> value.matches("[+-]?\\d+");
            case "Real" ->
                value.matches("[+-]?(\\d+(\\.\\d*)?|\\.\\d+)([eE][+-]?\\d+)?|INF|-INF|NaN");
            case "UnlimitedNatural" -> value.equals("*") || value.matches("\\d+");
            default -> true;
          };
      if (!ok) problems.add(where(e) + ": " + value + " is no " + t + " (" + p.name + ")");
    }

    void reference(Element e, Prop p, String id) {
      var target = byId.get(id);
      if (target == null) {
        problems.add(where(e) + ": " + p.name + " names " + id + ", which is not in the document");
        return;
      }
      deferred.add(
          () -> {
            var t = typeOf.get(target);
            if (t == null) return;
            if (!conforms(t, p.type))
              problems.add(where(e) + ": " + p.name + " cannot name a " + t);
          });
    }

    void href(Element e, Prop p, String href) {
      int hash = href.indexOf('#');
      if (hash < 0) {
        problems.add(where(e) + ": " + p.name + " href without fragment " + href);
        return;
      }
      var file = DOCUMENTS.get(href.substring(0, hash));
      if (file == null) {
        problems.add(where(e) + ": " + p.name + " refers to an unknown document " + href);
        return;
      }
      if (!ids.get(file).contains(href.substring(hash + 1))) {
        problems.add(where(e) + ": " + href + " names nothing");
        return;
      }
      var metaclass = externalMetaclasses.get(file + href.substring(hash));
      if (metaclass != null && !conforms(type(UML, metaclass), p.type))
        problems.add(where(e) + ": " + p.name + " cannot name an external " + metaclass);
    }

    String owner(Prop p) {
      for (var t : types.values()) if (t.own.get(p.name) == p) return t.name;
      return "?";
    }

    String where(Element e) {
      var id = e.getAttributeNS(XMI, "id");
      return e.getTagName() + (id.isEmpty() ? "" : "[" + id + "]");
    }
  }

  private static String unescape(String name) {
    return name;
  }

  // ---------------------------------------------------------------- XML

  static Document parse(byte[] bytes) throws Exception {
    var factory = DocumentBuilderFactory.newInstance();
    factory.setNamespaceAware(true);
    factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
    return factory.newDocumentBuilder().parse(new ByteArrayInputStream(bytes));
  }

  static List<Element> children(Element e) {
    var out = new ArrayList<Element>();
    for (var n = e.getFirstChild(); n != null; n = n.getNextSibling())
      if (n instanceof Element c) out.add(c);
    return out;
  }

  static List<Element> descendants(Element e) {
    var out = new ArrayList<Element>();
    var all = e.getElementsByTagName("*");
    for (int i = 0; i < all.getLength(); i++) out.add((Element) all.item(i));
    return out;
  }

  static List<Attr> attributes(Element e) {
    var out = new ArrayList<Attr>();
    var map = e.getAttributes();
    for (int i = 0; i < map.getLength(); i++) out.add((Attr) map.item(i));
    return out;
  }
}
