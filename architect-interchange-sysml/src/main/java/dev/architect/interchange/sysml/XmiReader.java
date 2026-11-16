package dev.architect.interchange.sysml;

import static dev.architect.interchange.sysml.SysmlXmi.*;

import dev.architect.interchange.InterchangeException;
import dev.architect.interchange.Loss;
import dev.architect.model.Extensions;
import dev.architect.model.OrderKey;
import dev.architect.model.generic.Item;
import dev.architect.model.generic.StereotypeId;
import dev.architect.model.generic.Value;
import dev.architect.model.json.JsonSyntaxException;
import dev.architect.model.json.JsonValue.JsonObject;
import dev.architect.model.json.StrictJson;
import dev.architect.profile.kerml.KermlProfile;
import dev.architect.profile.kerml.mapping.StableIds;
import dev.architect.profile.sysml2.Sysml2Profile;
import dev.architect.profiles.ProfileEnvironment;
import dev.architect.profiles.PropertyDescriptor;
import dev.architect.profiles.ValueCodec;
import dev.architect.profiles.ValueFormatException;
import dev.architect.profiles.ValueType;
import dev.architect.profiles.model.Snapshot;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.Supplier;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Element;

/**
 * Reads XMI of the SysML 2.0 or KerML 1.0 abstract syntax into items (ADR 0018, phase 7), the
 * inverse of {@link XmiWriter}: memberships become ownership and roles, the relationships Architect
 * folds become reference properties, literal expressions become value texts and connector end
 * features become ends. Architect's extension restores the stereotype, role and values it carries.
 *
 * <p>An element whose {@code elementId} (or {@code xmi:id}) is a UUID keeps it, so a re-import
 * updates the same items; other IDs are derived from the source and the XMI ID. Content that has no
 * place in the profile is left out and reported.
 */
final class XmiReader {
  private final Snapshot model;
  private final ProfileEnvironment env;
  private final UUID target;
  private final UUID sourceNs;
  private final Supplier<UUID> ids;
  private final Metamodel mm = Metamodel.INSTANCE;
  private final List<Loss> report = new ArrayList<>();

  /** XMI ID → item ID. */
  private final Map<String, UUID> idOf = new HashMap<>();

  private final Map<UUID, Node> nodes = new LinkedHashMap<>();

  /** An item being read: its fields, and its references not yet resolved. */
  private static final class Node {
    UUID id;
    UUID owner;
    String role;
    StereotypeId stereotype;
    final SortedMap<String, Value> values = new TreeMap<>();
    final Map<String, List<String>> refs = new LinkedHashMap<>();
    Extensions extensions = Extensions.NONE;
    String xmiId;
  }

  XmiReader(Snapshot model, UUID target, String source, Supplier<UUID> ids) {
    this.model = model;
    this.env = model.environment();
    this.target = target;
    this.sourceNs = StableIds.v5(SYNTHESIZED, "source:" + source);
    this.ids = ids;
  }

  record Result(List<Item> items, List<Loss> report) {}

  Result read(byte[] bytes) throws InterchangeException {
    var doc = parse(bytes);
    var root = doc.getDocumentElement();
    var tops = new ArrayList<Element>();
    if (isXmi(root.getNamespaceURI()) && root.getLocalName().equals("XMI")) {
      for (var c : elements(root)) if (isModel(c.getNamespaceURI())) tops.add(c);
    } else if (isModel(root.getNamespaceURI())) tops.add(root);
    if (tops.isEmpty()) throw new InterchangeException("The file holds no SysML or KerML elements");
    for (var t : tops) assignIds(t);
    for (var t : tops) {
      var mc = metaclassOf(t);
      if (mc.equals("Namespace")) {
        idOf.put(xmiId(t), target);
        members(t, null);
      } else element(t, target, null, null, null);
    }
    // References.
    var items = new ArrayList<Item>();
    var orderKeys = orderKeys();
    for (var n : nodes.values()) {
      for (var e : n.refs.entrySet()) {
        var p = env.property(n.stereotype, e.getKey()).orElse(null);
        if (p == null) continue;
        var targets = new ArrayList<Value>();
        for (var token : e.getValue()) {
          var id = resolve(token);
          if (id == null)
            report.add(
                new Loss(
                    "UNRESOLVED_REFERENCE",
                    n.xmiId,
                    n.stereotype.name(),
                    e.getKey()
                        + " refers to "
                        + token
                        + ", which is neither in the file nor in the model"));
          else targets.add(new Value.Ref(id));
        }
        if (targets.isEmpty()) continue;
        if (p.many()) {
          var list = new ArrayList<Value>();
          if (n.values.get(e.getKey()) instanceof Value.Many m) list.addAll(m.values());
          list.addAll(targets);
          n.values.put(e.getKey(), new Value.Many(list));
        } else n.values.put(e.getKey(), targets.getFirst());
      }
      items.add(
          new Item(
              n.id, n.owner, n.role, orderKeys.get(n.id), n.stereotype, n.values, n.extensions));
    }
    return new Result(items, report);
  }

  // ---- parsing --------------------------------------------------------------------------------

  private static org.w3c.dom.Document parse(byte[] bytes) throws InterchangeException {
    try {
      var factory = DocumentBuilderFactory.newInstance();
      factory.setNamespaceAware(true);
      factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
      factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
      factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
      factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
      factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
      factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
      factory.setXIncludeAware(false);
      factory.setExpandEntityReferences(false);
      var builder = factory.newDocumentBuilder();
      builder.setErrorHandler(null);
      return builder.parse(new ByteArrayInputStream(bytes));
    } catch (Exception e) {
      throw new InterchangeException("The file is not well-formed XML: " + e.getMessage());
    }
  }

  private static boolean isXmi(String ns) {
    return ns != null && (XMI_NS.equals(ns) || OTHER_XMI_NS.contains(ns));
  }

  private static boolean isModel(String ns) {
    return ns != null
        && (ns.equals(SYSML_NS)
            || ns.equals(KERML_NS)
            || ns.startsWith("https://www.omg.org/spec/SysML/")
            || ns.startsWith("https://www.omg.org/spec/KerML/")
            || ns.startsWith("http://www.omg.org/spec/SysML/")
            || ns.startsWith("http://www.omg.org/spec/KerML/"));
  }

  private static List<Element> elements(Element e) {
    var out = new ArrayList<Element>();
    for (var n = e.getFirstChild(); n != null; n = n.getNextSibling())
      if (n instanceof Element c) out.add(c);
    return out;
  }

  private static List<Element> children(Element e, String localName) {
    var out = new ArrayList<Element>();
    for (var c : elements(e))
      if (localName.equals(c.getLocalName()) && c.getNamespaceURI() == null) out.add(c);
    return out;
  }

  /** The metaclass of an element: its {@code xmi:type} (or {@code xsi:type}), else its tag. */
  private static String metaclassOf(Element e) {
    var t = e.getAttributeNS(XMI_NS, "type");
    if (t.isEmpty()) for (var ns : OTHER_XMI_NS) if (t.isEmpty()) t = e.getAttributeNS(ns, "type");
    if (t.isEmpty()) t = e.getAttributeNS("http://www.w3.org/2001/XMLSchema-instance", "type");
    if (t.isEmpty()) t = e.getLocalName();
    return t.substring(t.indexOf(':') + 1);
  }

  private static String xmiId(Element e) {
    var id = e.getAttributeNS(XMI_NS, "id");
    if (id.isEmpty()) for (var ns : OTHER_XMI_NS) if (id.isEmpty()) id = e.getAttributeNS(ns, "id");
    if (id.isEmpty()) id = e.getAttribute("elementId");
    return id;
  }

  private static UUID uuid(String s) {
    if (s == null || s.length() != 36) return null;
    try {
      var u = UUID.fromString(s);
      return u.toString().equals(s.toLowerCase(Locale.ROOT)) ? u : null;
    } catch (IllegalArgumentException e) {
      return null;
    }
  }

  private void assignIds(Element e) {
    var xmi = xmiId(e);
    if (!xmi.isEmpty() && !idOf.containsKey(xmi)) {
      var id = uuid(e.getAttribute("elementId"));
      if (id == null) id = uuid(xmi);
      if (id == null) id = StableIds.v5(sourceNs, xmi);
      idOf.put(xmi, id);
    }
    for (var c : elements(e)) if (c.getNamespaceURI() == null) assignIds(c);
  }

  private UUID idOfElement(Element e) {
    var x = xmiId(e);
    var id = x.isEmpty() ? null : idOf.get(x);
    return id != null ? id : ids.get();
  }

  /** The item a reference token names: an XMI ID of the file, or an {@code href}'s fragment. */
  private UUID resolve(String token) {
    if (token.startsWith("href:")) {
      var href = token.substring(5);
      var fragment = href.substring(href.indexOf('#') + 1);
      var local = idOf.get(fragment);
      if (local != null && !href.contains("#")) return local;
      var id = uuid(fragment);
      if (id != null && (model.item(id).isPresent() || env.isResident(id))) return id;
      return null;
    }
    var id = idOf.get(token);
    if (id != null) return id;
    var u = uuid(token);
    return u != null && (model.item(u).isPresent() || env.isResident(u)) ? u : null;
  }

  // ---- elements -------------------------------------------------------------------------------

  /** The extension Architect wrote on an element, if any. */
  private static Element architect(Element e) {
    for (var c : elements(e))
      if ("Extension".equals(c.getLocalName())
          && isXmi(c.getNamespaceURI())
          && EXTENDER.equals(c.getAttribute("extender")))
        for (var i : elements(c)) if ("item".equals(i.getLocalName())) return i;
    return null;
  }

  private StereotypeId stereotypeFor(Element e, String metaclass, Element ext) {
    if (ext != null && !ext.getAttribute("stereotype").isEmpty()) {
      try {
        var s = StereotypeId.parse(ext.getAttribute("stereotype"));
        if (env.stereotype(s).isPresent()) return s;
      } catch (IllegalArgumentException ignored) {
        // Fall back to the metaclass.
      }
    }
    for (var name : mm.ancestors(metaclass)) {
      for (var ns : List.of(Sysml2Profile.NS, KermlProfile.NS)) {
        try {
          var s = new StereotypeId(ns, name);
          var st = env.stereotype(s).orElse(null);
          if (st != null && !st.isAbstract()) {
            if (!name.equals(metaclass))
              report.add(
                  new Loss(
                      "METACLASS_GENERALIZED",
                      xmiId(e),
                      metaclass,
                      "imported as " + name + ", which the profile has"));
            return s;
          }
        } catch (IllegalArgumentException ignored) {
          // Not a stereotype name.
        }
      }
    }
    return null;
  }

  /**
   * Reads {@code e} as an item owned by {@code owner}; returns it, or null when it was left out.
   */
  private Node element(
      Element e, UUID owner, String role, String visibility, Map<String, Value> flags) {
    var mc = metaclassOf(e);
    var ext = architect(e);
    var stereotype = stereotypeFor(e, mc, ext);
    if (stereotype == null) {
      report.add(
          new Loss(
              "UNSUPPORTED_METACLASS",
              xmiId(e),
              mc,
              "the profile has no stereotype for "
                  + mc
                  + "; the element and its content are not imported"));
      return null;
    }
    var n = new Node();
    n.id = idOfElement(e);
    n.xmiId = xmiId(e);
    n.owner = owner;
    n.stereotype = stereotype;
    if (nodes.containsKey(n.id)) {
      report.add(
          new Loss(
              "DUPLICATE_ID",
              n.xmiId,
              mc,
              "the element appears twice; the second is not imported"));
      return null;
    }
    nodes.put(n.id, n);
    if (visibility != null) put(n, "visibility", visibility);
    if (flags != null)
      flags.forEach(
          (k, v) -> {
            if (env.property(stereotype, k).isPresent()) n.values.put(k, v);
          });
    boolean membership = mm.isA(mc, "Membership");
    var ends = SPECIALIZATION_ENDS.get(mc);
    var attrs = e.getAttributes();
    for (int k = 0; k < attrs.getLength(); k++) {
      var a = attrs.item(k);
      if (a.getNamespaceURI() != null || a.getNodeName().startsWith("xmlns")) continue;
      var name = a.getLocalName() != null ? a.getLocalName() : a.getNodeName();
      var value = a.getNodeValue();
      switch (name) {
        case "elementId", "isImpliedIncluded", "isImplied", "aliasIds" -> {}
        case "declaredName", "memberName" -> {
          if (name.equals("declaredName") != membership) put(n, "name", value);
        }
        case "declaredShortName", "memberShortName" -> {
          if (name.equals("declaredShortName") != membership) put(n, "shortName", value);
        }
        default -> {
          var key = name;
          if (ends != null && ends.contains(name))
            key = ends.indexOf(name) == 0 ? "specific" : "general";
          attribute(n, key, value, mc);
        }
      }
    }
    // References written as child elements ({@code <type href="…"/>}).
    for (var c : elements(e)) {
      if (c.getNamespaceURI() != null) continue;
      var name = c.getLocalName();
      if (name.equals("ownedRelationship") || name.equals("ownedRelatedElement")) continue;
      var token = refToken(c);
      if (token == null) continue;
      var key =
          ends != null && ends.contains(name)
              ? (ends.indexOf(name) == 0 ? "specific" : "general")
              : name;
      if (env.property(stereotype, key).isPresent())
        n.refs.computeIfAbsent(key, x -> new ArrayList<>()).add(token);
    }
    members(e, n);
    if (ext != null) extension(n, ext);
    if (role != null && ext == null) {
      var ownerStereotype =
          owner.equals(target)
              ? model.item(target).map(Item::stereotype).orElse(null)
              : nodes.get(owner) == null ? null : nodes.get(owner).stereotype;
      if (ownerStereotype != null && role.equals(env.defaultRole(ownerStereotype, stereotype)))
        role = null;
    }
    if (ext == null) n.role = role;
    return n;
  }

  private static String refToken(Element c) {
    var href = c.getAttribute("href");
    if (!href.isEmpty()) return "href:" + href;
    var idref = c.getAttributeNS(XMI_NS, "idref");
    if (idref.isEmpty())
      for (var ns : OTHER_XMI_NS) if (idref.isEmpty()) idref = c.getAttributeNS(ns, "idref");
    return idref.isEmpty() ? null : idref;
  }

  private void put(Node n, String key, String text) {
    var p = env.property(n.stereotype, key).orElse(null);
    if (p == null) return;
    var v = scalar(p, text);
    if (v != null) n.values.put(key, v);
  }

  /** An XML attribute as the value of {@code key}, if the profile has the property. */
  private void attribute(Node n, String key, String text, String mc) {
    var p = env.property(n.stereotype, key).orElse(null);
    if (p == null || p.derived()) {
      if (mm.attribute(mc, key).isPresent()
          && !key.equals("owningRelationship")
          && !(n.stereotype.name().equals(mc) && key.equals("isComposite")))
        report.add(
            new Loss("ATTRIBUTE_NOT_IMPORTED", n.xmiId, mc, key + " has no place in the profile"));
      return;
    }
    if (p.type() instanceof ValueType.Reference) {
      for (var token : text.trim().split("\\s+"))
        if (!token.isEmpty()) n.refs.computeIfAbsent(key, x -> new ArrayList<>()).add(token);
      return;
    }
    var v = scalar(p, text);
    if (v == null)
      report.add(
          new Loss(
              "ATTRIBUTE_NOT_IMPORTED", n.xmiId, mc, key + " = " + text + " is not a valid value"));
    else n.values.put(key, v);
  }

  private static Value scalar(PropertyDescriptor p, String text) {
    return switch (p.type()) {
      case ValueType.Primitive t when t == ValueType.Primitive.BOOLEAN ->
          text.equals("true")
              ? new Value.Bool(true)
              : text.equals("false") ? new Value.Bool(false) : null;
      case ValueType.Primitive t when t == ValueType.Primitive.TEXT -> new Value.Text(text);
      case ValueType.Enumeration en ->
          en.literals().contains(text) ? new Value.Literal(text) : null;
      default -> null;
    };
  }

  private void extension(Node n, Element ext) {
    if (ext.hasAttribute("ownerRole")) n.role = ext.getAttribute("ownerRole");
    try {
      if (ext.hasAttribute("properties")
          && StrictJson.parse(ext.getAttribute("properties").getBytes(StandardCharsets.UTF_8))
              instanceof JsonObject o)
        for (var e : o.members().entrySet()) {
          var p = env.property(n.stereotype, e.getKey()).orElse(null);
          if (p == null) {
            report.add(
                new Loss(
                    "EXTENSION_NOT_IMPORTED",
                    n.xmiId,
                    n.stereotype.name(),
                    e.getKey() + " is not a property of " + n.stereotype));
            continue;
          }
          n.values.put(e.getKey(), ValueCodec.decode(p, e.getValue(), e.getKey()));
        }
      if (ext.hasAttribute("extensions"))
        n.extensions =
            ValueCodec.extensions(
                StrictJson.parse(ext.getAttribute("extensions").getBytes(StandardCharsets.UTF_8)));
    } catch (JsonSyntaxException | ValueFormatException e) {
      report.add(
          new Loss(
              "EXTENSION_NOT_IMPORTED",
              n.xmiId,
              n.stereotype.name(),
              "Architect's extension is not readable: " + e.getMessage()));
    }
  }

  // ---- owned relationships ----------------------------------------------------------------------

  private boolean isA(StereotypeId s, String kermlName) {
    return s != null && env.isA(s, kerml(kermlName));
  }

  /**
   * The owned relationships of {@code e}, into {@code n} (null: the target, for a root namespace).
   */
  private void members(Element e, Node n) {
    var ownerId = n == null ? target : n.id;
    var ownerStereotype =
        n == null ? model.item(target).map(Item::stereotype).orElse(null) : n.stereotype;
    for (var r : children(e, "ownedRelationship")) {
      var mc = metaclassOf(r);
      var related = children(r, "ownedRelatedElement");
      var rext = architect(r);
      var folded = foldedByMetaclass(mc).orElse(null);
      if (folded != null
          && rext == null
          && n != null
          && env.property(n.stereotype, folded.key()).isPresent()) {
        var t = r.getAttribute(folded.target());
        var tokens = new ArrayList<String>();
        if (!t.isEmpty()) tokens.addAll(List.of(t.trim().split("\\s+")));
        for (var c : children(r, folded.target())) {
          var token = refToken(c);
          if (token != null) tokens.add(token);
        }
        if (tokens.isEmpty() && !related.isEmpty() && folded.key().equals("references"))
          // A reference to an owned chain: not one Architect folds.
          report.add(
              new Loss(
                  "RELATIONSHIP_NOT_IMPORTED",
                  xmiId(r),
                  mc,
                  "a reference to an owned feature chain"));
        n.refs.computeIfAbsent(folded.key(), x -> new ArrayList<>()).addAll(tokens);
        continue;
      }
      if (mm.isA(mc, "OwningMembership") && rext == null) {
        if (ownedMember(r, mc, related, n, ownerId, ownerStereotype)) continue;
      }
      if (mc.equals("ElementFilterMembership")) {
        filter(r, ownerId);
        continue;
      }
      if (mm.isA(mc, "OwningMembership")) {
        var visibility = r.getAttribute("visibility");
        for (var c : related)
          element(
              c,
              ownerId,
              roleOf(mc, r.getAttribute("kind"), ownerStereotype),
              visibility.isEmpty() ? null : visibility,
              flags(mc, c, ownerStereotype));
        continue;
      }
      // Imports, aliases, specializations and the other relationships the profile keeps as items.
      element(r, ownerId, null, null, null);
    }
  }

  /** Flags the membership implies on its member feature. */
  private Map<String, Value> flags(String mc, Element member, StereotypeId owner) {
    var out = new HashMap<String, Value>();
    if (mc.equals("ReturnParameterMembership")) out.put("isReturn", new Value.Bool(true));
    var memberMc = metaclassOf(member);
    if (mc.equals("OwningMembership")
        && mm.isA(memberMc, "Feature")
        && !mm.isA(memberMc, "MetadataFeature")
        && !mm.isA(memberMc, "Multiplicity")
        && isA(owner, "Type")) out.put("isNonFeatureMember", new Value.Bool(true));
    return out;
  }

  private String roleOf(String mc, String kind, StereotypeId owner) {
    for (var rm : ROLES)
      if (rm.metaclass().equals(mc) && (rm.kind() == null || rm.kind().equals(kind))) {
        if (mc.equals("VariantMembership"))
          return owner != null
                  && env.isA(owner, new StereotypeId(Sysml2Profile.NS, "EnumerationDefinition"))
              ? "enumeratedValues"
              : "variants";
        if (mc.equals("ParameterMembership")) return null;
        return rm.role();
      }
    return null;
  }

  /**
   * Owning memberships Architect folds: values, results, multiplicities and connector ends. True if
   * {@code r} was one of them.
   */
  private boolean ownedMember(
      Element r, String mc, List<Element> related, Node n, UUID ownerId, StereotypeId owner) {
    if (n == null || related.size() != 1) return false;
    var c = related.getFirst();
    var cmc = metaclassOf(c);
    switch (mc) {
      case "FeatureValue" -> {
        if (!isA(owner, "Feature")) return false;
        var text = expression(c);
        if (text == null) return true;
        n.values.put("value", new Value.Text(text));
        if (r.getAttribute("isDefault").equals("true"))
          n.values.put("isDefault", new Value.Bool(true));
        if (r.getAttribute("isInitial").equals("true"))
          n.values.put("isInitial", new Value.Bool(true));
        return true;
      }
      case "ResultExpressionMembership" -> {
        if (env.property(owner, "result").isEmpty()) return false;
        var text = expression(c);
        if (text != null) n.values.put("result", new Value.Text(text));
        return true;
      }
      case "EndFeatureMembership" -> {
        // Architect writes end features that are items with its extension: those stay items.
        if (!isA(owner, "Connector")
            || env.property(owner, "ends").isEmpty()
            || architect(c) != null) return false;
        end(n, c);
        return true;
      }
      case "OwningMembership" -> {
        if (cmc.equals("MultiplicityRange")
            && isA(owner, "Type")
            && c.getAttribute("declaredName").isEmpty()
            && architect(c) == null) {
          var b = bounds(c);
          if (b != null && env.property(owner, "multiplicity").isPresent())
            n.values.put("multiplicity", new Value.Text(b));
          return true;
        }
        return false;
      }
      default -> {
        return false;
      }
    }
  }

  /** The text of an expression element, if it is a literal; else null, reported. */
  private String expression(Element e) {
    var lit = Literals.of(metaclassOf(e), e.hasAttribute("value") ? e.getAttribute("value") : null);
    if (lit.isPresent()) return lit.get().text();
    report.add(
        new Loss(
            "EXPRESSION_NOT_IMPORTED",
            xmiId(e),
            metaclassOf(e),
            "only literal expressions are read from XMI; the value is left out"));
    return null;
  }

  /** A multiplicity range's bounds as text, or null (reported). */
  private String bounds(Element range) {
    var texts = new ArrayList<String>();
    for (var m : children(range, "ownedRelationship"))
      for (var b : children(m, "ownedRelatedElement")) {
        var t = expression(b);
        if (t == null) return null;
        texts.add(t);
      }
    if (texts.isEmpty() || texts.size() > 2) {
      report.add(
          new Loss(
              "MULTIPLICITY_NOT_IMPORTED",
              xmiId(range),
              "MultiplicityRange",
              "a multiplicity without one or two literal bounds"));
      return null;
    }
    return String.join("..", texts);
  }

  private void end(Node n, Element end) {
    var fields = new TreeMap<String, Value>();
    if (!end.getAttribute("declaredName").isEmpty())
      fields.put("name", new Value.Text(end.getAttribute("declaredName")));
    var chain = new ArrayList<String>();
    for (var r : children(end, "ownedRelationship")) {
      var mc = metaclassOf(r);
      if (mc.equals("ReferenceSubsetting")) {
        var owned = children(r, "ownedRelatedElement");
        if (!owned.isEmpty()) {
          for (var fc : children(owned.getFirst(), "ownedRelationship"))
            if (metaclassOf(fc).equals("FeatureChaining")) chain.add(token(fc, "chainingFeature"));
        } else chain.add(token(r, "referencedFeature"));
      } else if (mc.equals("OwningMembership")) {
        for (var range : children(r, "ownedRelatedElement"))
          if (metaclassOf(range).equals("MultiplicityRange")) {
            var b = bounds(range);
            if (b != null) fields.put("multiplicity", new Value.Text(b));
          }
      }
    }
    chain.removeIf(Objects::isNull);
    if (chain.isEmpty()) {
      report.add(
          new Loss(
              "END_NOT_IMPORTED",
              xmiId(end),
              "Feature",
              "a connector end that references no feature"));
      return;
    }
    // Resolved with the other references: tokens kept in the ends' order.
    var pending = new ArrayList<UUID>();
    for (var t : chain) {
      var id = resolve(t);
      if (id == null) {
        report.add(
            new Loss(
                "UNRESOLVED_REFERENCE", xmiId(end), "Feature", "a connector end refers to " + t));
        return;
      }
      pending.add(id);
    }
    fields.put(
        "chain", new Value.Many(pending.stream().map(id -> (Value) new Value.Ref(id)).toList()));
    var list = new ArrayList<Value>();
    if (n.values.get("ends") instanceof Value.Many m) list.addAll(m.values());
    list.add(new Value.Struct(idOfElement(end), fields));
    n.values.put("ends", new Value.Many(list));
  }

  private static String token(Element r, String attribute) {
    var v = r.getAttribute(attribute).trim();
    if (!v.isEmpty()) return v.split("\\s+")[0];
    for (var c : children(r, attribute)) return refToken(c);
    return null;
  }

  private void filter(Element r, UUID ownerId) {
    var stereotype = kerml("ElementFilter");
    if (env.stereotype(stereotype).isEmpty()) return;
    var n = new Node();
    n.id = idOfElement(r);
    n.xmiId = xmiId(r);
    n.owner = ownerId;
    n.stereotype = stereotype;
    if (nodes.putIfAbsent(n.id, n) != null) return;
    if (!r.getAttribute("visibility").isEmpty()) put(n, "visibility", r.getAttribute("visibility"));
    for (var c : children(r, "ownedRelatedElement")) {
      var text = expression(c);
      if (text != null) n.values.put("condition", new Value.Text(text));
    }
    var ext = architect(r);
    if (ext != null) extension(n, ext);
  }

  // ---- order ----------------------------------------------------------------------------------

  /** Existing items keep their order key under the same owner; new ones follow, in file order. */
  private Map<UUID, OrderKey> orderKeys() {
    var out = new HashMap<UUID, OrderKey>();
    var last = new HashMap<UUID, OrderKey>();
    for (var n : nodes.values()) {
      var old = model.item(n.id).orElse(null);
      if (old != null && Objects.equals(old.ownerId(), n.owner) && old.order() != null) {
        out.put(n.id, old.order());
        continue;
      }
      var prev =
          last.computeIfAbsent(
              n.owner,
              o -> {
                OrderKey max = null;
                for (var c : model.children(o))
                  if (c.order() != null && (max == null || c.order().compareTo(max) > 0))
                    max = c.order();
                return max;
              });
      var key = OrderKey.between(prev, null);
      last.put(n.owner, key);
      out.put(n.id, key);
    }
    return out;
  }
}
