package dev.architect.profile.uml;

import static dev.architect.profile.uml.UmlModels.member;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.OrderKey;
import dev.architect.model.generic.Value;
import dev.architect.model.generic.Value.*;
import dev.architect.profiles.model.Snapshot;
import dev.architect.testkit.Ids;
import java.util.*;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.Test;

/**
 * Milestone 4c evidence for UML clauses 10–11: signals and receptions, active classes and nested
 * classifiers, parts as properties, conjugated ports and connectors with UML ends (UB-S2), n-ary
 * associations, qualifiers and association classes (UB-S1), collaborations and component
 * realizations. The clauses' constraints are rules or checks; their queries are {@link
 * UmlStructure}.
 */
class UmlStructureTest {
  static final OrderKey FIRST = UmlMetamodelTest.FIRST;
  static final OrderKey SECOND = UmlMetamodelTest.SECOND;
  static final UUID MODEL = Ids.of("structure:model");

  private static UUID id(String label) {
    return Ids.of("structure:" + label);
  }

  /**
   * A shop component with a port delegating to the port of its order service part; a signal
   * received by an active class; an observer collaboration; a ternary association.
   */
  static UmlModels base() {
    return UmlModels.create(MODEL, "Structure")
        .add(id("integer"), MODEL, "PrimitiveType", "name", "Integer")
        .add(id("orders"), MODEL, "Interface", "name", "IOrders")
        .add(id("shop"), MODEL, "Component", "name", "Shop")
        .add(id("api"), id("shop"), "Port", "name", "api", "type", id("orders"))
        .add(id("service"), id("shop"), "Component", "name", "OrderService")
        .add(id("service-port"), id("service"), "Port", "name", "orders", "type", id("orders"))
        .add(
            id("service-provides"), id("service"), "InterfaceRealization", "contract", id("orders"))
        .add(
            id("svc"),
            id("shop"),
            "Property",
            FIRST,
            "name",
            "svc",
            "type",
            id("service"),
            "aggregation",
            "composite")
        .add(
            id("delegate"),
            id("shop"),
            "Connector",
            "ends",
            List.of(
                member(id("delegate-0"), "role", id("api")),
                member(id("delegate-1"), "role", id("service-port"))))
        .add(id("ping"), MODEL, "Signal", "name", "Ping")
        .add(id("ping-n"), id("ping"), "Property", FIRST, "name", "n", "type", id("integer"))
        .add(id("pinger"), MODEL, "Class", "name", "Pinger", "isActive", true)
        .add(id("on-ping"), id("pinger"), "Reception", FIRST, "name", "Ping", "signal", id("ping"))
        .add(id("on-ping-n"), id("on-ping"), "Parameter", FIRST, "name", "n", "type", id("integer"))
        .add(id("observer"), MODEL, "Collaboration", "name", "Observer")
        .add(id("subject"), id("observer"), "Property", FIRST, "name", "subject")
        .add(id("watcher"), id("observer"), "Property", SECOND, "name", "watcher")
        .add(
            id("observed"),
            id("observer"),
            "Connector",
            "ends",
            List.of(
                member(id("observed-0"), "role", id("subject")),
                member(id("observed-1"), "role", id("watcher"))))
        .add(id("a"), MODEL, "Class", "name", "A")
        .add(id("b"), MODEL, "Class", "name", "B")
        .add(id("c"), MODEL, "Class", "name", "C")
        .add(id("trio"), id("a"), "Association", "name", "Trio", "ends", ends("b", "c"));
  }

  /** Ends from the owner to each named class, plain and of multiplicity 1. */
  static List<Struct> ends(String... types) {
    var out = new ArrayList<Struct>();
    out.add(
        member(UUID.randomUUID(), "multiplicity", "1", "aggregation", "none", "navigable", false));
    for (var t : types)
      out.add(
          member(
              UUID.randomUUID(),
              "type",
              id(t),
              "multiplicity",
              "1",
              "aggregation",
              "none",
              "navigable",
              false));
    return out;
  }

  static List<String> codes(Snapshot s) {
    return UmlFamilyRulesTest.codes(UmlValidationTest.findings(s));
  }

  /** The codes an edit of the base model adds. */
  static List<String> added(UnaryOperator<UmlModels> edit) {
    var before = new ArrayList<>(codes(base().build()));
    var after = new ArrayList<>(codes(edit.apply(base()).build()));
    for (var code : before) after.remove(code);
    return after;
  }

  static Value value(Snapshot s, String item, String key) {
    var i = s.item(id(item)).orElseThrow();
    return s.environment().value(s, i, key).orElse(null);
  }

  @Test
  void theBaseModelHasNoFindings() {
    assertEquals(List.of(), codes(base().build()));
  }

  @Test
  void partsRolesKindsAndLabelsAreDerived() {
    var s = base().build();
    var uml = Uml.of(s.environment(), s);
    var structure = UmlStructure.of(uml);
    assertEquals(List.of(id("svc")), structure.parts(id("shop")));
    assertTrue(structure.roles(id("shop")).containsAll(List.of(id("api"), id("svc"))));
    assertEquals(Uml.refs(List.of(id("svc"))), value(s, "shop", "part"));
    var delegate = s.item(id("delegate")).orElseThrow();
    var inner = structure.ends(delegate).get(1);
    assertEquals(id("svc"), structure.partWithPort(delegate, inner), "the only part with the port");
    assertEquals(new Literal("delegation"), value(s, "delegate", "kind"));
    assertEquals(new Text("«delegate»"), value(s, "delegate", "label"));
    assertEquals(new Text("svc : OrderService"), value(s, "svc", "label"));
    assertEquals(new Text("«signal» Ping(n : Integer)"), value(s, "on-ping", "signature"));
    assertEquals(
        Uml.refs(List.of(id("a"), id("b"), id("c"))), value(s, "trio", "endType"), "n-ary");
    var conjugated = base().put(item(s, "api", "isConjugated", true)).build();
    assertEquals(new Text("api : ~IOrders"), value(conjugated, "api", "signature"));
    var sub =
        base()
            .add(id("d"), MODEL, "Class", "name", "D")
            .add(id("d-a"), id("d"), "Generalization", "general", id("a"))
            .build();
    assertEquals(Uml.refs(List.of(id("a"))), value(sub, "d", "superClass"));
  }

  /** {@code label}'s item with one more value. */
  static dev.architect.model.generic.Item item(Snapshot s, String label, String key, Object v) {
    var i = s.item(id(label)).orElseThrow();
    var values = new TreeMap<>(i.values());
    values.put(key, UmlModels.value(key, v));
    return new dev.architect.model.generic.Item(
        i.id(), i.ownerId(), i.ownerRole(), i.order(), i.stereotype(), values, i.extensions());
  }

  @Test
  void connectorEndsAreRolesOfTheOwnerOrPortsOfItsParts() {
    // Connector::roles: a port of a component that is not a part is out of scope.
    assertEquals(
        List.of("CONNECTOR_END_OUT_OF_SCOPE"),
        added(
            b ->
                b.add(id("other"), MODEL, "Component", "name", "Other")
                    .add(id("other-port"), id("other"), "Port", "name", "p")
                    .add(
                        id("stray"),
                        id("shop"),
                        "Connector",
                        "ends",
                        List.of(
                            member(id("stray-0"), "role", id("api")),
                            member(id("stray-1"), "role", id("other-port"))))));
    // Two parts of one type: the port's part must be chosen.
    assertEquals(
        List.of("PART_WITH_PORT_AMBIGUOUS"),
        added(
            b ->
                b.add(
                    id("svc2"),
                    id("shop"),
                    "Property",
                    SECOND,
                    "name",
                    "svc2",
                    "type",
                    id("service"),
                    "aggregation",
                    "composite")));
    // ConnectorEnd::role_and_part_with_port and part_with_port_empty; with a part on both ends
    // the connector is an assembly of two providers.
    assertEquals(
        List.of(
            "CONNECTOR_BOUNDARY_PART_WITH_PORT",
            "CONNECTOR_INTERFACE_MISMATCH",
            "PART_WITH_PORT_MISMATCH"),
        added(
            b ->
                b.add(
                    id("delegate"),
                    id("shop"),
                    "Connector",
                    "ends",
                    List.of(
                        member(id("delegate-0"), "role", id("api"), "partWithPort", id("svc")),
                        member(id("delegate-1"), "role", id("service-port"))))));
    // A conjugated inner port requires what the boundary port provides.
    assertEquals(
        List.of("CONNECTOR_INTERFACE_MISMATCH"),
        added(b -> b.put(item(base().build(), "service-port", "isConjugated", true))));
  }

  @Test
  void aTypedConnectorMatchesItsAssociation() {
    UnaryOperator<UmlModels> typed =
        b ->
            b.add(id("x"), MODEL, "Class", "name", "X")
                .add(id("link"), id("service"), "Association", "ends", ends("x"));
    assertEquals(
        // Both ends provide IOrders and neither requires it, which the interface fit reports too.
        List.of("CONNECTOR_INTERFACE_MISMATCH", "CONNECTOR_TYPE_MISMATCH"),
        added(
            b ->
                typed
                    .apply(b)
                    .add(
                        id("wired"),
                        id("shop"),
                        "Connector",
                        "type",
                        id("link"),
                        "ends",
                        List.of(
                            member(id("wired-0"), "role", id("svc")),
                            member(id("wired-1"), "role", id("svc"))))));
    assertEquals(
        List.of("CONNECTOR_END_MULTIPLICITY", "CONNECTOR_INTERFACE_MISMATCH"),
        added(
            b ->
                b.add(id("self"), id("service"), "Association", "ends", ends("service"))
                    .add(
                        id("wired"),
                        id("shop"),
                        "Connector",
                        "type",
                        id("self"),
                        "ends",
                        List.of(
                            member(id("wired-0"), "role", id("svc"), "multiplicity", "0..*"),
                            member(id("wired-1"), "role", id("svc"))))));
  }

  @Test
  void associationEndsFollowUmlConstraints() {
    var composite =
        member(
            UUID.randomUUID(),
            "type",
            id("b"),
            "multiplicity",
            "1",
            "aggregation",
            "composite",
            "navigable",
            false);
    var third =
        member(
            UUID.randomUUID(),
            "type",
            id("c"),
            "multiplicity",
            "1",
            "aggregation",
            "none",
            "navigable",
            false);
    var whole =
        member(
            UUID.randomUUID(), "multiplicity", "0..*", "aggregation", "none", "navigable", false);
    assertEquals(
        List.of("ASSOCIATION_AGGREGATION_NOT_BINARY"),
        added(
            b -> b.add(id("x"), id("a"), "Association", "ends", List.of(whole, composite, third))));
    assertEquals(
        List.of("COMPOSITE_END_MULTIPLICITY"),
        added(b -> b.add(id("x"), id("a"), "Association", "ends", List.of(whole, composite))));
    assertEquals(
        List.of("ASSOCIATION_SPECIALIZED_END_NUMBER", "ASSOCIATION_SPECIALIZED_END_TYPES"),
        added(
            b ->
                b.add(id("pair"), id("a"), "Association", "name", "Pair", "ends", ends("a"))
                    .add(id("pair-trio"), id("pair"), "Generalization", "general", id("trio"))));
    assertEquals(
        List.of("ASSOCIATION_QUALIFIER"),
        added(b -> b.add(id("key"), id("trio"), "Property", FIRST, "name", "key")));
    assertEquals(
        List.of(),
        added(
            b ->
                b.add(
                        id("keyed"),
                        id("a"),
                        "Association",
                        "ends",
                        List.of(
                            whole,
                            member(
                                UUID.randomUUID(),
                                "type",
                                id("b"),
                                "multiplicity",
                                "1",
                                "aggregation",
                                "none",
                                "navigable",
                                true,
                                "qualifiers",
                                List.of(id("key")))))
                    .add(id("key"), id("keyed"), "Property", FIRST, "name", "key")),
        "a qualifier of one end");
    assertEquals(
        List.of("ASSOCIATION_CLASS_SELF_END"),
        added(
            b ->
                b.add(
                    id("member"),
                    id("a"),
                    "AssociationClass",
                    "name",
                    "Member",
                    "ends",
                    ends("member"))));
  }

  @Test
  void classesSignalsAndReceptionsFollowUmlConstraints() {
    assertEquals(
        List.of("PASSIVE_CLASS_BEHAVIOR"),
        added(b -> b.put(item(base().build(), "pinger", "isActive", false))));
    assertEquals(
        List.of("RECEPTION_SIGNAL_NAME"),
        added(b -> b.put(item(base().build(), "on-ping", "name", "Pong"))));
    assertEquals(
        List.of("RECEPTION_SIGNAL_STRUCTURE"),
        added(b -> b.put(item(base().build(), "on-ping-n", "name", "count"))));
    assertEquals(
        List.of("CLASSIFIER_BEHAVIOR_NOT_OWNED"),
        added(
            b ->
                b.add(id("run"), MODEL, "Activity", "name", "Run")
                    .put(item(base().build(), "pinger", "classifierBehavior", id("run")))));
    assertEquals(
        List.of(),
        added(
            b ->
                b.add(id("run"), id("pinger"), "Activity", "name", "Run")
                    .put(item(base().build(), "pinger", "classifierBehavior", id("run")))),
        "an owned behavior, held in ownedBehaviors rather than nestedClassifiers");
    assertEquals(
        List.of("INTERFACE_FEATURE_NOT_PUBLIC"),
        added(
            b ->
                b.add(
                    id("hidden"),
                    id("orders"),
                    "Operation",
                    FIRST,
                    "name",
                    "hidden",
                    "visibility",
                    "private")));
    assertEquals(
        List.of("ENUMERATION_ATTRIBUTE_NOT_READ_ONLY"),
        added(
            b ->
                b.add(id("color"), MODEL, "Enumeration", "name", "Color")
                    .add(id("rgb"), id("color"), "Property", FIRST, "name", "rgb")));
  }

  @Test
  void classifiersNestByTheMostSpecificRole() {
    var s =
        base()
            .add(id("inner"), id("pinger"), "Class", "name", "Inner")
            .add(id("run"), id("pinger"), "Activity", "name", "Run")
            .build();
    var env = s.environment();
    var pinger = s.item(id("pinger")).orElseThrow();
    assertEquals("nestedClassifiers", env.ownerRole(pinger, s.item(id("inner")).orElseThrow()));
    assertEquals("ownedBehaviors", env.ownerRole(pinger, s.item(id("run")).orElseThrow()));
    // A class in a component is a packaged element or (against UML) a nested classifier.
    assertEquals(
        List.of("OWNER_ROLE_REQUIRED"),
        added(b -> b.add(id("helper"), id("shop"), "Class", "name", "Helper")));
    assertEquals(
        List.of("COMPONENT_NESTED_CLASSIFIER"),
        added(
            b -> b.part(id("helper"), id("shop"), "nestedClassifiers", "Class", "name", "Helper")));
    assertEquals(
        List.of(),
        added(
            b -> b.part(id("helper"), id("shop"), "packagedElements", "Class", "name", "Helper")));
    assertEquals(
        List.of("NESTED_COMPONENT_PACKAGED_ELEMENTS"),
        added(
            b ->
                b.add(id("widget"), id("pinger"), "Component", "name", "Widget")
                    .part(id("gear"), id("widget"), "packagedElements", "Class", "name", "Gear")));
  }

  @Test
  void collaborationUsesBindEveryRole() {
    UnaryOperator<UmlModels> roles =
        b -> b.put(item(base().build(), "observer", "collaborationRole", List.of(id("subject"))));
    assertEquals(
        List.of("COLLABORATION_ROLE_UNBOUND"),
        added(
            b ->
                roles
                    .apply(b)
                    .add(id("use"), id("shop"), "CollaborationUse", "type", id("observer"))));
    assertEquals(
        List.of("ROLE_BINDING_NOT_A_ROLE"),
        added(
            b ->
                b.add(
                    id("use"),
                    id("shop"),
                    "CollaborationUse",
                    "type",
                    id("observer"),
                    "roleBindings",
                    List.of(member(id("use-0"), "role", id("svc"), "element", id("svc"))))));
    assertEquals(
        List.of("COLLABORATION_USE_CONNECTORS"),
        added(
            b ->
                b.add(id("svc2"), id("shop"), "Property", SECOND, "name", "svc2")
                    .add(
                        id("use"),
                        id("shop"),
                        "CollaborationUse",
                        "type",
                        id("observer"),
                        "roleBindings",
                        List.of(
                            member(id("use-0"), "role", id("subject"), "element", id("svc")),
                            member(id("use-1"), "role", id("watcher"), "element", id("svc2"))))));
    assertEquals(
        // The bound elements are in two classifiers, so no connector can join them either.
        List.of("COLLABORATION_USE_CONNECTORS", "ROLE_BINDING_SCOPE"),
        added(
            b ->
                b.add(
                    id("use"),
                    id("shop"),
                    "CollaborationUse",
                    "type",
                    id("observer"),
                    "roleBindings",
                    List.of(
                        member(id("use-0"), "role", id("subject"), "element", id("svc")),
                        member(id("use-1"), "role", id("watcher"), "element", id("ping-n"))))));
    assertEquals(
        List.of("REPRESENTATION_NOT_OWNED"),
        added(
            b ->
                b.add(id("use"), id("pinger"), "CollaborationUse", "type", id("observer"))
                    .put(item(base().build(), "shop", "representation", id("use")))));
  }
}
