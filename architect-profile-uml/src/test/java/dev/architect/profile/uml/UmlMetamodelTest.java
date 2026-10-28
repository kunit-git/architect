package dev.architect.profile.uml;

import static dev.architect.profile.uml.UmlFamilyRulesTest.codes;
import static dev.architect.profile.uml.UmlModels.end;
import static dev.architect.profile.uml.UmlShop.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.OrderKey;
import dev.architect.model.generic.Value.*;
import java.util.*;
import org.junit.jupiter.api.Test;

/**
 * Milestone 4c evidence on the shop sample: the UML generalization hierarchy of the profile's
 * stereotypes (UML 2.5.1 clauses 7–19), and enumerations, data type generalization and data-typed
 * association ends (UB-S10).
 */
class UmlMetamodelTest {
  static final OrderKey FIRST = OrderKey.between(null, null);
  static final OrderKey SECOND = OrderKey.between(FIRST, null);

  static boolean isA(String kind, String general) {
    return UmlSamples.environment().isA(Uml.id(kind), Uml.id(general));
  }

  @Test
  void stereotypesSpecializeTheirUmlGenerals() {
    for (var pair :
        List.of(
            "Activity Behavior",
            "Behavior Class",
            "Interaction InteractionFragment",
            "Component Class",
            "Node DeploymentTarget",
            "Stereotype Class",
            "Profile Package",
            "Usage Dependency",
            "Dependency PackageableElement",
            "Property StructuralFeature",
            "Property ConnectableElement",
            "Operation BehavioralFeature",
            "Parameter MultiplicityElement",
            "CallBehaviorAction CallAction",
            "CallAction InvocationAction",
            "ObjectNode TypedElement",
            "ActivityPartition ActivityGroup",
            "Classifier Namespace",
            "Classifier Type",
            "Classifier RedefinableElement",
            "Enumeration DataType",
            "EnumerationLiteral InstanceSpecification",
            "Association Classifier",
            "AssociationClass Class",
            "AssociationClass Association",
            "Collaboration StructuredClassifier",
            "ComponentRealization Realization",
            "Reception BehavioralFeature",
            "FinalState State",
            "ProtocolStateMachine StateMachine",
            "ProtocolTransition Transition",
            "ConnectionPointReference Vertex")) {
      var kinds = pair.split(" ");
      assertTrue(isA(kinds[0], kinds[1]), pair);
    }
    // The documented exceptions (profile-milestone-4.md, 4c decisions).
    assertFalse(isA("Port", "Property"));
    assertFalse(isA("Deployment", "Dependency"));
  }

  @Test
  void anEnumerationOwnsOrderedLiterals() {
    var color = UUID.randomUUID();
    assertEquals(
        List.of(),
        codes(
            b ->
                b.add(color, DOMAIN, "Enumeration", "name", "Color")
                    .add(UUID.randomUUID(), color, "EnumerationLiteral", "name", "red", FIRST)
                    .add(UUID.randomUUID(), color, "EnumerationLiteral", "name", "green", SECOND)));
  }

  @Test
  void aLiteralBelongsToAnEnumerationAndItsClassifierIsDerived() {
    assertEquals(
        List.of("LITERAL_OUTSIDE_ENUMERATION"),
        codes(b -> b.add(UUID.randomUUID(), DOMAIN, "EnumerationLiteral", "name", "stray", FIRST)));
    var color = UUID.randomUUID();
    assertEquals(
        List.of("DERIVED_STORED"),
        codes(
            b ->
                b.add(color, DOMAIN, "Enumeration", "name", "Color")
                    .add(
                        UUID.randomUUID(),
                        color,
                        "EnumerationLiteral",
                        "name",
                        "red",
                        "classifier",
                        ORDER,
                        FIRST)));
  }

  @Test
  void literalClassifiersAreReadByRulesAndUmlHelpers() {
    var model = UUID.randomUUID();
    var enumeration = UUID.randomUUID();
    var literal = UUID.randomUUID();
    var general = UUID.randomUUID();
    var attribute = UUID.randomUUID();
    var unrelated = UUID.randomUUID();
    var otherAttribute = UUID.randomUUID();
    var slot = UUID.randomUUID();
    var b =
        UmlModels.create(model, "Literals")
            .add(general, model, "DataType", "name", "Base")
            .add(attribute, general, "Property", "name", "value", FIRST)
            .add(enumeration, model, "Enumeration", "name", "Color")
            .add(UUID.randomUUID(), enumeration, "Generalization", "general", general)
            .add(literal, enumeration, "EnumerationLiteral", "name", "red", FIRST)
            .add(unrelated, model, "Class", "name", "Unrelated")
            .add(otherAttribute, unrelated, "Property", "name", "other", FIRST)
            .add(slot, literal, "Slot", "definingFeature", attribute)
            .add(UUID.randomUUID(), slot, "LiteralInteger", "value", 42, FIRST);
    var snapshot = b.build();
    var env = snapshot.environment();
    var item = snapshot.item(literal).orElseThrow();
    assertTrue(env.property(item.stereotype(), "classifier").orElseThrow().derived());
    assertEquals(
        Optional.of(new Many(List.of(new Ref(enumeration)))),
        env.value(snapshot, item, "classifier"));
    assertFalse(item.values().containsKey("classifier"));
    var uml = Uml.of(env, snapshot);
    assertEquals(List.of(enumeration), uml.classifiers(item));
    assertTrue(uml.fits(literal, general));
    assertFalse(uml.fits(literal, unrelated));
    assertEquals(List.of(), UmlFamilyRulesTest.codes(UmlValidationTest.findings(snapshot)));
    assertEquals(
        List.of("SLOT_FEATURE_NOT_IN_CLASSIFIER"),
        UmlFamilyRulesTest.codes(
            UmlValidationTest.findings(
                b.add(slot, literal, "Slot", "definingFeature", otherAttribute).build())));
  }

  @Test
  void stereotypesStayInProfiles() {
    assertEquals(
        List.of("STEREOTYPE_OUTSIDE_PROFILE"),
        codes(b -> b.add(UUID.randomUUID(), DOMAIN, "Stereotype", "name", "Stray")));
  }

  @Test
  void dataTypesGeneralizeDataTypesOnly() {
    var money = UUID.randomUUID();
    var amount = UUID.randomUUID();
    assertEquals(
        List.of(),
        codes(
            b ->
                b.add(money, DOMAIN, "DataType", "name", "Money")
                    .add(amount, DOMAIN, "Enumeration", "name", "Currency")
                    .add(UUID.randomUUID(), amount, "Generalization", "general", money)
                    .add(UUID.randomUUID(), money, "Generalization", "general", ADDRESS)));
    assertEquals(
        List.of("INVALID_GENERALIZATION"),
        codes(
            b ->
                b.add(money, DOMAIN, "DataType", "name", "Money")
                    .add(UUID.randomUUID(), money, "Generalization", "general", ORDER)));
  }

  @Test
  void anAssociationEndMayBeTypedByADataType() {
    assertEquals(
        List.of(),
        codes(
            b ->
                b.association(
                    UUID.randomUUID(),
                    ORDER,
                    "shipTo",
                    end(UUID.randomUUID()),
                    end(UUID.randomUUID()).type(ADDRESS))));
  }
}
