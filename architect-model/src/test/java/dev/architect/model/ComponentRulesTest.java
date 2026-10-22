package dev.architect.model;

import static org.junit.jupiter.api.Assertions.*;

import java.util.*;
import org.junit.jupiter.api.Test;

/** Derived provided/required interfaces and connector scope and kind (ADR 0006). */
class ComponentRulesTest {
  private static int next;

  private static UUID id() {
    return new UUID(0x4000L, 0x8000000000000000L | ++next);
  }

  private final UUID model = id();
  private final UUID pkg = id();
  private final UUID base = id(); // interface IBase
  private final UUID special = id(); // interface ISpecial specializes IBase
  private final UUID other = id(); // interface IOther
  private final UUID system = id(); // component System
  private final UUID partA = id(); // component A, part of System
  private final UUID partB = id(); // component B, part of System
  private final UUID outside = id(); // component Outside, in the package
  private final UUID typeClass = id(); // class T realizing IOther and using IBase
  private final UUID boundary = id(); // port of System typed by ISpecial
  private final UUID portA = id(); // port of A typed by T
  private final UUID portB = id(); // port of B, untyped
  private final UUID outsidePort = id(); // port of Outside
  private final ModelSnapshot snapshot;
  private final ComponentRules.Lookup lookup;

  ComponentRulesTest() {
    var none = Extensions.NONE;
    var pub = Visibility.PUBLIC;
    var b = ModelSnapshot.builder(ModelManifest.current(model));
    b.put(new UmlModel(model, "M", "", none));
    b.put(new UmlPackage(pkg, model, "P", pub, "", none));
    b.put(new UmlInterface(base, pkg, "IBase", pub, "", none));
    b.put(new UmlInterface(special, pkg, "ISpecial", pub, "", none));
    b.put(new Generalization(id(), special, base, "", none));
    b.put(new UmlInterface(other, pkg, "IOther", pub, "", none));
    b.put(new UmlComponent(system, pkg, "System", pub, false, "", none));
    b.put(new UmlComponent(partA, system, "A", pub, false, "", none));
    b.put(new UmlComponent(partB, system, "B", pub, false, "", none));
    b.put(new UmlComponent(outside, pkg, "Outside", pub, false, "", none));
    b.put(new UmlClass(typeClass, pkg, "T", pub, false, "", none));
    b.put(new InterfaceRealization(id(), typeClass, other, "", none));
    b.put(new Usage(id(), typeClass, base, "", none));
    b.put(new UmlPort(boundary, system, "api", pub, special, Multiplicity.ONE, "", none));
    b.put(new UmlPort(portA, partA, "a", pub, typeClass, Multiplicity.ONE, "", none));
    b.put(new UmlPort(portB, partB, "b", pub, null, Multiplicity.ONE, "", none));
    b.put(new UmlPort(outsidePort, outside, "o", pub, null, Multiplicity.ONE, "", none));
    // B provides ISpecial (so also satisfies IBase) and requires IOther.
    b.put(new InterfaceRealization(id(), partB, special, "", none));
    b.put(new Usage(id(), partB, other, "", none));
    snapshot = b.build();
    lookup = ComponentRules.lookup(snapshot, ModelIndex.of(snapshot));
  }

  private Connector connector(UUID owner, UUID source, UUID target) {
    return new Connector(id(), owner, "", source, target, "", Extensions.NONE);
  }

  @Test
  void componentTypedPortsIncludeInterfacesFromTheTypesPorts() {
    var withType =
        snapshot
            .edit()
            .put(ElementProperties.with(snapshot.elements().get(outsidePort), "typeId", partA))
            .put(ElementProperties.with(snapshot.elements().get(portB), "typeId", outside))
            .build();
    var l = ComponentRules.lookup(withType, ModelIndex.of(withType));
    for (var id : List.of(outsidePort, portB, outside)) {
      var interfaces = ComponentRules.interfaces(l, id);
      assertEquals(Set.of(other), interfaces.provided());
      assertEquals(Set.of(base), interfaces.required());
    }
  }

  @Test
  void componentPortTypesAreCycleSafeWithoutDroppingReachableInterfaces() {
    var cyclePort = id();
    var selfPort = id();
    var cyclic =
        snapshot
            .edit()
            .put(ElementProperties.with(snapshot.elements().get(outsidePort), "typeId", partA))
            .put(
                new UmlPort(
                    cyclePort,
                    partA,
                    "cycle",
                    Visibility.PUBLIC,
                    outside,
                    Multiplicity.ONE,
                    "",
                    Extensions.NONE))
            .put(
                new UmlPort(
                    selfPort,
                    outside,
                    "self",
                    Visibility.PUBLIC,
                    outside,
                    Multiplicity.ONE,
                    "",
                    Extensions.NONE))
            .build();
    var l = ComponentRules.lookup(cyclic, ModelIndex.of(cyclic));
    for (var id : List.of(outsidePort, cyclePort, selfPort, outside, partA)) {
      var interfaces = ComponentRules.interfaces(l, id);
      assertEquals(Set.of(other), interfaces.provided());
      assertEquals(Set.of(base), interfaces.required());
    }
  }

  @Test
  void specializedComponentsIncludeTheirGeneralsPortInterfaces() {
    var inherited =
        snapshot.edit().put(new Generalization(id(), outside, partA, "", Extensions.NONE)).build();
    var l = ComponentRules.lookup(inherited, ModelIndex.of(inherited));
    assertEquals(Set.of(other), ComponentRules.interfaces(l, outside).provided());
    assertEquals(Set.of(base), ComponentRules.interfaces(l, outside).required());
  }

  @Test
  void portsAndClassifiersDeriveTheirInterfaces() {
    var port = ComponentRules.interfaces(lookup, boundary);
    assertEquals(Set.of(special), port.provided(), "a port typed by an interface provides it");
    assertTrue(port.required().isEmpty());
    var typed = ComponentRules.interfaces(lookup, portA);
    assertEquals(Set.of(other), typed.provided(), "a port typed by a class provides what it does");
    assertEquals(Set.of(base), typed.required());
    assertEquals(ComponentRules.Interfaces.NONE, ComponentRules.interfaces(lookup, portB));
    var a = ComponentRules.interfaces(lookup, partA);
    assertEquals(Set.of(other), a.provided(), "a component includes its ports' interfaces");
    assertEquals(Set.of(base), a.required());
    var b = ComponentRules.interfaces(lookup, partB);
    assertEquals(Set.of(special), b.provided());
    assertEquals(Set.of(other), b.required());
    assertTrue(ComponentRules.direct(lookup, partA).isEmpty(), "direct ignores ports");
    assertEquals(ComponentRules.Interfaces.NONE, ComponentRules.interfaces(lookup, pkg));
  }

  @Test
  void interfacesAreInheritedFromGeneralClassifiers() {
    var none = Extensions.NONE;
    var sub = id();
    var withSub =
        snapshot
            .edit()
            .put(new UmlClass(sub, pkg, "Sub", Visibility.PUBLIC, false, "", none))
            .put(new Generalization(id(), sub, typeClass, "", none))
            .build();
    var l = ComponentRules.lookup(withSub, ModelIndex.of(withSub));
    var interfaces = ComponentRules.interfaces(l, sub);
    assertEquals(Set.of(other), interfaces.provided());
    assertEquals(Set.of(base), interfaces.required());
  }

  @Test
  void aSpecializedInterfaceSatisfiesItsGenerals() {
    assertTrue(ComponentRules.satisfies(lookup, special, base));
    assertTrue(ComponentRules.satisfies(lookup, base, base));
    assertFalse(ComponentRules.satisfies(lookup, base, special));
    assertEquals(
        new TreeSet<>(Set.of(base)),
        ComponentRules.matched(lookup, Set.of(special), Set.of(base, other)));
  }

  @Test
  void connectorEndsAreScopedAndTheKindIsDerived() {
    assertEquals(ComponentRules.EndRole.BOUNDARY, ComponentRules.endRole(lookup, system, boundary));
    assertEquals(ComponentRules.EndRole.PART, ComponentRules.endRole(lookup, system, partA));
    assertEquals(ComponentRules.EndRole.PART_PORT, ComponentRules.endRole(lookup, system, portA));
    assertEquals(
        ComponentRules.EndRole.OUT_OF_SCOPE, ComponentRules.endRole(lookup, system, outsidePort));
    assertEquals(
        ComponentRules.EndRole.OUT_OF_SCOPE, ComponentRules.endRole(lookup, system, system));
    assertEquals(
        Optional.of(ComponentRules.ConnectorKind.DELEGATION),
        ComponentRules.connectorKind(lookup, connector(system, boundary, partB)));
    assertEquals(
        Optional.of(ComponentRules.ConnectorKind.ASSEMBLY),
        ComponentRules.connectorKind(lookup, connector(system, portA, partB)));
    assertEquals(
        Optional.empty(), ComponentRules.connectorKind(lookup, connector(system, partA, partA)));
    assertEquals(
        Optional.empty(),
        ComponentRules.connectorKind(lookup, connector(system, partA, outsidePort)));
    assertEquals(
        Optional.of(boundary),
        ComponentRules.boundaryEnd(lookup, connector(system, partB, boundary)));
  }

  @Test
  void theConnectorOwnerIsTheInnermostComponentReachingBothEnds() {
    assertEquals(Optional.of(system), ComponentRules.connectorOwner(lookup, portA, partB));
    assertEquals(Optional.of(system), ComponentRules.connectorOwner(lookup, boundary, portB));
    assertEquals(Optional.empty(), ComponentRules.connectorOwner(lookup, portA, outsidePort));
    assertEquals(Optional.empty(), ComponentRules.connectorOwner(lookup, partA, partA));
    // A port and its own component: the port is on the component's boundary... but the component
    // is not inside itself, so only the owner of both (System) qualifies.
    assertEquals(Optional.of(system), ComponentRules.connectorOwner(lookup, portA, partA));
  }

  @Test
  void interfaceMismatchesAreExplained() {
    // Assembly A–B: A requires IBase, B provides ISpecial (a specialization): fits.
    assertEquals(
        Optional.empty(),
        ComponentRules.interfaceMismatch(lookup, connector(system, portA, partB)));
    // Delegation api (provides ISpecial) → B (provides ISpecial): fits.
    assertEquals(
        Optional.empty(),
        ComponentRules.interfaceMismatch(lookup, connector(system, boundary, partB)));
    // Delegation api → A: A does not provide ISpecial.
    var why = ComponentRules.interfaceMismatch(lookup, connector(system, boundary, partA));
    assertTrue(why.orElseThrow().contains("'ISpecial'"), why.toString());
    // Ends without interfaces are not checked.
    assertEquals(
        Optional.empty(),
        ComponentRules.interfaceMismatch(lookup, connector(system, boundary, portB)));
  }
}
