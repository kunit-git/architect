package dev.architect.profiles;

import static dev.architect.profiles.Fixtures.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.Diagnostic;
import dev.architect.model.generic.Item;
import dev.architect.model.generic.ItemLookup;
import dev.architect.model.generic.Value.*;
import java.math.BigDecimal;
import java.util.*;
import org.junit.jupiter.api.Test;

/**
 * The bounded rule language (docs/profile-definition.md, "Rules"): property predicates, stereotype
 * membership, reference traversal, containment scope, counts, uniqueness, reachability and cycles,
 * combined with Boolean operators and quantifiers; defined absent-value semantics, exact numeric
 * comparison, deterministic order and a step budget that is reported, not ignored.
 */
class RulesTest {
  private static final String T = "com.example.rules";

  private final ProfileEnvironment env =
      compile(
              new Pkg(T)
                  .file(
                      "stereotypes/model.json",
                      "{'id': 'Model', 'label': 'M', 'contains': [{'role': 'nodes', 'targets': ['Node']}]}")
                  .file(
                      "stereotypes/node.json",
                      "{'id': 'Node', 'label': 'N', 'contains': [{'role': 'parts', 'targets': ['Node']}], 'properties': ["
                          + "{'key': 'name', 'label': 'N', 'type': 'text'},"
                          + "{'key': 'size', 'label': 'S', 'type': 'integer'},"
                          + "{'key': 'weight', 'label': 'W', 'type': 'decimal'},"
                          + "{'key': 'kind', 'label': 'K', 'type': {'enum': ['a', 'b']}},"
                          + "{'key': 'next', 'label': 'X', 'type': {'reference': ['Node']}},"
                          + "{'key': 'tags', 'label': 'T', 'type': 'text', 'multiplicity': '0..*'}]}")
                  .file(
                      "stereotypes/special.json",
                      "{'id': 'Special', 'label': 'S', 'specializes': ['Node']}")
                  .file(
                      "rules/all-pairs.json",
                      "{'code': 'ALL_PAIRS', 'category': 'semantic', 'severity': 'warning', 'targets': ['Special'], 'message': 'x', 'rule': {'all': {'items': 'Node'}, 'as': 'a', 'satisfies': {'all': {'items': 'Node'}, 'as': 'b', 'satisfies': true}}}")
                  .build())
          .environment();
  private final Model m = new Model(env);
  private final Item root = m.add(T + ":Model", null, Map.of());
  private final Item a =
      m.add(
          T + ":Node",
          root,
          Map.of(
              "name", text("a"),
              "size", Int.of(2),
              "weight", new Decimal(new BigDecimal("2.50")),
              "kind", literal("a"),
              "tags", many(text("x"), text("y"), text("x"))));
  private final Item b = m.add(T + ":Special", root, Map.of("name", text("b"), "next", ref(a)));
  private final Item part = m.add(T + ":Node", a, Map.of("name", text("part")));

  private Expr rule(String singleQuoted) {
    var problems = new ArrayList<Diagnostic>();
    var c =
        new DefinitionReader(T, "test", problems)
            .constraint(
                parse(
                    "{'code': 'X', 'category': 'semantic', 'severity': 'warning', 'targets': ['Node'], 'message': 'x', 'rule': "
                        + singleQuoted
                        + "}"));
    assertEquals(List.of(), problems);
    return c.rule();
  }

  private boolean holds(String rule, Item self) {
    return new Evaluator(env, m.lookup()).holds(rule(rule), self);
  }

  private List<Object> eval(String rule, Item self) {
    return new Evaluator(env, m.lookup()).evaluate(rule(rule), self);
  }

  @Test
  void collectionEqualityUsesTheSameNumericValuesAsComparison() {
    for (var number : List.of("0", "10", "-100", "123456789012345678900")) {
      assertTrue(holds("{'eq': [" + number + ", " + number + ".00]}", a));
      assertTrue(holds("{'contains': [" + number + ", " + number + ".00]}", a));
      assertTrue(holds("{'contains': [" + number + ".00, " + number + "]}", a));
      var values =
          many(
              new Int(new java.math.BigInteger(number)),
              new Decimal(new BigDecimal(number + ".00")));
      var flattened =
          new Expr.Prop(
              "values", new Expr.Const(new Struct(null, new TreeMap<>(Map.of("values", values)))));
      assertFalse(new Evaluator(env, m.lookup()).holds(new Expr.Unique(flattened), a));
      var closure = rule("{'closure': " + number + ", 'as':'n', 'step': " + number + ".00}");
      assertTrue(
          new Evaluator(env, m.lookup())
              .holds(
                  new Expr.Contains(
                      closure, new Expr.Const(new Int(new java.math.BigInteger(number)))),
                  a));
    }
  }

  @Test
  void fanoutStopsBeforeMaterializingAnOverBudgetResult() {
    for (int i = 0; i < 2_000; i++) m.add(T + ":Node", a, Map.of("next", ref(a)));
    var base = m.lookup();
    var calls = new int[1];
    var lookup =
        new ItemLookup() {
          public Optional<Item> item(UUID id) {
            return base.item(id);
          }

          public List<Item> items() {
            return base.items();
          }

          public List<Item> children(UUID id) {
            calls[0]++;
            assertTrue(
                calls[0] <= Evaluator.BUDGET / 2_000 + 1,
                "fanout must stop before allocating millions of entries");
            return base.children(id);
          }
        };
    assertThrows(
        Evaluator.LimitExceeded.class,
        () ->
            new Evaluator(env, lookup)
                .evaluate(rule("{'children': {'follow':'next','of':{'items':'Node'}}}"), a));
  }

  @Test
  void propertyFanoutStopsBeforeCopyingAnOversizedCollection() {
    var large = new Many(Collections.nCopies(Evaluator.BUDGET, text("x")));
    var self = a.with("tags", large);
    assertThrows(
        Evaluator.LimitExceeded.class,
        () -> new Evaluator(env, m.lookup()).evaluate(rule("{'prop':'tags'}"), self));
  }

  /**
   * Incoming references are answered from maps built once per run (FIX_ARCH.md P1): a rule pays for
   * the referrers it yields, each once, not for the references scanned to find them.
   */
  @Test
  void incomingReferencesAreChargedPerReferrerNotPerReference() {
    var referenceEnv =
        compile(
                new Pkg(T)
                    .file(
                        "stereotypes/model.json",
                        "{'id':'Model','label':'Model','properties':[{'key':'links','label':'Links','type':{'reference':['Model']},'multiplicity':'0..*'}]}")
                    .build())
            .environment();
    var id = UUID.randomUUID();
    var self =
        new Item(
            id,
            null,
            sid(T + ":Model"),
            Map.of("links", new Many(Collections.nCopies(Evaluator.BUDGET, new Ref(id)))));
    var evaluator = new Evaluator(referenceEnv, ItemLookup.of(List.of(self)));
    assertEquals(
        List.of(self), evaluator.evaluate(new Expr.Referrers("links", new Expr.Var("self")), self));
    assertTrue(evaluator.spent() < 10, "spent " + evaluator.spent());
  }

  @Test
  void comparisonsAreExactAndAbsentValuesCompareFalse() {
    assertTrue(holds("{'eq': [{'prop': 'size'}, 2.0]}", a), "integer and decimal compare by value");
    assertTrue(holds("{'lt': [{'prop': 'size'}, {'prop': 'weight'}]}", a));
    assertTrue(
        holds("{'eq': [{'prop': 'weight'}, 2.5]}", a), "scale does not matter in comparison");
    assertTrue(holds("{'eq': [{'prop': 'kind'}, 'a']}", a), "a literal compares with text by name");
    assertTrue(holds("{'lt': [{'prop': 'name'}, 'b']}", a), "text by code point");
    assertFalse(holds("{'eq': [{'prop': 'size'}, 2]}", b), "absent is not equal");
    assertFalse(holds("{'ne': [{'prop': 'size'}, 2]}", b), "absent is not unequal either");
    assertTrue(holds("{'not': {'present': {'prop': 'size'}}}", b));
    assertFalse(holds("{'eq': [{'prop': 'tags'}, 'x']}", a), "several values are not one value");
    assertFalse(holds("'not a Boolean'", a), "only the single value true holds");
  }

  @Test
  void collectionsCountsAndUniqueness() {
    assertEquals(List.of(Int.of(3)), eval("{'count': {'prop': 'tags'}}", a));
    assertEquals(List.of(Int.of(1)), eval("{'length': {'prop': 'name'}}", a));
    assertFalse(holds("{'unique': {'prop': 'tags'}}", a));
    assertTrue(holds("{'unique': {'prop': 'tags'}}", b), "an empty collection is unique");
    assertTrue(holds("{'contains': [{'prop': 'tags'}, 'y']}", a));
    assertEquals(
        List.of(text("x"), text("x")),
        eval("{'select': {'prop': 'tags'}, 'as': 't', 'where': {'eq': [{'var': 't'}, 'x']}}", a));
    assertTrue(
        holds(
            "{'all': {'prop': 'tags'}, 'as': 't', 'satisfies': {'eq': [{'length': {'var': 't'}}, 1]}}",
            a));
    assertTrue(
        holds("{'all': {'prop': 'tags'}, 'as': 't', 'satisfies': false}", b), "all of nothing");
    assertFalse(holds("{'any': {'prop': 'tags'}, 'as': 't', 'satisfies': true}", b));
    assertTrue(holds("{'implies': [false, false]}", a));
    assertTrue(holds("{'or': [false, {'and': [true, true]}]}", a));
  }

  @Test
  void navigationFollowsReferencesOwnershipAndIncomingReferences() {
    assertEquals(List.of(a), eval("{'follow': 'next'}", b));
    assertEquals(
        List.of(new Ref(a.id())),
        eval("{'prop': 'next'}", b),
        "a reference is a value until followed");
    assertTrue(
        holds("{'eq': [{'prop': 'next'}, {'follow': 'next'}]}", b),
        "a reference equals its target");
    assertEquals(List.of(root), eval("{'owner': {'var': 'self'}}", a));
    assertEquals(List.of(a, root), eval("{'ancestors': {'var': 'self'}}", part));
    assertEquals(List.of(part), eval("{'children': {'var': 'self'}}", a));
    assertEquals(List.of(b), eval("{'referrers': 'next', 'of': {'var': 'self'}}", a));
    assertEquals(
        m.lookup().items().stream().filter(i -> !i.equals(root)).toList(),
        eval("{'items': 'Node'}", a),
        "all items of a stereotype and its specializations, by ID");
    assertTrue(holds("{'isA': 'Node'}", b));
    assertFalse(holds("{'isA': 'Special'}", a));
    assertTrue(
        holds("{'isA': 'Node', 'of': {'prop': 'next'}}", b), "a reference is resolved for isA");
  }

  @Test
  void closuresTerminateOnCyclesAndReachThemselves() {
    var reach =
        "{'closure': {'var': 'self'}, 'as': 'n', 'step': {'follow': 'next', 'of': {'var': 'n'}}}";
    assertEquals(List.of(a), eval(reach, b));
    assertFalse(holds("{'contains': [" + reach + ", {'var': 'self'}]}", b));
    m.put(a.with("next", ref(b)));
    assertEquals(
        List.of(m.items.get(a.id()), b),
        eval(reach, b),
        "the start is reached again only through the cycle");
    assertTrue(holds("{'contains': [" + reach + ", {'var': 'self'}]}", b));
  }

  @Test
  void exceedingTheBudgetIsReportedNotTreatedAsSatisfied() {
    for (int i = 0; i < 400; i++) m.add(T + ":Node", root, Map.of());
    var findings = m.check(b);
    assertEquals(List.of("RULE_LIMIT_EXCEEDED "), findings(findings));
    assertTrue(
        findings
            .getFirst()
            .diagnostic()
            .message()
            .startsWith("ALL_PAIRS: rule evaluation exceeded"));
    assertEquals(Category.SEMANTIC, findings.getFirst().category());
  }
}
