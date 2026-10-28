package dev.architect.profile.uml;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.OrderKey;
import dev.architect.model.generic.Item;
import dev.architect.model.generic.Value;
import dev.architect.model.generic.Value.*;
import dev.architect.profiles.model.Snapshot;
import dev.architect.testkit.Ids;
import java.util.*;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.Test;

/**
 * Milestone 4c evidence for UML clause 9 and the templates of clause 7.3: classifier and feature
 * flags, redefinition and subsetting, return parameters and parameter sets, generalization sets,
 * substitutions, templates and objects of several classifiers. The flags show as UML property
 * strings in signatures; the clause's constraints are rules or checks; its queries are {@link
 * UmlClassification}.
 */
class UmlClassificationTest {
  static final OrderKey FIRST = UmlMetamodelTest.FIRST;
  static final OrderKey SECOND = UmlMetamodelTest.SECOND;
  static final OrderKey THIRD = OrderKey.between(SECOND, null);
  static final UUID MODEL = Ids.of("classification:model");

  private static UUID id(String label) {
    return Ids.of("classification:" + label);
  }

  /**
   * Shape ← Circle, with attributes and an operation; a template List&lt;T&gt; bound by IntList; an
   * object of two classifiers.
   */
  static UmlModels base() {
    return UmlModels.create(MODEL, "Classification")
        .add(id("integer"), MODEL, "PrimitiveType", "name", "Integer")
        .add(id("string"), MODEL, "PrimitiveType", "name", "String")
        .add(id("shape"), MODEL, "Class", "name", "Shape", "isAbstract", true)
        .add(id("area"), id("shape"), "Property", FIRST, "name", "area", "type", id("integer"))
        .add(
            id("secret"),
            id("shape"),
            "Property",
            SECOND,
            "name",
            "secret",
            "visibility",
            "private")
        .add(id("find"), id("shape"), "Operation", FIRST, "name", "find", "isQuery", true)
        .add(id("key"), id("find"), "Parameter", FIRST, "name", "key", "type", id("string"))
        .add(
            id("result"),
            id("find"),
            "Parameter",
            SECOND,
            "direction",
            "return",
            "type",
            id("shape"),
            "multiplicity",
            "0..1")
        .add(id("circle"), MODEL, "Class", "name", "Circle")
        .add(id("circle-shape"), id("circle"), "Generalization", "general", id("shape"))
        .add(id("radius"), id("circle"), "Property", FIRST, "name", "radius", "type", id("integer"))
        .add(id("named"), MODEL, "Interface", "name", "Named")
        .add(id("o"), MODEL, "InstanceSpecification", "name", "c", "classifier", classifiers())
        .add(id("o-radius"), id("o"), "Slot", "definingFeature", id("radius"))
        .add(id("list"), MODEL, "Class", "name", "List")
        .add(id("list-sig"), id("list"), "RedefinableTemplateSignature")
        .add(
            id("list-t"),
            id("list-sig"),
            "ClassifierTemplateParameter",
            FIRST,
            "parameteredElement",
            id("t"),
            "allowSubstitutable",
            false)
        .part(id("t"), id("list-t"), "ownedParameteredElement", "Class", "name", "T")
        .add(id("int-list"), MODEL, "Class", "name", "IntList")
        .add(id("bind"), id("int-list"), "TemplateBinding", "signature", id("list-sig"))
        .add(
            id("bind-t"),
            id("bind"),
            "TemplateParameterSubstitution",
            "formal",
            id("list-t"),
            "actual",
            id("integer"));
  }

  private static List<UUID> classifiers() {
    return List.of(id("circle"), id("named"));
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

  static Item item(Snapshot s, String label) {
    return s.item(id(label)).orElseThrow();
  }

  static List<UUID> ids(Collection<Item> items) {
    return items.stream().map(Item::id).toList();
  }

  @Test
  void theBaseModelHasNoFindings() {
    assertEquals(List.of(), codes(base().build()));
  }

  @Test
  void signaturesShowFlagsReturnParametersAndPropertyStrings() {
    var s =
        base()
            .add(
                id("names"),
                id("circle"),
                "Property",
                SECOND,
                "name",
                "names",
                "type",
                id("string"),
                "multiplicity",
                "0..*",
                "isDerived",
                true,
                "isReadOnly",
                true,
                "isOrdered",
                true,
                "isUnique",
                false,
                "subsettedProperty",
                List.of(id("area")))
            .add(
                id("items"),
                id("find"),
                "Parameter",
                THIRD,
                "name",
                "items",
                "direction",
                "out",
                "multiplicity",
                "0..*",
                "isStream",
                true)
            .build();
    assertEquals(
        new Text("+ /names : String [0..*] {readOnly, subsets area, ordered, nonunique}"),
        value(s, "names", "signature"));
    assertEquals(
        new Text("+ find(key : String, out items [0..*] {stream}) : Shape [0..1] {query}"),
        value(s, "find", "signature"));
    assertEquals(new Ref(id("shape")), value(s, "find", "type"));
    var c = UmlClassification.of(Uml.of(s.environment(), s));
    assertEquals(id("result"), c.returnResult(item(s, "find")).id());
    assertEquals(List.of(id("key")), ids(c.inputParameters(item(s, "find"))));
    assertEquals(List.of(id("result"), id("items")), ids(c.outputParameters(item(s, "find"))));
  }

  @Test
  void multiplicityQueriesReadTheNativeBounds() {
    var s = base().build();
    var area = item(s, "area");
    var result = item(s, "result");
    assertArrayEquals(new int[] {1, 1}, UmlClassification.bounds(area));
    assertEquals(0, UmlClassification.lower(result));
    assertEquals(1, UmlClassification.upper(result));
    assertFalse(UmlClassification.isMultivalued(result));
    assertTrue(UmlClassification.is(result, 0, 1));
    assertTrue(UmlClassification.includesMultiplicity(result, area));
    assertFalse(UmlClassification.includesMultiplicity(area, result));
    assertTrue(UmlClassification.compatibleWith(area, result));
    assertFalse(UmlClassification.compatibleWith(result, area));
  }

  @Test
  void classifiersInheritVisibleMembersAndConform() {
    var s =
        base()
            .add(
                id("area2"),
                id("circle"),
                "Property",
                SECOND,
                "name",
                "area",
                "type",
                id("integer"),
                "redefinedProperty",
                List.of(id("area")))
            .add(id("circle-named"), id("circle"), "InterfaceRealization", "contract", id("named"))
            .build();
    var c = UmlClassification.of(Uml.of(s.environment(), s));
    var circle = id("circle");
    assertEquals(List.of(id("shape")), c.parents(circle));
    assertEquals(Set.of(id("shape")), c.allParents(circle));
    assertTrue(c.conformsTo(circle, id("shape")));
    assertFalse(c.conformsTo(id("shape"), circle));
    // secret is private and area is redefined by area2: only find is inherited.
    assertEquals(List.of(id("find")), ids(c.inheritedMembers(circle)));
    assertEquals(List.of(id("radius"), id("area2"), id("find")), ids(c.allFeatures(circle)));
    assertEquals(
        List.of(id("radius"), id("area2"), id("area"), id("secret")), ids(c.allAttributes(circle)));
    assertEquals(Set.of(id("named")), c.allRealizedInterfaces(circle));
    assertEquals(Set.of(id("named")), c.directlyRealizedInterfaces(circle));
    assertEquals(Set.of(), c.allUsedInterfaces(circle));
    assertEquals(List.of(id("area")), c.redefinedElements(item(s, "area2")));
    assertEquals(id("circle"), c.redefinitionContext(item(s, "area2")).id());
    assertTrue(c.isRedefinitionContextValid(item(s, "area2"), item(s, "area")));
    assertTrue(c.isConsistentWith(item(s, "area"), item(s, "area2")));
    assertTrue(c.isAttribute(item(s, "area")));
    assertEquals(List.of(id("shape")), c.subsettingContext(item(s, "area")));
    assertTrue(c.isDistinguishableFrom(item(s, "area"), item(s, "radius")));
    assertFalse(c.isDistinguishableFrom(item(s, "area"), item(s, "area2")));
    assertEquals(List.of(), codes(s));
    assertEquals(new Text("+ area : Integer {redefines area}"), value(s, "area2", "signature"));
  }

  @Test
  void redefinitionAndSubsettingAreChecked() {
    var leaf =
        added(
            b ->
                b.add(
                        id("area"),
                        id("shape"),
                        "Property",
                        FIRST,
                        "name",
                        "area",
                        "type",
                        id("integer"),
                        "isLeaf",
                        true)
                    .add(
                        id("area2"),
                        id("circle"),
                        "Property",
                        SECOND,
                        "name",
                        "area",
                        "type",
                        id("string"),
                        "multiplicity",
                        "0..*",
                        "redefinedProperty",
                        List.of(id("area"))));
    assertEquals(List.of("REDEFINED_LEAF", "REDEFINITION_INCONSISTENT"), leaf);
    assertEquals(
        List.of("REDEFINITION_OUT_OF_CONTEXT"),
        added(
            b ->
                b.add(
                    id("radius"),
                    id("circle"),
                    "Property",
                    FIRST,
                    "name",
                    "radius",
                    "type",
                    id("integer"),
                    "redefinedProperty",
                    List.of(id("radius")))));
    assertEquals(
        List.of("SUBSETTING_INCONSISTENT"),
        added(
            b ->
                b.add(
                    id("many"),
                    id("circle"),
                    "Property",
                    SECOND,
                    "name",
                    "many",
                    "type",
                    id("integer"),
                    "multiplicity",
                    "0..*",
                    "subsettedProperty",
                    List.of(id("area")))));
    assertEquals(
        List.of("SUBSETTED_PROPERTY_NAME", "SUBSETTING_OUT_OF_CONTEXT"),
        added(
            b ->
                b.add(
                    id("radius2"),
                    id("shape"),
                    "Property",
                    THIRD,
                    "name",
                    "radius",
                    "type",
                    id("integer"),
                    "subsettedProperty",
                    List.of(id("radius")))));
    assertEquals(
        List.of("FINAL_GENERAL"),
        added(
            b ->
                b.add(
                    id("shape"),
                    MODEL,
                    "Class",
                    "name",
                    "Shape",
                    "isAbstract",
                    true,
                    "isFinalSpecialization",
                    true)));
    assertEquals(
        List.of("DERIVED_UNION_NOT_DERIVED", "DERIVED_UNION_NOT_READ_ONLY"),
        added(
            b ->
                b.add(
                    id("radius"),
                    id("circle"),
                    "Property",
                    FIRST,
                    "name",
                    "radius",
                    "isDerivedUnion",
                    true)));
  }

  @Test
  void operationsAndParametersFollowTheirRules() {
    assertEquals(
        List.of("MULTIPLE_RETURN_PARAMETERS"),
        added(b -> b.add(id("result2"), id("find"), "Parameter", THIRD, "direction", "return")));
    assertEquals(
        List.of("BODY_CONDITION_WITHOUT_QUERY"),
        added(
            b ->
                b.add(id("find"), id("shape"), "Operation", FIRST, "name", "find")
                    .part(id("body"), id("find"), "bodyCondition", "Constraint")
                    .add(id("body-spec"), id("body"), "LiteralBoolean", FIRST, "value", true)));
    assertEquals(
        List.of("PARAMETER_NAME_REQUIRED"),
        added(b -> b.add(id("key"), id("find"), "Parameter", FIRST, "type", id("string"))));
    assertEquals(
        List.of("PARAMETER_EFFECT_DIRECTION"),
        added(
            b ->
                b.add(
                    id("key"),
                    id("find"),
                    "Parameter",
                    FIRST,
                    "name",
                    "key",
                    "type",
                    id("shape"),
                    "effect",
                    "create")));
    assertEquals(
        List.of(
            "EXCEPTION_INPUT_PARAMETER",
            "PARAMETER_EFFECT_ON_DATA_TYPE",
            "STREAMING_EXCEPTION_PARAMETER"),
        added(
            b ->
                b.add(
                    id("key"),
                    id("find"),
                    "Parameter",
                    FIRST,
                    "name",
                    "key",
                    "type",
                    id("string"),
                    "effect",
                    "read",
                    "isException",
                    true,
                    "isStream",
                    true)));
  }

  @Test
  void parameterSetsGroupTheirFeaturesParameters() {
    UnaryOperator<UmlModels> sets =
        b ->
            b.add(id("extra"), id("find"), "Parameter", THIRD, "name", "extra", "isStream", true)
                .add(
                    id("set1"),
                    id("find"),
                    "ParameterSet",
                    "name",
                    "one",
                    "parameter",
                    List.of(id("key")));
    assertEquals(List.of(), added(sets));
    assertEquals(
        List.of("PARAMETER_SET_STREAMING"),
        added(
            b -> sets.apply(b).add(id("extra"), id("find"), "Parameter", THIRD, "name", "extra")));
    assertEquals(
        List.of("DUPLICATE_PARAMETER_SET", "DUPLICATE_PARAMETER_SET"),
        added(
            b ->
                sets.apply(b)
                    .add(
                        id("set2"),
                        id("find"),
                        "ParameterSet",
                        "name",
                        "two",
                        "parameter",
                        List.of(id("key")))));
    assertEquals(
        List.of("PARAMETER_SET_OF_OTHER_FEATURE"),
        added(
            b ->
                sets.apply(b)
                    .add(id("grow"), id("circle"), "Operation", FIRST, "name", "grow")
                    .add(id("by"), id("grow"), "Parameter", FIRST, "name", "by")
                    .add(
                        id("set1"),
                        id("find"),
                        "ParameterSet",
                        "name",
                        "one",
                        "parameter",
                        List.of(id("key"), id("by")))));
  }

  @Test
  void generalizationSetsShareOneGeneralAndTheirPowertypeStaysOutside() {
    UnaryOperator<UmlModels> set =
        b ->
            b.add(id("square"), MODEL, "Class", "name", "Square")
                .add(id("square-shape"), id("square"), "Generalization", "general", id("shape"))
                .add(
                    id("set"),
                    MODEL,
                    "GeneralizationSet",
                    "name",
                    "form",
                    "isCovering",
                    true,
                    "isDisjoint",
                    true,
                    "generalization",
                    List.of(id("circle-shape"), id("square-shape")));
    assertEquals(List.of(), added(set));
    assertEquals(
        List.of("GENERALIZATION_SET_GENERALS"),
        added(
            b ->
                set.apply(b)
                    .add(
                        id("square-shape"),
                        id("square"),
                        "Generalization",
                        "general",
                        id("circle"))));
    assertEquals(
        List.of("POWERTYPE_IN_GENERALIZATION_SET"),
        added(
            b ->
                set.apply(b)
                    .add(
                        id("set"),
                        MODEL,
                        "GeneralizationSet",
                        "name",
                        "form",
                        "powertype",
                        id("square"),
                        "generalization",
                        List.of(id("circle-shape"), id("square-shape")))));
  }

  @Test
  void substitutionsAndAbstractionsAreDependencies() {
    var s =
        base()
            .add(id("sub"), id("circle"), "Substitution", "supplier", id("shape"))
            .add(id("abs"), id("circle"), "Abstraction", "supplier", id("shape"))
            .add(id("real"), id("circle"), "Realization", "supplier", id("named"))
            .build();
    assertEquals(List.of(), codes(s));
    assertEquals(new Text("«substitute»"), value(s, "sub", "label"));
    assertEquals(new Text("«abstraction»"), value(s, "abs", "label"));
    assertNull(value(s, "real", "label"));
    var c = UmlClassification.of(Uml.of(s.environment(), s));
    assertTrue(c.isSubstitutableFor(id("circle"), id("shape")));
    assertFalse(c.isSubstitutableFor(id("shape"), id("circle")));
  }

  @Test
  void templatesBindTheirParameters() {
    var s = base().build();
    assertEquals(new Text("T"), value(s, "list-t", "label"));
    assertEquals(new Text("«bind» <T -> Integer>"), value(s, "bind", "label"));
    assertEquals(new Ref(id("list")), value(s, "list-sig", "classifier"));
    var c = UmlClassification.of(Uml.of(s.environment(), s));
    assertTrue(c.isTemplate(item(s, "list")));
    assertFalse(c.isTemplate(item(s, "int-list")));
    assertTrue(c.isTemplateParameter(item(s, "t")));
    assertEquals(id("list-t"), c.templateParameter(item(s, "t")).id());
    assertEquals(List.of(id("list-t")), ids(c.signatureParameters(item(s, "list-sig"))));
    assertTrue(ids(c.parameterableElements(item(s, "list"))).contains(id("t")));
    assertTrue(c.isCompatibleWith(item(s, "integer"), item(s, "t")));
    assertFalse(c.isCompatibleWith(item(s, "find"), item(s, "t")));
  }

  @Test
  void templateRulesAndChecks() {
    assertEquals(
        List.of("DUPLICATE_TEMPLATE_PARAMETER", "TEMPLATE_PARAMETER_ELEMENT_OUTSIDE"),
        added(
            b ->
                b.add(
                    id("list-u"),
                    id("list-sig"),
                    "ClassifierTemplateParameter",
                    SECOND,
                    "parameteredElement",
                    id("t"),
                    "allowSubstitutable",
                    false)));
    assertEquals(
        List.of(
            "PARAMETERED_CLASSIFIER_WITH_FEATURES",
            "TEMPLATE_PARAMETER_ELEMENT_OUTSIDE",
            "TEMPLATE_PARAMETER_OWNED_ELEMENT"),
        added(
            b ->
                b.add(
                    id("list-t"),
                    id("list-sig"),
                    "ClassifierTemplateParameter",
                    FIRST,
                    "parameteredElement",
                    id("circle"),
                    "allowSubstitutable",
                    false)));
    assertEquals(
        List.of("DUPLICATE_TEMPLATE_SUBSTITUTION"),
        added(
            b ->
                b.add(
                    id("bind-t2"),
                    id("bind"),
                    "TemplateParameterSubstitution",
                    "formal",
                    id("list-t"),
                    "actual",
                    id("string"))));
    assertEquals(
        List.of("CLASSIFIER_ARGUMENT_NOT_CLASSIFIER", "TEMPLATE_ARGUMENT_INCOMPATIBLE"),
        added(
            b ->
                b.add(
                    id("bind-t"),
                    id("bind"),
                    "TemplateParameterSubstitution",
                    "formal",
                    id("list-t"),
                    "actual",
                    id("find"))));
    assertEquals(
        List.of("ABSTRACT_CLASSIFIER_ARGUMENT"),
        added(
            b ->
                b.add(
                    id("bind-t"),
                    id("bind"),
                    "TemplateParameterSubstitution",
                    "formal",
                    id("list-t"),
                    "actual",
                    id("shape"))));
    assertEquals(
        List.of("SUBSTITUTABLE_WITHOUT_CONSTRAINT"),
        added(
            b ->
                b.add(
                    id("list-t"),
                    id("list-sig"),
                    "ClassifierTemplateParameter",
                    FIRST,
                    "parameteredElement",
                    id("t"))));
    assertEquals(
        List.of("CLASSIFIER_ARGUMENT_NOT_CONSTRAINED", "CLASSIFIER_ARGUMENT_NOT_CONSTRAINED"),
        added(
            b ->
                b.add(
                    id("list-t"),
                    id("list-sig"),
                    "ClassifierTemplateParameter",
                    FIRST,
                    "parameteredElement",
                    id("t"),
                    "allowSubstitutable",
                    false,
                    "constrainingClassifier",
                    List.of(id("shape")))));
    assertEquals(
        List.of("PARAMETERED_CLASSIFIER_WITH_FEATURES"),
        added(b -> b.add(id("t-x"), id("t"), "Property", FIRST, "name", "x")));
    assertEquals(
        List.of("TEMPLATE_SUBSTITUTION_FORMAL"),
        added(
            b ->
                b.add(id("circle-sig"), id("circle"), "RedefinableTemplateSignature")
                    .add(
                        id("bind"),
                        id("int-list"),
                        "TemplateBinding",
                        "signature",
                        id("circle-sig"))));
    assertEquals(
        List.of("EXTENDED_SIGNATURE_MISSING"),
        added(
            b ->
                b.add(id("list-shape"), id("list"), "Generalization", "general", id("shape"))
                    .add(id("shape-sig"), id("shape"), "RedefinableTemplateSignature")));
    assertEquals(
        List.of("CLASSIFIER_SIGNATURE_NOT_REDEFINABLE"),
        added(b -> b.add(id("circle-sig"), id("circle"), "TemplateSignature")));
  }

  @Test
  void operationTemplateParametersMatchTheirDefaultsSignature() {
    UnaryOperator<UmlModels> template =
        b ->
            b.add(id("op-sig"), id("find"), "TemplateSignature")
                .add(id("op-x"), id("circle"), "Operation", SECOND, "name", "x")
                .add(
                    id("op-tp"),
                    id("op-sig"),
                    "OperationTemplateParameter",
                    FIRST,
                    "parameteredElement",
                    id("op-x"),
                    "default",
                    id("find"));
    assertEquals(
        List.of("OPERATION_DEFAULT_SIGNATURE", "TEMPLATE_PARAMETER_ELEMENT_OUTSIDE"),
        added(template));
  }

  @Test
  void objectsHaveSeveralClassifiers() {
    var s =
        base()
            .add(
                id("lifeline-int"),
                id("interaction"),
                "Lifeline",
                "instance",
                id("o"),
                "type",
                id("list"))
            .add(id("interaction"), MODEL, "Interaction", "name", "I")
            .build();
    assertEquals(new Text("c : Circle, Named"), value(s, "o", "label"));
    var uml = Uml.of(s.environment(), s);
    assertEquals(classifiers(), uml.classifiers(item(s, "o")));
    assertTrue(uml.fits(id("o"), id("shape")));
    assertTrue(uml.fits(id("o"), id("named")));
    assertFalse(uml.fits(id("o"), id("integer")));
    assertEquals(List.of("LIFELINE_TYPE_MISMATCH"), codes(s));
    assertEquals(
        List.of("SLOT_FEATURE_NOT_IN_CLASSIFIER"),
        added(
            b ->
                b.add(id("other"), MODEL, "Class", "name", "Other")
                    .add(id("other-p"), id("other"), "Property", FIRST, "name", "p")
                    .add(id("o-radius"), id("o"), "Slot", "definingFeature", id("other-p"))));
    assertEquals(
        List.of("DUPLICATE_SLOT", "DUPLICATE_SLOT"),
        added(b -> b.add(id("o-radius2"), id("o"), "Slot", "definingFeature", id("radius"))));
  }
}
