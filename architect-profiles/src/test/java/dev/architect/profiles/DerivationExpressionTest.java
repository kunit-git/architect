package dev.architect.profiles;

import static dev.architect.profiles.Fixtures.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.generic.Item;
import dev.architect.model.generic.Value;
import java.math.BigDecimal;
import java.util.*;
import org.junit.jupiter.api.Test;

/**
 * Expression derivations and the operators of schema 2 (FIX_ARCH.md P4c, ADR 0019 §5): a derived
 * property computed by the rule language, read like a stored one by templates and rules, under one
 * budget shared with the derivations it reads; results that do not fit are absent and reported, and
 * a cycle among definitions fails to compile.
 */
class DerivationExpressionTest {
  private static final String T = "com.example.test";
  private static final String AT = T + "@1.0.0/";

  private static final String NODE =
      """
      {'id': 'Node', 'label': 'Node',
       'contains': [{'role': 'nodes', 'targets': ['Node']}],
       'properties': [
        {'key': 'name', 'label': 'Name', 'type': 'text'},
        {'key': 'tags', 'label': 'Tags', 'type': 'text', 'multiplicity': '*'},
        {'key': 'size', 'label': 'Size', 'type': 'decimal'},
        {'key': 'qualifiedName', 'label': 'Qualified name', 'type': 'text', 'derived': true,
         'derivation': {'expr': {'concat': [
           {'join': {'reverse': {'prop': 'name', 'of': {'ancestors': {'var': 'self'}}}}, 'with': '::'},
           '::', {'prop': 'name'}]}}},
        {'key': 'childCount', 'label': 'Children', 'type': 'integer', 'derived': true,
         'derivation': {'expr': {'count': {'children': {'var': 'self'}}}}},
        {'key': 'label', 'label': 'Label', 'type': 'text', 'derived': true,
         'derivation': {'expr': {'concat': [{'prop': 'name'}, ' (', {'prop': 'childCount'}, ')']}}},
        {'key': 'doubled', 'label': 'Doubled', 'type': 'decimal', 'derived': true,
         'derivation': {'expr': {'mul': [{'prop': 'size'}, 2]}}},
        {'key': 'grown', 'label': 'Grown', 'type': 'integer', 'derived': true,
         'derivation': {'expr': {'add': [{'prop': 'childCount'}, {'sub': [10, 3]}]}}},
        {'key': 'kind', 'label': 'Kind', 'type': {'enum': ['leaf', 'branch']}, 'derived': true,
         'derivation': {'expr': {'if': {'eq': [{'prop': 'childCount'}, 0]},
                                 'then': 'leaf', 'else': 'branch'}}},
        {'key': 'firstTag', 'label': 'First tag', 'type': 'text', 'derived': true,
         'derivation': {'expr': {'first': {'prop': 'tags'}}}},
        {'key': 'broken', 'label': 'Broken', 'type': 'integer', 'derived': true,
         'derivation': {'expr': {'concat': [{'prop': 'name'}]}}},
        {'key': 'allTags', 'label': 'All tags', 'type': 'text', 'derived': true,
         'derivation': {'expr': {'join': {'prop': 'tags'}}}},
        {'key': 'twice', 'label': 'Twice', 'type': 'text', 'derived': true,
         'derivation': {'expr': {'concat': [{'prop': 'allTags'}, {'prop': 'allTags'}]}}}]}
      """;

  private static final String RULE =
      "{'code': 'NODE_TOO_WIDE', 'category': 'semantic', 'severity': 'warning',"
          + " 'targets': ['Node'], 'rule': {'le': [{'prop': 'childCount'}, 1]},"
          + " 'message': '{qualifiedName} is {label}', 'fields': ['childCount']}";

  private static Pkg pkg(String node) {
    return new Pkg(T)
        .schema(2)
        .file(
            "stereotypes/model.json",
            "{'id': 'Model', 'label': 'Model', 'properties': [{'key': 'name', 'label': 'Name',"
                + " 'type': 'text'}], 'contains': [{'role': 'nodes', 'targets': ['Node']}]}")
        .file("stereotypes/node.json", node)
        .file("rules/wide.json", RULE);
  }

  private static ProfileEnvironment env() {
    var loaded = compile(pkg(NODE).build());
    assertTrue(loaded.ok(), () -> loaded.problems().toString());
    return loaded.environment();
  }

  private static Item node(Model m, Item owner, String name) {
    return m.add(T + ":Node", owner, Map.of("name", text(name)));
  }

  private static Value value(Model m, Item item, String key) {
    return m.env.value(m.lookup(), item, key).orElse(null);
  }

  @Test
  void derivationsComputeTextCountsAndChoices() {
    var m = new Model(env());
    var root = m.add(T + ":Model", null, Map.of("name", text("Root")));
    var sales = node(m, root, "Sales");
    var order = node(m, sales, "Order");
    node(m, sales, "Invoice");
    assertEquals(text("Root::Sales::Order"), value(m, order, "qualifiedName"));
    assertEquals(new Value.Int(java.math.BigInteger.TWO), value(m, sales, "childCount"));
    assertEquals(text("Sales (2)"), value(m, sales, "label"));
    assertEquals(literal("branch"), value(m, sales, "kind"));
    assertEquals(literal("leaf"), value(m, order, "kind"));
    assertEquals(Value.Int.of(9), value(m, sales, "grown"));
  }

  @Test
  void rulesAndMessagesReadDerivedValues() {
    var m = new Model(env());
    var root = m.add(T + ":Model", null, Map.of("name", text("Root")));
    var sales = node(m, root, "Sales");
    node(m, sales, "Order");
    node(m, sales, "Invoice");
    var wide = m.checkAll().stream().filter(f -> f.code().equals("NODE_TOO_WIDE")).toList();
    assertEquals(1, wide.size());
    assertEquals("Root::Sales is Sales (2)", wide.getFirst().diagnostic().message());
    assertEquals(List.of(sales.id()), wide.getFirst().diagnostic().ids());
  }

  @Test
  void arithmeticIsExactAndConcatUsesTheStoredForm() {
    var m = new Model(env());
    var root = m.add(T + ":Model", null, Map.of("name", text("Root")));
    var n =
        m.add(
            T + ":Node",
            root,
            Map.of("name", text("N"), "size", new Value.Decimal(new BigDecimal("1.10"))));
    assertEquals(new Value.Decimal(new BigDecimal("2.20")), value(m, n, "doubled"));
    var tagged =
        m.add(T + ":Node", root, Map.of("name", text("T"), "tags", many(text("b"), text("a"))));
    assertEquals(text("b"), value(m, tagged, "firstTag"));
    assertEquals(text("ba"), value(m, tagged, "allTags"));
    assertNull(value(m, n, "firstTag"));
  }

  @Test
  void aResultThatDoesNotFitIsAbsentAndReported() {
    var m = new Model(env());
    var root = m.add(T + ":Model", null, Map.of("name", text("Root")));
    var n = node(m, root, "N");
    assertNull(value(m, n, "broken"));
    var findings =
        m.checkAll().stream()
            .filter(f -> f.diagnostic().ids().equals(List.of(n.id())))
            .map(
                f ->
                    f.category()
                        + " "
                        + f.diagnostic().severity()
                        + " "
                        + f.code()
                        + " "
                        + f.path())
            .toList();
    assertEquals(List.of("SEMANTIC WARNING TYPE_MISMATCH broken"), findings);
    assertTrue(new Validation(m.env).structural(m.lookup()).isEmpty());
  }

  @Test
  void nestedDerivationsShareOneBudget() {
    var m = new Model(env());
    var root = m.add(T + ":Model", null, Map.of("name", text("Root")));
    var tags = new ArrayList<Value>();
    for (int i = 0; i < 30_000; i++) tags.add(text("x"));
    var n = m.add(T + ":Node", root, Map.of("name", text("N"), "tags", new Value.Many(tags)));
    // One join of the tags fits a budget; the two that twice reads together do not.
    assertEquals(30_000, ((Value.Text) value(m, n, "allTags")).value().length());
    assertNull(value(m, n, "twice"));
    var limits =
        m.checkAll().stream()
            .filter(f -> f.code().equals("RULE_LIMIT_EXCEEDED"))
            .map(f -> f.path())
            .toList();
    assertEquals(List.of("twice"), limits);
  }

  @Test
  void aCycleAmongDerivationsFailsToCompile() {
    var cyclic =
        NODE.replace(
                "{'expr': {'count': {'children': {'var': 'self'}}}}",
                "{'expr': {'count': {'prop': 'grown'}}}")
            .replace("{'prop': 'childCount'}, {'sub'", "{'prop': 'childCount'}, {'sub'");
    var problems = errors(compile(pkg(cyclic).build()).problems());
    assertEquals(1, problems.size(), problems.toString());
    assertTrue(
        problems
            .getFirst()
            .startsWith("INVALID_DEFINITION " + AT + "stereotypes/node.json#/properties/"));
    var self =
        NODE.replace(
            "{'expr': {'first': {'prop': 'tags'}}}", "{'expr': {'first': {'prop': 'firstTag'}}}");
    assertEquals(
        List.of("INVALID_DEFINITION " + AT + "stereotypes/node.json#/properties/9/derivation"),
        errors(compile(pkg(self).build()).problems()));
  }

  @Test
  void expressionsAreCheckedLikeRules() {
    var unknown = NODE.replace("{'prop': 'size'}, 2", "{'prop': 'weight'}, 2");
    assertEquals(
        List.of(
            "UNKNOWN_PROPERTY "
                + AT
                + "stereotypes/node.json#/properties/6/derivation/expr/mul/0/prop"),
        errors(compile(pkg(unknown).build()).problems()));
  }

  @Test
  void expressionDerivationsAndTheNewOperatorsAreSchema2() {
    var schema1 = pkg(NODE).schema(1);
    var problems = new TreeSet<>(errors(compile(schema1.build()).problems()));
    assertTrue(
        problems.contains(
            "INVALID_DEFINITION " + AT + "stereotypes/node.json#/properties/3/derivation"),
        problems.toString());
    var rule1 =
        new Pkg(T)
            .file("stereotypes/model.json", "{'id': 'Model', 'label': 'Model'}")
            .file(
                "rules/r.json",
                "{'code': 'C', 'category': 'semantic', 'severity': 'warning', 'targets': ['Model'],"
                    + " 'rule': {'eq': [{'concat': ['a']}, 'a']}, 'message': 'm'}");
    assertEquals(
        List.of("INVALID_RULE " + AT + "rules/r.json#/rule/eq/0"),
        errors(compile(rule1.build()).problems()));
  }
}
