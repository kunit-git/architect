package dev.architect.interchange.sysml;

import static dev.architect.interchange.sysml.SysmlXmi.*;

import dev.architect.interchange.Export;
import dev.architect.interchange.Loss;
import dev.architect.interchange.XmlNode;
import dev.architect.model.generic.Item;
import dev.architect.model.generic.StereotypeId;
import dev.architect.model.generic.Value;
import dev.architect.model.json.JsonValue;
import dev.architect.model.json.JsonValue.JsonObject;
import dev.architect.model.json.StrictJson;
import dev.architect.profile.kerml.KermlTextNotation;
import dev.architect.profiles.ProfileEnvironment;
import dev.architect.profiles.ValueCodec;
import dev.architect.profiles.model.Snapshot;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Writes a model as XMI of the SysML 2.0 (or KerML 1.0) abstract syntax (ADR 0018, phase 7).
 *
 * <p>Each item is an element of its metaclass under its own ID ({@code xmi:id} and {@code
 * elementId}). What Architect folds is written out: ownership as the membership its role implies,
 * reference properties as the relationships they stand for, literal values, multiplicities and
 * results as literal expressions, and connector ends as end features. These synthesized elements
 * take IDs derived from their element. References into the standard libraries are {@code href}s to
 * the published archives.
 *
 * <p>Every item also carries an {@code xmi:Extension} of extender {@code Architect} with its
 * stereotype, stored containment role, and the values XMI does not express (other expressions,
 * SysML shorthands kept as properties), so an Architect export reads back exactly. The report lists
 * those values by stereotype and property: other tools do not see them.
 */
final class XmiWriter {
  private final Snapshot model;
  private final ProfileEnvironment env;
  private final String prefix;
  private final Metamodel mm = Metamodel.INSTANCE;
  private final Map<String, XmlNode.Reference> hrefs = new HashMap<>();

  /** Values written only in the extension: stereotype and key → count. */
  private final SortedMap<String, Integer> extensionOnly = new TreeMap<>();

  private final SortedSet<String> dangling = new TreeSet<>();

  XmiWriter(Snapshot model, boolean sysml) {
    this.model = model;
    this.env = model.environment();
    this.prefix = sysml ? "sysml" : "kerml";
  }

  Export write() {
    var root = new XmlNode("xmi:XMI").attr("xmlns:xmi", XMI_NS);
    root.attr("xmlns:" + prefix, prefix.equals("sysml") ? SYSML_NS : KERML_NS);
    var id = model.modelId().toString();
    var ns = root.add(prefix + ":Namespace").attr("xmi:id", id).attr("elementId", id);
    var rootItem = model.item(model.modelId()).orElseThrow();
    for (var c : KermlTextNotation.members(model, model.modelId())) ns.add(owned(rootItem, c));
    root.externalReferences(hrefs);
    var replaced = new boolean[1];
    var text = root.document(replaced);
    var report = new ArrayList<Loss>();
    extensionOnly.forEach(
        (k, n) -> {
          var sk = k.split("\n");
          report.add(
              new Loss(
                  "EXTENSION_ONLY",
                  null,
                  sk[0],
                  sk[1]
                      + " of "
                      + n
                      + " element(s) is written only in Architect's XMI extension; other tools do"
                      + " not see it"));
        });
    for (var d : dangling)
      report.add(new Loss("DANGLING_REFERENCE", d, null, "a reference to a missing element"));
    if (replaced[0])
      report.add(
          new Loss(
              "CHARACTER_REPLACED",
              null,
              null,
              "characters XML 1.0 cannot represent were written as U+FFFD"));
    return new Export(text.getBytes(StandardCharsets.UTF_8), false, report);
  }

  // ---- ownership ------------------------------------------------------------------------------

  private boolean isA(Item i, String kermlName) {
    return env.isA(i.stereotype(), kerml(kermlName));
  }

  /** True for relationships a namespace owns directly, not through a membership. */
  private boolean ownedDirectly(Item c) {
    return isA(c, "Relationship")
        && !isA(c, "Feature")
        && !isA(c, "Classifier")
        && !isA(c, "Dependency");
  }

  /** {@code c} as an owned relationship of {@code owner}'s element. */
  private XmlNode owned(Item owner, Item c) {
    if (ownedDirectly(c)) return element(c, "ownedRelationship");
    if (isA(c, "ElementFilter")) return filter(c);
    var role =
        c.ownerRole() != null ? c.ownerRole() : env.defaultRole(owner.stereotype(), c.stereotype());
    String metaclass = null, kind = null;
    var rm = role == null ? null : roleMembership(role).orElse(null);
    if (rm != null) {
      metaclass = rm.metaclass();
      kind = rm.kind();
    } else if (isA(c, "Feature")
        && isA(owner, "Type")
        && !isA(c, "MetadataFeature")
        && !isA(c, "MultiplicityRange")
        && !bool(c, "isNonFeatureMember")) {
      if (bool(c, "isReturn")) metaclass = "ReturnParameterMembership";
      else if (bool(c, "isEnd")) metaclass = "EndFeatureMembership";
      else if (c.values().containsKey("direction")
          && (isA(owner, "Behavior") || isA(owner, "Step"))) metaclass = "ParameterMembership";
      else metaclass = "FeatureMembership";
    } else metaclass = "OwningMembership";
    var m = relationship("ownedRelationship", metaclass, synthesized(c.id(), "membership"));
    if (kind != null) m.attr("kind", kind);
    if (c.values().get("visibility") instanceof Value.Literal v) m.attr("visibility", v.name());
    m.add(element(c, "ownedRelatedElement"));
    return m;
  }

  private XmlNode relationship(String tag, String metaclass, UUID id) {
    return new XmlNode(tag)
        .attr("xmi:type", prefix + ":" + metaclass)
        .attr("xmi:id", id.toString())
        .attr("elementId", id.toString());
  }

  private static boolean bool(Item i, String key) {
    return i.values().get(key) instanceof Value.Bool b && b.value();
  }

  // ---- elements -------------------------------------------------------------------------------

  private XmlNode element(Item i, String tag) {
    var mc = metaclass(env, i.stereotype());
    if (mc == null) mc = "Element";
    var node =
        new XmlNode(tag)
            .attr("xmi:type", prefix + ":" + mc)
            .attr("xmi:id", i.id().toString())
            .attr("elementId", i.id().toString());
    var values = new TreeMap<>(i.values());
    var ext = new TreeMap<String, Value>();
    var children = new ArrayList<XmlNode>();
    boolean membership = mm.isA(mc, "Membership");

    // Names: a membership (alias) names its member.
    take(values, "shortName")
        .ifPresent(v -> node.attr(membership ? "memberShortName" : "declaredShortName", text(v)));
    take(values, "name")
        .ifPresent(v -> node.attr(membership ? "memberName" : "declaredName", text(v)));
    // Visibility belongs to the membership, except where the element is the relationship.
    var visibility = take(values, "visibility");
    if (visibility.isPresent() && mm.attribute(mc, "visibility").isPresent())
      node.attr("visibility", ((Value.Literal) visibility.get()).name());
    // Expressed by the membership that owns the element.
    for (var k : List.of("isReturn", "isNonFeatureMember")) values.remove(k);

    var ends = SPECIALIZATION_ENDS.get(mc);
    for (var e : new ArrayList<>(values.entrySet())) {
      var key = e.getKey();
      var v = e.getValue();
      if (ends != null && (key.equals("specific") || key.equals("general"))) {
        node.attr(ends.get(key.equals("specific") ? 0 : 1), refs(v));
        values.remove(key);
        continue;
      }
      var folded = folded(key).orElse(null);
      if (folded != null && (v instanceof Value.Ref || v instanceof Value.Many)) {
        int n = 0;
        for (var target : targets(v)) {
          var to = ref(target);
          if (to == null) continue;
          var r =
              relationship(
                  "ownedRelationship", folded.metaclass(), synthesized(i.id(), key + "#" + n++));
          if (folded.self() != null) r.attr(folded.self(), i.id().toString());
          r.attr(folded.target(), to);
          children.add(r);
        }
        values.remove(key);
        continue;
      }
      switch (key) {
        case "multiplicity" -> {
          var b = Literals.bounds(text(v)).orElse(null);
          if (b != null && isA(i, "Type")) {
            var m =
                relationship(
                    "ownedRelationship", "OwningMembership", synthesized(i.id(), "multiplicity"));
            var range = m.add("ownedRelatedElement");
            var rid = synthesized(i.id(), "multiplicity/range");
            range
                .attr("xmi:type", prefix + ":MultiplicityRange")
                .attr("xmi:id", rid.toString())
                .attr("elementId", rid.toString());
            bounds(range, rid, b);
            children.add(m);
            values.remove(key);
          }
          continue;
        }
        case "range" -> {
          var b = Literals.bounds(text(v)).orElse(null);
          if (b != null && mc.equals("MultiplicityRange")) {
            bounds(node, i.id(), b);
            values.remove(key);
          }
          continue;
        }
        case "value" -> {
          var lit = Literals.parse(text(v)).orElse(null);
          if (lit != null && isA(i, "Feature")) {
            var fv =
                relationship("ownedRelationship", "FeatureValue", synthesized(i.id(), "value"));
            if (bool(i, "isDefault")) fv.attr("isDefault", "true");
            if (bool(i, "isInitial")) fv.attr("isInitial", "true");
            literal(fv.add("ownedRelatedElement"), synthesized(i.id(), "value/expression"), lit);
            children.add(fv);
            values.remove(key);
            values.remove("isDefault");
            values.remove("isInitial");
          }
          continue;
        }
        case "result" -> {
          var lit = Literals.parse(text(v)).orElse(null);
          if (lit != null) {
            var rm =
                relationship(
                    "ownedRelationship",
                    "ResultExpressionMembership",
                    synthesized(i.id(), "result"));
            literal(rm.add("ownedRelatedElement"), synthesized(i.id(), "result/expression"), lit);
            children.add(rm);
            values.remove(key);
          }
          continue;
        }
        case "ends" -> {
          if (v instanceof Value.Many m && isA(i, "Connector") && ends(i, m, children))
            values.remove(key);
          continue;
        }
        default -> {}
      }
      var attribute = mm.attribute(mc, key).orElse(null);
      if (attribute != null && !attribute.name().equals("ownedRelationship")) {
        var written = attribute(attribute, v);
        if (written != null) {
          node.attr(key, written);
          values.remove(key);
        }
      }
    }
    ext.putAll(values);

    for (var c : KermlTextNotation.members(model, i.id())) children.add(owned(i, c));
    children.forEach(node::add);
    extension(node, i, ext);
    return node;
  }

  /** The attribute text of {@code v}, or null if the attribute cannot hold it. */
  private String attribute(Metamodel.Attribute a, Value v) {
    return switch (a.type()) {
      case "Boolean" -> v instanceof Value.Bool b ? Boolean.toString(b.value()) : null;
      case "String" -> v instanceof Value.Text t ? t.value() : null;
      case "Integer" -> v instanceof Value.Int n ? n.value().toString() : null;
      case "Real" -> v instanceof Value.Decimal d ? d.value().toString() : null;
      default -> {
        if (mm.isEnum(a.type()))
          yield v instanceof Value.Literal l && mm.literals(a.type()).contains(l.name())
              ? l.name()
              : null;
        if (mm.metaclass(a.type()).isPresent()
            && (v instanceof Value.Ref
                || (a.many()
                    && v instanceof Value.Many m
                    && m.values().stream().allMatch(x -> x instanceof Value.Ref)))) {
          var r = refs(v);
          yield r.isEmpty() ? null : r;
        }
        yield null;
      }
    };
  }

  private void bounds(XmlNode range, UUID id, Literals.Bounds b) {
    if (b.lower() != null) {
      var lm = relationship("ownedRelationship", "OwningMembership", synthesized(id, "lower"));
      literal(lm.add("ownedRelatedElement"), synthesized(id, "lower/expression"), b.lower());
      range.add(lm);
    }
    var um = relationship("ownedRelationship", "OwningMembership", synthesized(id, "upper"));
    literal(um.add("ownedRelatedElement"), synthesized(id, "upper/expression"), b.upper());
    range.add(um);
  }

  private void literal(XmlNode node, UUID id, Literals.Literal lit) {
    node.attr("xmi:type", prefix + ":" + lit.metaclass())
        .attr("xmi:id", id.toString())
        .attr("elementId", id.toString());
    if (lit.value() != null) node.attr("value", lit.value());
  }

  /**
   * A connector's ends as end features, each referencing the feature it connects; false (the ends
   * stay in the extension) when one cannot be written.
   */
  private boolean ends(Item connector, Value.Many ends, List<XmlNode> children) {
    var out = new ArrayList<XmlNode>();
    for (var v : ends.values()) {
      if (!(v instanceof Value.Struct s) || s.memberId() == null) return false;
      if (!(s.fields().get("chain") instanceof Value.Many chain) || chain.values().isEmpty())
        return false;
      String multiplicity =
          s.fields().get("multiplicity") instanceof Value.Text t ? t.value() : null;
      var bounds = multiplicity == null ? null : Literals.bounds(multiplicity).orElse(null);
      if (multiplicity != null && bounds == null) return false;
      var m =
          relationship(
              "ownedRelationship", "EndFeatureMembership", synthesized(s.memberId(), "membership"));
      var end = m.add("ownedRelatedElement");
      end.attr("xmi:type", prefix + ":Feature")
          .attr("xmi:id", s.memberId().toString())
          .attr("elementId", s.memberId().toString());
      if (s.fields().get("name") instanceof Value.Text t) end.attr("declaredName", t.value());
      end.attr("isEnd", "true");
      var rs =
          relationship(
              "ownedRelationship", "ReferenceSubsetting", synthesized(s.memberId(), "references"));
      end.add(rs);
      if (chain.values().size() == 1) rs.attr("referencedFeature", refs(chain.values().getFirst()));
      else {
        // A chain: an owned feature chaining the features in turn.
        var cid = synthesized(s.memberId(), "chain");
        rs.attr("referencedFeature", cid.toString());
        var f = rs.add("ownedRelatedElement");
        f.attr("xmi:type", prefix + ":Feature")
            .attr("xmi:id", cid.toString())
            .attr("elementId", cid.toString());
        int n = 0;
        for (var link : chain.values()) {
          var fc =
              relationship(
                  "ownedRelationship", "FeatureChaining", synthesized(cid, "chaining#" + n++));
          fc.attr("chainingFeature", refs(link));
          f.add(fc);
        }
      }
      if (bounds != null) {
        var mm2 =
            relationship(
                "ownedRelationship", "OwningMembership", synthesized(s.memberId(), "multiplicity"));
        var range = mm2.add("ownedRelatedElement");
        var rid = synthesized(s.memberId(), "multiplicity/range");
        range
            .attr("xmi:type", prefix + ":MultiplicityRange")
            .attr("xmi:id", rid.toString())
            .attr("elementId", rid.toString());
        bounds(range, rid, bounds);
        end.add(mm2);
      }
      out.add(m);
    }
    children.addAll(out);
    return true;
  }

  /** An element filter: the membership holding its condition. */
  private XmlNode filter(Item c) {
    var m = relationship("ownedRelationship", "ElementFilterMembership", c.id());
    var values = new TreeMap<>(c.values());
    if (values.get("visibility") instanceof Value.Literal v) {
      m.attr("visibility", v.name());
      values.remove("visibility");
    }
    var lit =
        values.get("condition") instanceof Value.Text t
            ? Literals.parse(t.value()).orElse(null)
            : null;
    if (lit != null && lit.metaclass().equals("LiteralBoolean")) {
      literal(m.add("ownedRelatedElement"), synthesized(c.id(), "condition"), lit);
      values.remove("condition");
    }
    extension(m, c, values);
    return m;
  }

  // ---- the extension --------------------------------------------------------------------------

  private void extension(XmlNode node, Item i, SortedMap<String, Value> unexpressed) {
    var e = node.add("xmi:Extension").attr("extender", EXTENDER);
    var item = e.add("item").attr("stereotype", i.stereotype().toString());
    if (i.ownerRole() != null) item.attr("ownerRole", i.ownerRole());
    if (!unexpressed.isEmpty()) {
      var props = new LinkedHashMap<String, JsonValue>();
      for (var u : unexpressed.entrySet()) {
        var p = env.property(i.stereotype(), u.getKey()).orElse(null);
        if (p == null) continue;
        props.put(u.getKey(), ValueCodec.encode(p, u.getValue()));
        extensionOnly.merge(stereotypeName(i.stereotype()) + "\n" + u.getKey(), 1, Integer::sum);
        // References in the extension are still references: those into libraries need no href.
      }
      item.attr("properties", json(new JsonObject(props)));
    }
    if (!i.extensions().isEmpty())
      item.attr("extensions", json(new JsonObject(i.extensions().values())));
  }

  private static String stereotypeName(StereotypeId id) {
    return id.name();
  }

  private static String json(JsonValue v) {
    var s = new String(StrictJson.write(v), StandardCharsets.UTF_8);
    return s.strip();
  }

  // ---- values and references ------------------------------------------------------------------

  private static Optional<Value> take(Map<String, Value> values, String key) {
    return Optional.ofNullable(values.remove(key));
  }

  private static String text(Value v) {
    return v instanceof Value.Text t ? t.value() : String.valueOf(v);
  }

  private static List<UUID> targets(Value v) {
    var out = new ArrayList<UUID>();
    if (v instanceof Value.Ref r) out.add(r.target());
    else if (v instanceof Value.Many m)
      for (var x : m.values()) if (x instanceof Value.Ref r) out.add(r.target());
    return out;
  }

  private String refs(Value v) {
    var out = new ArrayList<String>();
    for (var t : targets(v)) {
      var r = ref(t);
      if (r != null) out.add(r);
    }
    return String.join(" ", out);
  }

  /** The XMI ID a reference to {@code target} is written with; an {@code href} for a library's. */
  private String ref(UUID target) {
    var id = target.toString();
    if (model.itemMap().containsKey(target)) return id;
    var resident = env.residentItem(target).orElse(null);
    if (resident == null) {
      dangling.add(id);
      return null;
    }
    if (!hrefs.containsKey(id)) {
      var resource =
          env.libraryOf(target)
              .flatMap(SysmlXmi::published)
              .map(Published::resource)
              .orElse("library");
      var mc = metaclass(env, resident.stereotype());
      hrefs.put(
          id,
          new XmlNode.Reference(resource + "#" + id, prefix + ":" + (mc == null ? "Element" : mc)));
    }
    return id;
  }
}
