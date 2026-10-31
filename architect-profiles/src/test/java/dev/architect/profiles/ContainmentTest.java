package dev.architect.profiles;

import static dev.architect.profiles.Fixtures.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.generic.Item;
import dev.architect.model.generic.StereotypeId;
import java.util.*;
import org.junit.jupiter.api.Test;

/**
 * Containment roles with a multiplicity (a UML constraint owns exactly one specification, a
 * property at most one default value): too many children is structural, too few is semantic so an
 * owner can be created before its parts. Children count in the role they are stored in, or in the
 * only role their owner offers them; the rule language's {@code children} selects by role the same
 * way.
 */
class ContainmentTest {
  static final String NS = "com.example.values";

  static ProfileEnvironment env() {
    var loaded =
        compile(
            new Pkg(NS)
                .root("Model")
                .file(
                    "stereotypes/model.json",
                    "{'id': 'Model', 'label': 'Model', 'contains': [{'role': 'rules', 'targets': ['Rule']}]}")
                .file(
                    "stereotypes/value.json",
                    "{'id': 'Value', 'label': 'Value', 'properties': [{'key': 'text', 'label': 'Text', 'type': 'text'}]}")
                .file(
                    "stereotypes/rule.json",
                    "{'id': 'Rule', 'label': 'Rule', 'contains': [{'role': 'specification', 'targets': ['Value'], 'multiplicity': '1'}, {'role': 'notes', 'targets': ['Value']}]}")
                .file(
                    "rules/one-note.json",
                    "{'code': 'TOO_MANY_NOTES', 'category': 'semantic', 'severity': 'warning', 'targets': ['Rule'], 'rule': {'le': [{'count': {'children': {'var': 'self'}, 'role': 'notes'}}, 1]}, 'message': 'one note'}")
                .build());
    assertEquals(List.of(), errors(loaded.problems()));
    return loaded.environment();
  }

  @Test
  void aRoleHoldsAsManyChildrenAsItsMultiplicityAllows() {
    var env = env();
    var rule = sid(NS + ":Rule");
    var spec = env.containments(rule).getFirst();
    assertEquals("1", spec.multiplicity());
    assertTrue(spec.bounded());
    assertFalse(env.containments(rule).get(1).bounded());

    var m = new Model(env);
    var model = m.add(NS + ":Model", null, Map.of());
    var r = m.add(NS + ":Rule", model, Map.of());
    assertEquals(List.of("MISSING_CHILD specification"), findings(m.check(r)));
    assertEquals(Category.SEMANTIC, m.check(r).getFirst().category(), "never blocks creation");

    m.put(child(m, r, "specification"));
    m.put(child(m, r, "notes"));
    assertEquals(List.of(), m.check(r), "a rule counts the children of one role");
    m.put(child(m, r, "notes"));
    assertEquals(List.of("TOO_MANY_NOTES "), findings(m.check(r)));

    m.put(child(m, r, "specification"));
    var tooMany = m.check(r);
    assertEquals(List.of("TOO_MANY_NOTES ", "TOO_MANY_CHILDREN specification"), findings(tooMany));
    assertTrue(tooMany.get(1).blocking());
  }

  @Test
  void theMultiplicityIsReadValidatedAndListedInTheCatalog() {
    var bad =
        compile(
            new Pkg(NS)
                .root("Model")
                .file(
                    "stereotypes/model.json",
                    "{'id': 'Model', 'label': 'Model', 'contains': [{'role': 'rules', 'targets': ['Model'], 'multiplicity': '2..1'}]}")
                .build());
    var s = NS + "@1.0.0/stereotypes/model.json";
    assertTrue(
        codes(bad.problems()).contains("INVALID_MULTIPLICITY " + s + "#/contains/0/multiplicity"),
        codes(bad.problems()).toString());
    var star =
        compile(
            new Pkg(NS)
                .root("Model")
                .file(
                    "stereotypes/model.json",
                    "{'id': 'Model', 'label': 'Model', 'contains': [{'role': 'rules', 'targets': ['Model'], 'multiplicity': '*'}]}")
                .build());
    assertEquals(List.of(), errors(star.problems()), "a bare * is 0..*");
    assertEquals(
        "0..*",
        star
            .environment()
            .stereotype(new StereotypeId(NS, "Model"))
            .orElseThrow()
            .contains()
            .stream()
            .filter(c -> c.role().equals("rules"))
            .findFirst()
            .orElseThrow()
            .multiplicity());
    var unknownRole =
        compile(
            new Pkg(NS)
                .root("Model")
                .model()
                .file(
                    "rules/r.json",
                    "{'code': 'R', 'category': 'semantic', 'severity': 'warning', 'targets': ['Model'], 'rule': {'present': {'children': {'var': 'self'}, 'role': 'ghosts'}}, 'message': 'm'}")
                .build());
    assertTrue(
        codes(unknownRole.problems())
            .contains("UNKNOWN_ROLE " + NS + "@1.0.0/rules/r.json#/rule/present/role"),
        codes(unknownRole.problems()).toString());
    var text = Catalog.text(env());
    assertTrue(text.contains("contains specification [1]: " + NS + ":Value"), text);
    assertTrue(text.contains("contains notes: " + NS + ":Value"), text);
  }

  private static Item child(Model m, Item owner, String role) {
    return new Item(m.newId(), owner.id(), role, sid(NS + ":Value"), new TreeMap<>());
  }
}
