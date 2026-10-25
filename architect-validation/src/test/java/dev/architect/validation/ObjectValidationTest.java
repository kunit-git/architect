package dev.architect.validation;

import static dev.architect.testkit.ShopModel.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.*;
import dev.architect.testkit.Ids;
import dev.architect.testkit.ShopModel;
import java.util.*;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.Test;

/** Object rules (ADR 0008 §13). */
class ObjectValidationTest {
  private static final Extensions NONE = Extensions.NONE;
  private static final UUID NUMBER = Ids.of("shop:attribute:Order.number");
  private static final UUID QUANTITY = Ids.of("shop:attribute:OrderLine.quantity");

  private static List<Diagnostic> validate(UnaryOperator<ModelSnapshot.Builder> edit) {
    return ModelValidator.validate(edit.apply(ShopModel.snapshot().edit()).build());
  }

  private static List<String> codes(UnaryOperator<ModelSnapshot.Builder> edit) {
    return validate(edit).stream().map(Diagnostic::code).sorted().toList();
  }

  private static Slot slot(UUID object, UUID feature) {
    return new Slot(UUID.randomUUID(), object, feature, "1", "", NONE);
  }

  @Test
  void theSampleObjectsHaveNoFindings() {
    assertEquals(List.of(), ModelValidator.validate(ShopModel.snapshot()));
  }

  @Test
  void ownersAndReferenceKindsAreStructural() {
    var stray = new Slot(UUID.randomUUID(), ORDER, NUMBER, "", "", NONE);
    var findings = validate(b -> b.put(stray));
    assertEquals(List.of("INVALID_OWNER_KIND"), findings.stream().map(Diagnostic::code).toList());
    assertTrue(ModelValidator.isStructural(findings.getFirst()));
    assertEquals(
        List.of("INVALID_REFERENCE_KIND"),
        codes(
            b ->
                b.put(
                    new InstanceSpecification(UUID.randomUUID(), DOMAIN, "o", ADDRESS, "", NONE))),
        "a value type has no instances with identity");
    assertEquals(
        List.of("INVALID_REFERENCE_KIND"),
        codes(b -> b.put(new Link(UUID.randomUUID(), ORDER_42, "", ORDER_LINES, ORDER, "", NONE))));
    // A link is owned by its source object (ADR 0009).
    assertEquals(
        List.of("INVALID_OWNER_KIND"),
        codes(b -> b.put(new Link(UUID.randomUUID(), ORDER, "", ORDER_LINES, LINE_1, "", NONE))));
    assertEquals(
        List.of("DANGLING_REFERENCE"), codes(b -> b.put(slot(ORDER_42, UUID.randomUUID()))));
  }

  @Test
  void slotsGiveValuesToAttributesOfTheClassifierOrItsGenerals() {
    // An attribute of another classifier.
    var foreign = slot(ORDER_42, QUANTITY);
    var findings = validate(b -> b.put(foreign));
    assertEquals(
        List.of("SLOT_FEATURE_NOT_IN_CLASSIFIER"),
        findings.stream().map(Diagnostic::code).toList());
    assertFalse(ModelValidator.isStructural(findings.getFirst()));
    assertTrue(
        findings.getFirst().message().contains("'OrderLine::quantity'"),
        findings.getFirst().message());
    assertTrue(findings.getFirst().message().contains("'order42 : Order'"));
    // Inherited attributes are fine: OrderLine specializes Order here.
    var generalization = new Generalization(UUID.randomUUID(), ORDER_LINE, ORDER, "", NONE);
    assertEquals(
        List.of(),
        codes(b -> b.put(generalization).put(slot(LINE_1, NUMBER))),
        "an attribute of a general may have a slot");
    // An unclassified object has no attributes.
    var anonymous = new InstanceSpecification(UUID.randomUUID(), DOMAIN, "", null, "", NONE);
    var orphan = slot(anonymous.id(), NUMBER);
    assertEquals(
        List.of("SLOT_FEATURE_NOT_IN_CLASSIFIER"), codes(b -> b.put(anonymous).put(orphan)));
  }

  @Test
  void anAttributeHasAtMostOneSlotPerObject() {
    var second = slot(ORDER_42, NUMBER);
    var findings = validate(b -> b.put(second));
    assertEquals(List.of("DUPLICATE_SLOT"), findings.stream().map(Diagnostic::code).toList());
    assertTrue(findings.getFirst().isError());
    assertEquals(2, findings.getFirst().ids().size());
  }

  @Test
  void linksConformToTheirAssociation() {
    // Both orientations are accepted: links are undirected.
    var reversed = new Link(ORDER_42_LINE_1, LINE_1, "", ORDER_LINES, ORDER_42, "", NONE);
    assertEquals(List.of(), codes(b -> b.put(reversed)));
    var twoOrders = new InstanceSpecification(UUID.randomUUID(), DOMAIN, "o2", ORDER, "", NONE);
    var wrong = new Link(UUID.randomUUID(), ORDER_42, "", ORDER_LINES, twoOrders.id(), "", NONE);
    var findings = validate(b -> b.put(twoOrders).put(wrong));
    assertEquals(List.of("LINK_NOT_CONFORMING"), findings.stream().map(Diagnostic::code).toList());
    assertFalse(findings.getFirst().isError());
    // Without an association, or with unclassified objects, nothing contradicts the link.
    var untyped = new InstanceSpecification(twoOrders.id(), DOMAIN, "", null, "", NONE);
    assertEquals(List.of(), codes(b -> b.put(untyped).put(wrong)));
    var plain = new Link(wrong.id(), ORDER_42, "", null, twoOrders.id(), "", NONE);
    assertEquals(List.of(), codes(b -> b.put(twoOrders).put(plain)));
  }

  @Test
  void aLifelineRepresentingAnObjectUsesTheObjectsClassifier() {
    var mismatch = new Lifeline(UUID.randomUUID(), CHECKOUT, "", ORDER_SERVICE, ORDER_42, "", NONE);
    var findings = validate(b -> b.put(mismatch));
    assertEquals(
        List.of("LIFELINE_TYPE_MISMATCH"), findings.stream().map(Diagnostic::code).toList());
    assertTrue(
        findings.getFirst().message().contains("represents object 'order42 : Order'"),
        findings.getFirst().message());
    assertEquals(
        List.of(),
        codes(b -> b.put(new Lifeline(mismatch.id(), CHECKOUT, "", ORDER, ORDER_42, "", NONE))));
    assertEquals(
        List.of(),
        codes(b -> b.put(new Lifeline(mismatch.id(), CHECKOUT, "", null, ORDER_42, "", NONE))));
    assertEquals(
        List.of("INVALID_REFERENCE_KIND"),
        codes(b -> b.put(new Lifeline(mismatch.id(), CHECKOUT, "", null, ORDER, "", NONE))));
  }
}
