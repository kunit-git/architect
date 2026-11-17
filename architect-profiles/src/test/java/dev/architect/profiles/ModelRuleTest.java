package dev.architect.profiles;

import static dev.architect.profiles.Fixtures.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.generic.Item;
import dev.architect.model.generic.Value;
import java.util.*;
import org.junit.jupiter.api.Test;

/**
 * Model-scoped uniqueness (FIX_ARCH.md P4a, ADR 0019 §3): targets grouped by ({@code within},
 * {@code uniqueBy}), one finding per member of a group of two or more, and the whole-model
 * operators rejected inside the keys.
 */
class ModelRuleTest {
  private static final String T = "com.example.test";
  private static final String AT = T + "@1.0.0/";

  private static final String STEREOTYPES =
      "{'id': 'Model', 'label': 'Model', 'properties': [{'key': 'name', 'label': 'Name', 'type': 'text'}],"
          + " 'contains': [{'role': 'members', 'targets': ['Team', 'Group']}]}";

  private static Pkg pkg(String rule) {
    return new Pkg(T)
        .schema(2)
        .file("stereotypes/model.json", STEREOTYPES)
        .file(
            "stereotypes/group.json",
            "{'id': 'Group', 'label': 'Group', 'properties': [{'key': 'name', 'label': 'Name',"
                + " 'type': 'text'}], 'contains': [{'role': 'teams', 'targets': ['Team']}]}")
        .file(
            "stereotypes/team.json",
            "{'id': 'Team', 'label': 'Team', 'properties': [{'key': 'name', 'label': 'Name',"
                + " 'type': 'text'}, {'key': 'tags', 'label': 'Tags', 'type': 'text',"
                + " 'multiplicity': '*'}]}")
        .file("rules/unique.json", rule);
  }

  private static final String MODEL_WIDE =
      "{'code': 'TEAM_NAME_UNIQUE', 'category': 'semantic', 'severity': 'error',"
          + " 'targets': ['Team'], 'scope': 'model', 'modelRule': {'uniqueBy': {'prop': 'name'}},"
          + " 'message': '{name} is used by another team', 'fields': ['name']}";

  private static final String PER_OWNER =
      "{'code': 'TEAM_NAME_UNIQUE', 'category': 'structural', 'severity': 'error',"
          + " 'targets': ['Team'], 'scope': 'model', 'modelRule': {'uniqueBy': {'prop': 'name'},"
          + " 'within': {'owner': {'var': 'self'}}},"
          + " 'message': '{name} is used by another team here', 'fields': ['name']}";

  private static ProfileEnvironment env(String rule) {
    var loaded = compile(pkg(rule).build());
    assertTrue(loaded.ok(), () -> loaded.problems().toString());
    return loaded.environment();
  }

  private static Item add(Model m, String stereotype, Item owner, String name) {
    return m.add(T + ":" + stereotype, owner, Map.of("name", text(name)));
  }

  private static List<UUID> flagged(List<Finding> findings) {
    return findings.stream()
        .filter(f -> f.code().equals("TEAM_NAME_UNIQUE"))
        .flatMap(f -> f.diagnostic().ids().stream())
        .sorted()
        .toList();
  }

  @Test
  void everyMemberOfADuplicateGroupIsReportedOnItself() {
    var m = new Model(env(MODEL_WIDE));
    var root = add(m, "Model", null, "Model");
    var a = add(m, "Team", root, "Core");
    var b = add(m, "Team", root, "Core");
    var c = add(m, "Team", root, "Edge");
    add(m, "Team", root, "");
    m.add(T + ":Team", root, Map.of());
    var findings = m.checkAll();
    assertEquals(Stream.sorted(a.id(), b.id()), flagged(findings));
    var one = findings.stream().filter(f -> f.code().equals("TEAM_NAME_UNIQUE")).findFirst().get();
    assertEquals("Core is used by another team", one.diagnostic().message());
    assertEquals("name", one.path());
    assertEquals(List.of(), flagged(m.check(c)));
    assertEquals(List.of(a.id()), flagged(m.check(a)));
  }

  @Test
  void anEmptyStringIsAKeyButAnAbsentValueIsNot() {
    var m = new Model(env(MODEL_WIDE));
    var root = add(m, "Model", null, "Model");
    var a = add(m, "Team", root, "");
    var b = add(m, "Team", root, "");
    m.add(T + ":Team", root, Map.of());
    m.add(T + ":Team", root, Map.of());
    assertEquals(Stream.sorted(a.id(), b.id()), flagged(m.checkAll()));
  }

  @Test
  void withinSeparatesGroups() {
    var m = new Model(env(PER_OWNER));
    var root = add(m, "Model", null, "Model");
    var g1 = add(m, "Group", root, "One");
    var g2 = add(m, "Group", root, "Two");
    var a = add(m, "Team", g1, "Core");
    add(m, "Team", g2, "Core");
    var c = add(m, "Team", g1, "Core");
    add(m, "Team", root, "Core");
    assertEquals(Stream.sorted(a.id(), c.id()), flagged(m.checkAll()));
  }

  @Test
  void aStructuralModelRuleBlocksOnlyNewDuplicates() {
    var env = env(PER_OWNER);
    var m = new Model(env);
    var root = add(m, "Model", null, "Model");
    add(m, "Team", root, "Core");
    add(m, "Team", root, "Core");
    var before = new Validation(env).structural(m.lookup());
    assertEquals(2, flagged(before).size());
    var fresh = add(m, "Team", root, "Edge");
    add(m, "Team", root, "Edge");
    var after = new Validation(env).structural(m.lookup());
    var introduced = Validation.introduced(before, after);
    assertEquals(2, flagged(introduced).size(), introduced.toString());
    assertTrue(flagged(introduced).contains(fresh.id()));
  }

  @Test
  void aKeyOfSeveralValuesIsInvalid() {
    var rule = MODEL_WIDE.replace("{'prop': 'name'}", "{'prop': 'tags'}");
    var m = new Model(env(rule));
    var root = add(m, "Model", null, "Model");
    var team =
        m.add(
            T + ":Team",
            root,
            Map.of("name", text("A"), "tags", new Value.Many(List.of(text("x"), text("y")))));
    var findings = m.checkAll();
    assertEquals(List.of("INVALID_VALUE name"), findings(findings));
    assertEquals(List.of(team.id()), findings.getFirst().diagnostic().ids());
  }

  @Test
  void theKeysMayNotQueryTheWholeModel() {
    var items =
        MODEL_WIDE.replace(
            "{'prop': 'name'}",
            "{'count': {'select': {'items': 'Team'}, 'as': 't', 'where': true}}");
    assertEquals(
        List.of("INVALID_RULE " + AT + "rules/unique.json#/modelRule/uniqueBy"),
        errors(compile(pkg(items).build()).problems()));
    var referrers =
        PER_OWNER
            .replace("{'owner': {'var': 'self'}}", "{'referrers': 'owner'}")
            .replace("'type': 'text'}]}", "'type': 'text'}]}");
    var problems = errors(compile(pkg(referrers).build()).problems());
    assertTrue(
        problems.contains("INVALID_RULE " + AT + "rules/unique.json#/modelRule/within"),
        problems.toString());
  }

  @Test
  void modelScopeIsASchema2KeyAndExcludesRuleAndCapability() {
    var schema1 = new Pkg(T).file("stereotypes/model.json", STEREOTYPES);
    schema1
        .file(
            "stereotypes/team.json",
            "{'id': 'Team', 'label': 'Team', 'properties': [{'key': 'name', 'label': 'Name',"
                + " 'type': 'text'}]}")
        .file(
            "stereotypes/group.json",
            "{'id': 'Group', 'label': 'Group', 'contains': [{'role': 'teams', 'targets':"
                + " ['Team']}]}")
        .file("rules/unique.json", MODEL_WIDE);
    assertEquals(
        List.of(
            "INVALID_DEFINITION " + AT + "rules/unique.json#",
            "UNKNOWN_KEY " + AT + "rules/unique.json#/modelRule",
            "UNKNOWN_KEY " + AT + "rules/unique.json#/scope"),
        errors(compile(schema1.build()).problems()).stream().sorted().toList());
    var both = MODEL_WIDE.replace("'scope': 'model',", "'scope': 'model', 'rule': true,");
    assertEquals(
        List.of("INVALID_DEFINITION " + AT + "rules/unique.json#"),
        errors(compile(pkg(both).build()).problems()));
    var itemScope = MODEL_WIDE.replace("'scope': 'model'", "'scope': 'item'");
    assertEquals(
        List.of("INVALID_DEFINITION " + AT + "rules/unique.json#/modelRule"),
        errors(compile(pkg(itemScope).build()).problems()));
  }

  /** Sorted ID lists. */
  private static final class Stream {
    static List<UUID> sorted(UUID... ids) {
      return Arrays.stream(ids).sorted().toList();
    }
  }
}
