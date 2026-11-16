package dev.architect.profiles;

import static dev.architect.profiles.Fixtures.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.generic.Item;
import dev.architect.model.generic.ItemLookup;
import dev.architect.model.generic.StereotypeId;
import dev.architect.model.generic.Value;
import dev.architect.model.generic.Value.*;
import dev.architect.profiles.model.ModelQueries;
import java.util.*;
import org.junit.jupiter.api.Test;

/**
 * {@link ModelQueries} answers exactly what the whole-model scans it replaced did (FIX_ARCH.md P1):
 * extents include specializations, referrers are found through nested structures by the last key of
 * the value path, each referrer once, in the lookup's order; items the lookup resolves but does not
 * list (resident libraries, other models) are never in an extent or among referrers.
 */
class ModelQueriesTest {
  private static final String T = "com.example.queries";

  private final ProfileEnvironment env =
      compile(
              new Pkg(T)
                  .file(
                      "stereotypes/model.json",
                      "{'id': 'Model', 'label': 'M', 'contains': [{'role': 'nodes', 'targets': ['Node']}]}")
                  .file(
                      "stereotypes/node.json",
                      "{'id': 'Node', 'label': 'N', 'contains': [{'role': 'parts', 'targets': ['Node']}], 'properties': ["
                          + "{'key': 'next', 'label': 'X', 'type': {'reference': ['Node']}, 'multiplicity': '0..*'},"
                          + "{'key': 'links', 'label': 'L', 'multiplicity': '0..*', 'type': {'structure': 'Link', 'fields': ["
                          + "  {'key': 'next', 'label': 'To', 'type': {'reference': ['Node']}},"
                          + "  {'key': 'via', 'label': 'Via', 'type': {'reference': ['Node']}}]}}]}")
                  .file(
                      "stereotypes/special.json",
                      "{'id': 'Special', 'label': 'S', 'specializes': ['Node']}")
                  .build())
          .environment();

  private final StereotypeId node = new StereotypeId(T, "Node");
  private final StereotypeId special = new StereotypeId(T, "Special");

  /** The referrers scan the evaluator used before P1, as the oracle. */
  private List<Item> scan(ItemLookup model, Set<UUID> targets, String key) {
    var out = new ArrayList<Item>();
    for (var item : model.items())
      for (var reference : Values.references(env, item)) {
        var last =
            reference.path().segments().reversed().stream()
                .filter(String.class::isInstance)
                .findFirst();
        if (last.isPresent() && last.get().equals(key) && targets.contains(reference.target())) {
          out.add(item);
          break;
        }
      }
    return out;
  }

  private List<Item> extentScan(ItemLookup model, StereotypeId s) {
    return model.items().stream().filter(i -> env.isA(i.stereotype(), s)).toList();
  }

  private static Struct link(String key, Item target) {
    return new Struct(null, new TreeMap<String, Value>(Map.of(key, new Ref(target.id()))));
  }

  @Test
  void queriesEqualTheScansTheyReplace() {
    var m = new Model(env);
    var root = m.add(T + ":Model", null, Map.of());
    var a = m.add(T + ":Node", root, Map.of());
    var b = m.add(T + ":Special", root, Map.of());
    // Two references from one item to one target, one nested: it is one referrer.
    var c =
        m.add(
            T + ":Node",
            root,
            Map.of(
                "next",
                new Many(List.of(new Ref(a.id()), new Ref(a.id()))),
                "links",
                new Many(List.<Value>of(link("next", a), link("via", b)))));
    var d = m.add(T + ":Special", a, Map.of("links", new Many(List.<Value>of(link("next", b)))));
    var lookup = m.lookup();
    var queries = ModelQueries.scan(env, lookup);

    for (var s : List.of(node, special, new StereotypeId(T, "Model")))
      assertEquals(extentScan(lookup, s), queries.extent(s), s.toString());
    assertEquals(List.of(a, b, c, d), queries.extent(node).stream().sorted(order(lookup)).toList());

    for (var target : List.of(a, b, c, d, root))
      for (var key : List.of("next", "via", "links", "absent"))
        assertEquals(
            scan(lookup, Set.of(target.id()), key),
            queries.referrers(target.id(), key),
            target.id() + " " + key);
    assertEquals(List.of(c), queries.referrers(a.id(), "next"), "once, through two references");
    assertEquals(List.of(c), queries.referrers(b.id(), "via"), "through a nested structure");
    assertEquals(
        scan(lookup, Set.of(a.id(), b.id()), "next"),
        queries.referrers(List.of(a.id(), b.id()), "next"),
        "several targets: each referrer once, in order");
    assertEquals(List.of(), queries.referrers(UUID.randomUUID(), "next"), "an absent target");
  }

  @Test
  void itemsTheLookupDoesNotListAreNeitherInAnExtentNorReferrers() {
    var m = new Model(env);
    var root = m.add(T + ":Model", null, Map.of());
    var a = m.add(T + ":Node", root, Map.of());
    // A resident or foreign item: resolvable by ID, not one of the model's items.
    var resident = new Item(UUID.randomUUID(), null, node, Map.of("next", new Ref(a.id())));
    var base = m.lookup();
    var lookup =
        new ItemLookup() {
          @Override
          public Optional<Item> item(UUID id) {
            return id.equals(resident.id()) ? Optional.of(resident) : base.item(id);
          }

          @Override
          public List<Item> items() {
            return base.items();
          }

          @Override
          public List<Item> children(UUID id) {
            return base.children(id);
          }
        };
    var queries = ModelQueries.scan(env, lookup);
    assertFalse(queries.extent(node).contains(resident));
    assertEquals(List.of(), queries.referrers(a.id(), "next"));
  }

  @Test
  void aNewLookupAfterAChangeAnswersForTheChangedModel() {
    var m = new Model(env);
    var root = m.add(T + ":Model", null, Map.of());
    var a = m.add(T + ":Node", root, Map.of());
    var b = m.add(T + ":Node", root, Map.of("next", new Many(List.of(new Ref(a.id())))));
    var before = ModelQueries.scan(env, m.lookup());
    assertEquals(List.of(b), before.referrers(a.id(), "next"));
    // Retargeted and changed to a specialization.
    var changed =
        new Item(b.id(), root.id(), special, Map.of("next", new Many(List.of(new Ref(b.id())))));
    m.items.put(b.id(), changed);
    var after = ModelQueries.scan(env, m.lookup());
    assertEquals(List.of(), after.referrers(a.id(), "next"));
    assertEquals(List.of(changed), after.referrers(b.id(), "next"));
    assertEquals(List.of(changed), after.extent(special));
    assertEquals(List.of(b), before.referrers(a.id(), "next"), "the old one is unchanged");
  }

  private static Comparator<Item> order(ItemLookup lookup) {
    var list = lookup.items();
    return Comparator.comparingInt(list::indexOf);
  }
}
