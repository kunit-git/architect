package dev.architect.profile.uml;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.OrderKey;
import dev.architect.model.generic.Value;
import dev.architect.model.generic.Value.*;
import dev.architect.profiles.model.Snapshot;
import dev.architect.testkit.Ids;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.*;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.Test;

/**
 * Milestone 4c evidence for UML clauses 7 and 8: comments, constraints, value specifications and
 * observations are items. Default values, slot values, guards and conditions are value
 * specifications or constraints their owner holds in a containment role, with the role's
 * multiplicity; labels show them in UML notation; the clauses' constraints are rules or checks.
 */
class UmlValuesTest {
  static final OrderKey FIRST = UmlMetamodelTest.FIRST;
  static final OrderKey SECOND = UmlMetamodelTest.SECOND;
  static final UUID MODEL = Ids.of("values:model");

  private static UUID id(String label) {
    return Ids.of("values:" + label);
  }

  /** A class with a typed attribute, an object with a slot for it, and a small state machine. */
  static UmlModels base() {
    return UmlModels.create(MODEL, "Values")
        .add(id("integer"), MODEL, "PrimitiveType", "name", "Integer")
        .add(id("order"), MODEL, "Class", "name", "Order")
        .add(id("total"), id("order"), "Property", "name", "total", "type", id("integer"), FIRST)
        .add(
            id("o1"),
            MODEL,
            "InstanceSpecification",
            "name",
            "o1",
            "classifier",
            List.of(id("order")))
        .add(id("slot"), id("o1"), "Slot", "definingFeature", id("total"))
        .add(id("machine"), MODEL, "StateMachine", "name", "M")
        .add(id("region"), id("machine"), "Region")
        .add(id("a"), id("region"), "State", "name", "A")
        .add(id("b"), id("region"), "State", "name", "B")
        .add(id("t"), id("a"), "Transition", "target", id("b"))
        .add(id("activity"), MODEL, "Activity", "name", "Work")
        .add(id("start"), id("activity"), "InitialNode")
        .add(id("stop"), id("activity"), "ActivityFinalNode")
        .add(id("flow"), id("start"), "ControlFlow", "target", id("stop"));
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

  static Value label(Snapshot s, String item) {
    var i = s.item(id(item)).orElseThrow();
    return s.environment().value(s, i, "label").orElse(null);
  }

  static Value signature(Snapshot s, String item) {
    var i = s.item(id(item)).orElseThrow();
    return s.environment().value(s, i, "signature").orElse(null);
  }

  static Many bodies(String... texts) {
    return new Many(Arrays.stream(texts).map(t -> (Value) new Text(t)).toList());
  }

  @Test
  void theBaseModelHasNoFindings() {
    assertEquals(List.of(), codes(base().build()));
  }

  @Test
  void defaultValuesSlotValuesGuardsAndConditionsAreOwnedValueSpecifications() {
    var s =
        base()
            .add(id("total-default"), id("total"), "LiteralInteger", FIRST, "value", 0)
            .add(id("v1"), id("slot"), "LiteralInteger", FIRST, "value", 2)
            .add(id("v2"), id("slot"), "OpaqueExpression", SECOND, "body", bodies("x + 1"))
            .part(id("t-guard"), id("t"), "guard", "Constraint")
            .add(id("t-guard-spec"), id("t-guard"), "OpaqueExpression", FIRST, "body", bodies("ok"))
            .part(id("flow-guard"), id("flow"), "guard", "LiteralBoolean", FIRST, "value", true)
            .part(
                id("flow-weight"),
                id("flow"),
                "weight",
                "LiteralUnlimitedNatural",
                FIRST,
                "value",
                "*")
            .build();
    assertEquals(List.of(), codes(s));
    assertEquals(new Text("+ total : Integer = 0"), signature(s, "total"));
    assertEquals(new Text("total = 2, x + 1"), signature(s, "slot"));
    assertEquals(new Text("[ok]"), label(s, "t"));
    assertEquals(new Text("{ok}"), label(s, "t-guard"));
    assertEquals(new Text("[true]"), label(s, "flow"));
    assertEquals(new Text("*"), label(s, "flow-weight"));

    var uml = Uml.of(s.environment(), s);
    var t = s.item(id("t")).orElseThrow();
    assertEquals(id("t-guard"), uml.part(t, "guard").id());
    assertEquals(
        List.of(id("v1"), id("v2")),
        uml.parts(s.item(id("slot")).orElseThrow(), "values").stream().map(i -> i.id()).toList());
  }

  @Test
  void rolesHoldAtMostWhatUmlAllows() {
    assertEquals(
        List.of("TOO_MANY_CHILDREN"),
        added(
            b ->
                b.add(id("d1"), id("total"), "LiteralInteger", FIRST, "value", 0)
                    .add(id("d2"), id("total"), "LiteralInteger", SECOND, "value", 1)));
    assertEquals(
        List.of("MISSING_CHILD"),
        added(b -> b.add(id("c"), MODEL, "Constraint", "name", "c")),
        "a constraint has one specification; missing it is semantic, so it can be created first");
    assertEquals(
        List.of("OWNER_ROLE_REQUIRED"),
        added(
            b ->
                b.add(id("g"), id("t"), "Constraint")
                    .add(id("gs"), id("g"), "LiteralBoolean", FIRST, "value", true)),
        "a transition holds constraints as its guard or its owned rules");
  }

  @Test
  void valueSpecificationsShowTheirUmlNotation() {
    var s =
        base()
            .add(id("b"), MODEL, "LiteralBoolean", FIRST, "value", false)
            .add(id("i"), MODEL, "LiteralInteger", FIRST, "value", -3)
            .add(id("r"), MODEL, "LiteralReal", FIRST, "value", new BigDecimal("1.50"))
            .add(id("s"), MODEL, "LiteralString", FIRST, "value", "hi")
            .add(id("u"), MODEL, "LiteralUnlimitedNatural", FIRST, "value", "*")
            .add(id("n"), MODEL, "LiteralNull", FIRST)
            .add(id("o"), MODEL, "OpaqueExpression", FIRST, "body", bodies("a < b", "a.lt(b)"))
            .add(id("e"), MODEL, "Expression", FIRST, "symbol", "max")
            .add(id("e1"), id("e"), "LiteralInteger", FIRST, "value", 1)
            .add(id("e2"), id("e"), "LiteralInteger", SECOND, "value", 2)
            .part(id("se"), MODEL, "packagedElements", "StringExpression", FIRST)
            .add(id("se1"), id("se"), "LiteralString", FIRST, "value", "ab")
            .add(id("se2"), id("se"), "LiteralString", SECOND, "value", "cd")
            .add(id("iv"), MODEL, "Interval", FIRST, "min", id("i"), "max", id("u"))
            .add(id("obs"), MODEL, "DurationObservation", "name", "d", "event", List.of(id("a")))
            .add(id("dur"), MODEL, "Duration", FIRST, "observation", List.of(id("obs")))
            .add(id("c"), MODEL, "Constraint", "name", "inv")
            .add(id("c-spec"), id("c"), "OpaqueExpression", FIRST, "body", bodies("total >= 0"))
            .build();
    assertEquals(new Text("false"), label(s, "b"));
    assertEquals(new Text("-3"), label(s, "i"));
    assertEquals(new Text("1.50"), label(s, "r"));
    assertEquals(new Text("\"hi\""), label(s, "s"));
    assertEquals(new Text("*"), label(s, "u"));
    assertEquals(new Text("null"), label(s, "n"));
    assertEquals(new Text("a < b"), label(s, "o"), "the first body");
    assertEquals(new Text("max(1, 2)"), label(s, "e"));
    assertEquals(new Text("abcd"), label(s, "se"));
    assertEquals(new Text("-3..*"), label(s, "iv"));
    assertEquals(new Text("d"), label(s, "dur"));
    assertEquals(new Text("{inv: total >= 0}"), label(s, "c"));
    var c = s.item(id("c")).orElseThrow();
    assertEquals(Optional.of(new Ref(MODEL)), s.environment().value(s, c, "context"));
  }

  @Test
  void theValueSpecificationQueriesAnswerForTheirKinds() {
    var s =
        base()
            .add(id("i"), MODEL, "LiteralInteger", FIRST, "value", 7)
            .add(id("u"), MODEL, "LiteralUnlimitedNatural", FIRST, "value", "*")
            .add(id("o"), MODEL, "OpaqueExpression", FIRST, "body", bodies("x"))
            .part(id("outer"), MODEL, "packagedElements", "StringExpression", FIRST)
            .part(id("inner"), id("outer"), "subExpressions", "StringExpression", FIRST)
            .add(id("inner-1"), id("inner"), "LiteralString", FIRST, "value", "x")
            .build();
    var uml = Uml.of(s.environment(), s);
    var i = s.item(id("i")).orElseThrow();
    var u = s.item(id("u")).orElseThrow();
    var o = s.item(id("o")).orElseThrow();
    assertEquals(Optional.of(BigInteger.valueOf(7)), UmlValues.integerValue(i));
    assertEquals(Optional.empty(), UmlValues.integerValue(o));
    assertEquals(Optional.of(BigInteger.ONE.negate()), UmlValues.unlimitedValue(u));
    assertTrue(UmlValues.isComputable(uml, i));
    assertFalse(UmlValues.isComputable(uml, o));
    assertFalse(UmlValues.isNull(i));
    assertEquals(Optional.of("x"), UmlValues.stringValue(uml, s.item(id("outer")).orElseThrow()));
    var inner = s.item(id("inner")).orElseThrow();
    assertEquals(
        Optional.of(new Ref(id("outer"))), s.environment().value(s, inner, "owningExpression"));
  }

  @Test
  void textIsParsedIntoTheValueSpecificationItStandsFor() {
    record Case(String text, String type, String kind, Value value) {}
    for (var c :
        List.of(
            new Case("true", null, "LiteralBoolean", new Bool(true)),
            new Case("12", null, "LiteralInteger", Int.of(12)),
            new Case("12", "Real", "LiteralReal", new Decimal(new BigDecimal("12"))),
            new Case("1.50", null, "LiteralReal", new Decimal(new BigDecimal("1.50"))),
            new Case("\"x\"", null, "LiteralString", new Text("x")),
            new Case("12", "String", "LiteralString", new Text("12")),
            new Case("*", "UnlimitedNatural", "LiteralUnlimitedNatural", new Text("*")),
            new Case("null", null, "LiteralNull", null),
            new Case("total > 0", null, "OpaqueExpression", bodies("total > 0")),
            new Case("true", "Integer", "OpaqueExpression", bodies("true")),
            new Case("12", "Decimal", "LiteralInteger", Int.of(12)))) {
      var spec = UmlValues.parse(c.text(), c.type());
      assertEquals(c.kind(), spec.kind(), c.toString());
      var key = c.kind().equals("OpaqueExpression") ? "body" : "value";
      assertEquals(c.value(), spec.values().get(key), c.toString());
    }
  }

  @Test
  void theClauseConstraintsAreRulesAndChecks() {
    assertEquals(
        List.of("CONSTRAINT_APPLIED_TO_SELF"),
        added(
            b ->
                b.add(id("c"), MODEL, "Constraint", "constrainedElement", List.of(id("c")))
                    .add(id("cs"), id("c"), "LiteralBoolean", FIRST, "value", true)));
    assertEquals(
        List.of("CONSTRAINT_NOT_BOOLEAN"),
        added(
            b ->
                b.add(id("c"), MODEL, "Constraint")
                    .add(id("cs"), id("c"), "LiteralInteger", FIRST, "value", 1)));
    assertEquals(
        List.of("OPAQUE_EXPRESSION_LANGUAGES"),
        added(
            b ->
                b.add(
                    id("o"),
                    MODEL,
                    "OpaqueExpression",
                    FIRST,
                    "body",
                    bodies("a", "b"),
                    "language",
                    List.of("OCL"))));
    assertEquals(
        List.of("STRING_EXPRESSION_OPERANDS"),
        added(
            b ->
                b.part(id("se"), MODEL, "packagedElements", "StringExpression", FIRST)
                    .add(id("se1"), id("se"), "LiteralInteger", FIRST, "value", 1)));
    assertEquals(
        List.of("STRING_EXPRESSION_SUBEXPRESSIONS"),
        added(
            b ->
                b.part(id("se"), MODEL, "packagedElements", "StringExpression", FIRST)
                    .add(id("se1"), id("se"), "LiteralString", FIRST, "value", "a")
                    .part(id("se2"), id("se"), "subExpressions", "StringExpression", SECOND)));
    assertEquals(
        List.of("DURATION_WITHOUT_OBSERVATION", "TIME_EXPRESSION_WITHOUT_OBSERVATION"),
        added(
            b ->
                b.add(id("d"), MODEL, "Duration", FIRST)
                    .add(id("te"), MODEL, "TimeExpression", SECOND)));
    assertEquals(
        List.of("DURATION_OBSERVATION_FIRST_EVENTS"),
        added(
            b ->
                b.add(
                    id("obs"),
                    MODEL,
                    "DurationObservation",
                    "event",
                    List.of(id("a"), id("b")),
                    "firstEvent",
                    List.of(true))));
    assertEquals(
        List.of(
            "DURATION_CONSTRAINT_ELEMENTS",
            "DURATION_CONSTRAINT_FIRST_EVENTS",
            "MISSING_CHILD",
            "MISSING_CHILD",
            "TIME_CONSTRAINT_ELEMENTS"),
        added(
            b ->
                b.add(id("dc"), MODEL, "DurationConstraint", "firstEvent", List.of(true))
                    .add(id("tc"), MODEL, "TimeConstraint")));
    assertEquals(
        List.of("INVALID_UNLIMITED_NATURAL"),
        added(b -> b.add(id("u"), MODEL, "LiteralUnlimitedNatural", FIRST, "value", "-1")));
  }

  @Test
  void commentsAnnotateElementsAndElementsOwnComments() {
    var s =
        base()
            .add(
                id("note"),
                MODEL,
                "Comment",
                "body",
                "Totals are in cents.",
                "annotatedElement",
                List.of(id("total"), id("order")))
            .add(id("own"), id("order"), "Comment", "body", "Owned by the class.")
            .build();
    assertEquals(List.of(), codes(s));
    var env = s.environment();
    assertTrue(env.ownerRoles(Uml.id("Slot"), Uml.id("Comment")).contains("ownedComments"));
    assertTrue(env.ownerRoles(Uml.id("Comment"), Uml.id("Comment")).contains("ownedComments"));
  }
}
