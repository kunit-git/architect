package dev.architect.profiles;

import static dev.architect.profiles.Fixtures.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.generic.Item;
import dev.architect.model.generic.Value;
import dev.architect.model.generic.Value.*;
import dev.architect.model.generic.ValuePath;
import dev.architect.profiles.Connections.End;
import dev.architect.profiles.Connections.Projection;
import java.util.*;
import org.junit.jupiter.api.Test;

/**
 * Connections (PM0-03, now on the milestone 1 contracts): items with named roles. An owner-bound
 * role (ADR 0009) is derived, never stored; two ends project to an edge and more to a hub whose
 * spokes keep their role and end identity; retargeting the source is a change of owner only.
 */
class ConnectionsTest {
  static final String UML = "com.example.umlsketch";

  /** A UML-like sketch: an association whose end 0 is its owner, and an association class. */
  static ProfileEnvironment umlSketch() {
    var loaded =
        compile(
            new Pkg(UML)
                .root("Package")
                .file(
                    "stereotypes/named.json",
                    "{'id': 'NamedElement', 'label': 'Named element', 'abstract': true, 'properties': [{'key': 'name', 'label': 'Name', 'type': 'text'}]}")
                .file(
                    "stereotypes/classifier.json",
                    "{'id': 'Classifier', 'label': 'Classifier', 'abstract': true, 'specializes': ['NamedElement']}")
                .file(
                    "stereotypes/class.json",
                    "{'id': 'Class', 'label': 'Class', 'specializes': ['Classifier']}")
                .file(
                    "stereotypes/package.json",
                    "{'id': 'Package', 'label': 'Package', 'specializes': ['NamedElement'], 'contains': [{'role': 'packagedElement', 'targets': ['Classifier']}]}")
                .file(
                    "stereotypes/association.json",
                    "{'id': 'Association', 'label': 'Association', 'specializes': ['Classifier'], 'properties': [{'key': 'memberEnd', 'label': 'Ends', 'multiplicity': '2..*', 'type': {'structure': 'AssociationEnd', 'identified': true, 'fields': ["
                        + "{'key': 'name', 'label': 'Name', 'type': 'text'},"
                        + "{'key': 'type', 'label': 'Type', 'type': {'reference': ['Classifier'], 'onDelete': 'cascade'}},"
                        + "{'key': 'aggregation', 'label': 'Aggregation', 'multiplicity': '1', 'type': {'enum': ['none', 'shared', 'composite']}, 'default': 'none'},"
                        + "{'key': 'navigable', 'label': 'Navigable', 'multiplicity': '1', 'type': 'boolean', 'default': false}]}}],"
                        + " 'roles': [{'id': 'memberEnd', 'ends': 'memberEnd', 'endpoint': 'type', 'ownerFirst': true, 'min': 2}]}")
                .file(
                    "stereotypes/association-class.json",
                    "{'id': 'AssociationClass', 'label': 'Association class', 'specializes': ['Association', 'Class']}")
                .build());
    assertEquals(List.of(), loaded.problems());
    return loaded.environment();
  }

  private final ProfileEnvironment env = umlSketch();
  private final Model m = new Model(env);
  private final Item pkg = m.add(UML + ":Package", null, Map.of("name", text("Shop")));
  private final Item order = m.add(UML + ":Class", pkg, Map.of("name", text("Order")));
  private final Item line = m.add(UML + ":Class", pkg, Map.of("name", text("Line")));
  private final Item product = m.add(UML + ":Class", pkg, Map.of("name", text("Product")));

  private Struct end(Item type, String name) {
    var fields =
        new TreeMap<String, Value>(
            Map.of(
                "name", text(name), "aggregation", literal("none"), "navigable", new Bool(true)));
    if (type != null) fields.put("type", ref(type));
    return m.member(fields);
  }

  @Test
  void aBinaryAssociationDerivesEndZeroFromItsOwnerAndProjectsToOneEdge() {
    var end0 = end(null, "order");
    var end1 = end(line, "lines");
    var association = m.add(UML + ":Association", order, Map.of("memberEnd", many(end0, end1)));
    assertEquals(List.of(), m.check(association));
    var edge = assertInstanceOf(Projection.Edge.class, Connections.project(env, association));
    assertEquals(new End("memberEnd", end0.memberId(), order.id(), true), edge.source());
    assertEquals(new End("memberEnd", end1.memberId(), line.id(), false), edge.target());

    var redundant = Values.set(association, ValuePath.parse("memberEnd[0].type"), ref(order));
    assertEquals(List.of("OWNER_DERIVED_STORED memberEnd[0].type"), findings(m.check(redundant)));

    var moved = Connections.retargetSource(association, product.id());
    assertEquals(association.values(), moved.values(), "retargeting touches no property");
    assertEquals(product.id(), Connections.ends(env, moved).getFirst().target());
    m.put(Connections.retargetSource(association, pkg.id()));
    assertEquals(
        List.of("ROLE_TARGET roles/memberEnd"),
        findings(m.check(m.items.get(association.id()))),
        "a package is not a classifier");
  }

  @Test
  void aTernaryAssociationProjectsToAHubWhoseSpokesKeepTheirEndIdentities() {
    var ends = List.of(end(null, "order"), end(line, "line"), end(product, "product"));
    var association =
        m.add(
            UML + ":Association",
            order,
            Map.of("name", text("Pricing"), "memberEnd", new Many(new ArrayList<>(ends))));
    assertEquals(List.of(), m.check(association));
    var hub = assertInstanceOf(Projection.Hub.class, Connections.project(env, association));
    assertEquals(
        List.of(order.id(), line.id(), product.id()),
        hub.spokes().stream().map(End::target).toList());
    assertEquals(
        ends.stream().map(Struct::memberId).toList(),
        hub.spokes().stream().map(End::memberId).toList());

    var reordered =
        new Forms(env, m.lookup()).move(association, ValuePath.parse("memberEnd[2]"), 1).item();
    var spokes =
        assertInstanceOf(Projection.Hub.class, Connections.project(env, reordered)).spokes();
    assertEquals(ends.get(2).memberId(), spokes.get(1).memberId());

    var remaining =
        assertInstanceOf(
                Values.Removal.Updated.class,
                Values.removeReferencesTo(env, association, product.id()))
            .item();
    assertInstanceOf(Projection.Edge.class, Connections.project(env, remaining));
    var tooFew = Values.set(remaining, ValuePath.parse("memberEnd[1]"), null);
    assertEquals(
        List.of("MULTIPLICITY memberEnd", "ROLE_ENDS roles/memberEnd"), findings(m.check(tooFew)));
  }

  @Test
  void anAssociationClassInheritsBothItsParentsWithoutAmbiguity() {
    var ac = sid(UML + ":AssociationClass");
    assertEquals(
        List.of("name", "memberEnd"),
        env.properties(ac).stream().map(PropertyDescriptor::key).toList());
    assertEquals(
        List.of(
            ac,
            sid(UML + ":Association"),
            sid(UML + ":Class"),
            sid(UML + ":Classifier"),
            sid(UML + ":NamedElement")),
        env.linearization(ac));
    assertEquals(1, env.roles(ac).size());
  }

  @Test
  void aClientSupplierConnectionBindsOneRoleToTheOwnerAndOneToAProperty() {
    var s = new Model(services());
    var landscape = s.add("Landscape", null, Map.of("name", text("L")));
    var team = s.add("Team", landscape, Map.of("name", text("T")));
    var a =
        s.add(
            "Service",
            team,
            Map.of("name", text("A"), "tier", literal("core"), "onCall", ref(team)));
    var b =
        s.add(
            "ExternalService",
            team,
            Map.of(
                "name",
                text("B"),
                "tier",
                literal("edge"),
                "vendor",
                text("V"),
                "onCall",
                ref(team)));
    var topic = s.add("Topic", landscape, Map.of("name", text("T")));
    var uses = s.add("DependsOn", a, Map.of("supplier", ref(b), "critical", new Bool(false)));
    assertEquals(List.of(), s.check(uses));
    var edge = assertInstanceOf(Projection.Edge.class, Connections.project(s.env, uses));
    assertEquals("client", edge.source().role());
    assertEquals(b.id(), edge.target().target());
    assertEquals(
        List.of("REFERENCE_TARGET supplier"), findings(s.check(uses.with("supplier", ref(topic)))));
    s.put(uses.withOwner(topic.id(), null));
    assertEquals(List.of("ROLE_TARGET roles/client"), findings(s.check(s.items.get(uses.id()))));
  }
}
