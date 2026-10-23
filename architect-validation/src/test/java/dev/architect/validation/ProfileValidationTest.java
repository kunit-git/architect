package dev.architect.validation;

import static dev.architect.testkit.ShopModel.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.*;
import dev.architect.testkit.ShopModel;
import java.util.*;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.Test;

/** Profile, stereotype and tagged value rules (ADR 0008 §5). */
class ProfileValidationTest {
  private static final Extensions NONE = Extensions.NONE;

  private static List<Diagnostic> validate(UnaryOperator<ModelSnapshot.Builder> edit) {
    return ModelValidator.validate(edit.apply(ShopModel.snapshot().edit()).build());
  }

  private static List<String> codes(UnaryOperator<ModelSnapshot.Builder> edit) {
    return validate(edit).stream().map(Diagnostic::code).toList();
  }

  private static StereotypeApplication orderEntity(Map<UUID, String> values) {
    return new StereotypeApplication(ORDER_ENTITY, ORDER, ENTITY, values, "", NONE);
  }

  private static UmlAttribute tag(UUID id, UUID owner, String name, UUID type) {
    return new UmlAttribute(
        id,
        owner,
        OrderKey.between(null, null),
        name,
        Visibility.PUBLIC,
        type,
        Multiplicity.ONE,
        false,
        null,
        "",
        NONE);
  }

  @Test
  void theSampleProfileIsValid() {
    assertEquals(List.of(), codes(b -> b));
  }

  @Test
  void taggedValuesMustBelongToTheAppliedStereotype() {
    var cached = UUID.randomUUID();
    var ttl = UUID.randomUUID();
    var findings =
        validate(
            b ->
                b.put(new UmlStereotype(cached, PROFILE, "Cached", Set.of(), "", NONE))
                    .put(tag(ttl, cached, "ttl", DECIMAL))
                    .put(orderEntity(Map.of(TABLE_TAG, "orders", ttl, "60"))));
    assertEquals(
        List.of("TAG_DEFINITION_OUT_OF_SCOPE"), findings.stream().map(Diagnostic::code).toList());
    assertTrue(ModelValidator.isStructural(findings.getFirst()));
    assertEquals(List.of(ORDER_ENTITY, ttl), findings.getFirst().ids());
    // A tag definition moved to another stereotype (for example by a merge) breaks it too.
    assertEquals(
        List.of("TAG_DEFINITION_OUT_OF_SCOPE"),
        codes(
            b ->
                b.put(new UmlStereotype(cached, PROFILE, "Cached", Set.of(), "", NONE))
                    .put(tag(TABLE_TAG, cached, "table", TEXT))));
  }

  @Test
  void referencesAndOwnersOfProfileKindsAreChecked() {
    var missing = UUID.randomUUID();
    assertEquals(
        List.of("DANGLING_REFERENCE"),
        codes(
            b ->
                b.put(
                    new StereotypeApplication(ORDER_ENTITY, ORDER, missing, Map.of(), "", NONE))));
    assertEquals(
        List.of("INVALID_REFERENCE_KIND"),
        codes(
            b ->
                b.put(
                    new StereotypeApplication(ORDER_ENTITY, ORDER, PROFILE, Map.of(), "", NONE))));
    assertEquals(
        List.of("DANGLING_REFERENCE"), codes(b -> b.put(orderEntity(Map.of(missing, "x")))));
    assertEquals(
        List.of("INVALID_REFERENCE_KIND"),
        codes(b -> b.put(tag(TABLE_TAG, ENTITY, "table", ORDER))),
        "tag definitions are typed by primitive types");
    assertEquals(
        List.of("INVALID_OWNER_KIND"),
        codes(
            b ->
                b.put(
                    new UmlStereotype(
                        ENTITY, DOMAIN, "Entity", Set.of(ElementKind.CLASS), "", NONE))));
    assertEquals(
        List.of("INVALID_OWNER_KIND"),
        codes(
            b ->
                b.put(new UmlProfile(PROFILE, ORDER, "Persistence", Visibility.PUBLIC, "", NONE))));
    assertEquals(
        List.of("INVALID_OWNER_KIND", "STEREOTYPE_NOT_APPLICABLE"),
        codes(
            b ->
                b.put(
                    new StereotypeApplication(
                        UUID.randomUUID(), ENTITY, ENTITY, Map.of(), "", NONE))),
        "profile content cannot be stereotyped");
  }

  @Test
  void applicabilityDuplicatesAndTagValueTypesAreSemanticErrors() {
    var findings =
        validate(
            b ->
                b.put(
                        new StereotypeApplication(
                            UUID.randomUUID(), I_ORDERS, ENTITY, Map.of(), "", NONE))
                    .put(
                        new StereotypeApplication(
                            UUID.randomUUID(), ORDER, ENTITY, Map.of(), "", NONE))
                    .put(orderEntity(Map.of(AUDITED_TAG, "maybe"))));
    assertEquals(
        Set.of(
            "STEREOTYPE_NOT_APPLICABLE", "DUPLICATE_STEREOTYPE_APPLICATION", "INVALID_TAG_VALUE"),
        new HashSet<>(findings.stream().map(Diagnostic::code).toList()));
    for (var d : findings) {
      assertTrue(d.isError(), d.code());
      assertFalse(ModelValidator.isStructural(d), d.code());
    }
    var applicability =
        findings.stream()
            .filter(d -> d.code().equals("STEREOTYPE_NOT_APPLICABLE"))
            .findFirst()
            .orElseThrow();
    assertEquals(
        "«Entity» extends Class and cannot be applied to Interface 'IOrders'",
        applicability.message());
    // Two applications of the same stereotype to one element are not duplicate names.
    assertFalse(findings.stream().anyMatch(d -> d.code().equals("DUPLICATE_NAME")));
  }

  @Test
  void tagValuesAreCheckedAgainstTheUmlPrimitiveTypesByName() {
    record Case(String type, String value, boolean ok) {}
    var cases =
        List.of(
            new Case("Boolean", "true", true),
            new Case("Boolean", "TRUE", false),
            new Case("Integer", "-12", true),
            new Case("Integer", "1.5", false),
            new Case("UnlimitedNatural", "*", true),
            new Case("UnlimitedNatural", "-1", false),
            new Case("Real", "2.5e3", true),
            new Case("Real", "two", false),
            new Case("String", "anything", true),
            new Case("Text", "", true));
    for (var c : cases) {
      var type =
          new UmlPrimitiveType(UUID.randomUUID(), DOMAIN, c.type(), Visibility.PUBLIC, "", NONE);
      assertEquals(c.ok(), ModelValidator.tagValueProblem(type, c.value()) == null, c.toString());
    }
    assertNull(ModelValidator.tagValueProblem(null, "untyped tags take any text"));
  }
}
