package dev.architect.model;

import static org.junit.jupiter.api.Assertions.*;

import java.util.*;
import org.junit.jupiter.api.Test;

class ElementPropertiesTest {
  private static final UUID OWNER = UUID.fromString("00000000-0000-4000-8000-000000000001");
  private static final UUID ID = UUID.fromString("00000000-0000-4000-8000-000000000002");
  private static final UUID TYPE = UUID.fromString("00000000-0000-4000-8000-000000000003");

  private static UmlAttribute attribute() {
    return new UmlAttribute(
        ID,
        OWNER,
        OrderKey.between(null, null),
        "count",
        Visibility.PRIVATE,
        null,
        Multiplicity.ONE,
        false,
        null,
        "",
        Extensions.NONE);
  }

  private static Association association() {
    return new Association(
        ID,
        OWNER,
        "",
        List.of(
            new AssociationEnd(
                UUID.randomUUID(), TYPE, "", Multiplicity.ONE, Aggregation.NONE, false),
            new AssociationEnd(
                UUID.randomUUID(), OWNER, "b", Multiplicity.MANY, Aggregation.COMPOSITE, true)),
        "",
        Extensions.NONE);
  }

  @Test
  void everyKindListsItsEditablePropertiesAndEachCanBeReadAndWritten() {
    for (var kind : ElementKind.values()) {
      var properties = ElementProperties.of(kind);
      assertFalse(properties.isEmpty(), kind.name());
      assertEquals("documentation", properties.getLast().name(), kind.name());
      assertEquals(UmlRules.hasName(kind), ElementProperties.find(kind, "name").isPresent());
      for (var p : properties) {
        assertFalse(Set.of("id", "ownerId", "order", "extensions", "kind").contains(p.name()));
      }
    }
    var a = attribute();
    var changed =
        ElementProperties.with(
            ElementProperties.with(
                ElementProperties.with(a, "typeId", TYPE), "multiplicity", Multiplicity.MANY),
            "defaultValue",
            "");
    assertEquals(TYPE, ElementProperties.get(changed, "typeId"));
    assertEquals(Multiplicity.MANY, ElementProperties.get(changed, "multiplicity"));
    assertEquals("", ElementProperties.get(changed, "defaultValue"));
    assertEquals(a.id(), changed.id());
    assertEquals(a.order(), ((UmlAttribute) changed).order());
    assertNull(ElementProperties.get(ElementProperties.with(changed, "typeId", null), "typeId"));
  }

  @Test
  void associationEndsAreAddressedByIndex() {
    var a = association();
    var changed = (Association) ElementProperties.with(a, "ends[1].name", "lines");
    assertEquals("lines", changed.ends().get(1).name());
    assertEquals(a.ends().get(0), changed.ends().get(0));
    assertEquals(a.ends().get(1).id(), changed.ends().get(1).id());
    changed =
        (Association) ElementProperties.with(changed, "ends[0].aggregation", Aggregation.SHARED);
    assertEquals(Aggregation.SHARED, ElementProperties.get(changed, "ends[0].aggregation"));
    assertEquals(
        List.of(TYPE, OWNER),
        List.of(
            ElementProperties.get(changed, "ends[0].typeId"),
            ElementProperties.get(changed, "ends[1].typeId")));
    var renumbered = ElementProperties.withEndIds(changed, TYPE, OWNER);
    assertEquals(TYPE, renumbered.ends().get(0).id());
  }

  @Test
  void valuesAreCheckedForTypeAndFormatRules() {
    var a = attribute();
    assertThrows(IllegalArgumentException.class, () -> ElementProperties.with(a, "name", " "));
    assertThrows(IllegalArgumentException.class, () -> ElementProperties.with(a, "name", "a\tb"));
    assertThrows(IllegalArgumentException.class, () -> ElementProperties.with(a, "name", null));
    assertThrows(
        IllegalArgumentException.class, () -> ElementProperties.with(a, "isStatic", "yes"));
    assertThrows(
        IllegalArgumentException.class, () -> ElementProperties.with(a, "documentation", "a\r\nb"));
    assertThrows(IllegalArgumentException.class, () -> ElementProperties.with(a, "ownerId", OWNER));
    assertThrows(IllegalArgumentException.class, () -> ElementProperties.with(a, "missing", 1));
    assertEquals(
        "multi\nline ✓",
        ElementProperties.get(
            ElementProperties.with(a, "documentation", "multi\nline ✓"), "documentation"));
    var dependency = new Dependency(ID, OWNER, "uses", TYPE, "", Extensions.NONE);
    assertEquals("", ElementProperties.get(ElementProperties.with(dependency, "name", ""), "name"));
    assertThrows(
        IllegalArgumentException.class,
        () -> ElementProperties.with(dependency, "supplierId", null));
  }

  @Test
  void structuralChangesAreSeparateFromProperties() {
    var a = attribute();
    var key = OrderKey.between(a.order(), null);
    assertEquals(key, ((UmlAttribute) ElementProperties.withOrder(a, key)).order());
    assertEquals(TYPE, ElementProperties.withOwner(a, TYPE).ownerId());
    assertEquals(TYPE, ElementProperties.withId(a, TYPE).id());
    assertThrows(
        IllegalArgumentException.class,
        () -> ElementProperties.withOwner(new UmlModel(ID, "m", "", Extensions.NONE), OWNER));
    assertThrows(
        IllegalArgumentException.class,
        () ->
            ElementProperties.withOrder(
                new UmlPackage(ID, OWNER, "p", Visibility.PUBLIC, "", Extensions.NONE), key));
  }

  @Test
  void orderKeySequencesAreAscendingCanonicalAndLeaveRoomBetweenKeys() {
    for (int n : new int[] {0, 1, 2, 61, 62, 63, 1000, 5000}) {
      var keys = OrderKey.sequence(n);
      assertEquals(n, keys.size());
      for (int i = 1; i < n; i++) {
        assertTrue(keys.get(i - 1).compareTo(keys.get(i)) < 0, n + " at " + i);
        assertNotNull(OrderKey.between(keys.get(i - 1), keys.get(i)));
      }
      if (n > 0) assertTrue(keys.getLast().value().length() <= 3, keys.getLast().value());
    }
  }

  @Test
  void taggedValuesAreAddressedByTagDefinitionAndMetaclassesAreChecked() {
    var application = new StereotypeApplication(ID, OWNER, TYPE, Map.of(), "", Extensions.NONE);
    var tag = UUID.fromString("00000000-0000-4000-8000-000000000004");
    var property = ElementProperties.tagValueProperty(tag);
    assertEquals("values[" + tag + "]", property);
    assertEquals(Optional.of(tag), ElementProperties.tagDefinition(property));
    assertEquals(
        Optional.empty(),
        ElementProperties.tagDefinition("values[ABCDEF00-0000-4000-8000-000000000004]"));
    assertEquals(
        ElementProperties.Type.TEXT_OR_NULL,
        ElementProperties.find(ElementKind.STEREOTYPE_APPLICATION, property).orElseThrow().type());
    assertTrue(ElementProperties.find(ElementKind.STEREOTYPE, property).isEmpty());
    var set = ElementProperties.with(application, property, "x");
    assertEquals("x", ElementProperties.get(set, property));
    assertEquals(
        List.of(new Element.Reference("stereotypeId", TYPE), new Element.Reference(property, tag)),
        set.references());
    var moved = (StereotypeApplication) ElementProperties.withReference(set, property, OWNER);
    assertEquals(Map.of(OWNER, "x"), moved.values(), "a remapped tag keeps its value");
    assertEquals(application, ElementProperties.with(set, property, null));
    assertThrows(
        IllegalArgumentException.class, () -> ElementProperties.with(set, property, "a\rb"));

    var stereotype = new UmlStereotype(ID, OWNER, "Entity", Set.of(), "", Extensions.NONE);
    var extended =
        ElementProperties.with(
            stereotype, "metaclasses", Set.of(ElementKind.CLASS, ElementKind.MODEL));
    assertEquals(
        Set.of(ElementKind.CLASS, ElementKind.MODEL),
        ElementProperties.get(extended, "metaclasses"));
    assertThrows(
        IllegalArgumentException.class,
        () -> ElementProperties.with(stereotype, "metaclasses", Set.of(ElementKind.PROFILE)));
    assertThrows(
        IllegalArgumentException.class,
        () -> ElementProperties.with(stereotype, "metaclasses", Set.of("Class")));
    assertThrows(
        UnsupportedOperationException.class,
        () -> ((UmlStereotype) extended).metaclasses().add(ElementKind.PORT),
        "records are immutable");
  }
}
