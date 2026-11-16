package dev.architect.commands.generic;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.CommandException;
import dev.architect.commands.StaleRevisionException;
import dev.architect.model.Point;
import dev.architect.model.generic.DiagramTypeId;
import dev.architect.model.generic.EdgeView;
import dev.architect.model.generic.Item;
import dev.architect.model.generic.StereotypeId;
import dev.architect.model.generic.Value;
import dev.architect.model.generic.Value.*;
import dev.architect.profiles.*;
import dev.architect.profiles.model.*;
import dev.architect.testkit.Ids;
import dev.architect.testkit.TestProfiles;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.junit.jupiter.api.Test;

/**
 * The independent services profile driven through the generic engine: no command, index or check
 * names one of its stereotypes, yet creation, structured values, recipes, every reference policy,
 * duplication, undo and stale checks work on them (docs/architecture.md).
 */
class ServicesEditingTest {
  static final ProfileEnvironment ENV = TestProfiles.services();
  static final UUID MODEL = Ids.of("landscape");

  static StereotypeId s(String name) {
    return new StereotypeId(TestProfiles.SERVICES, name);
  }

  static Map<String, Value> named(String name) {
    return Map.of("name", new Text(name));
  }

  final Editor editor =
      new Editor(Snapshot.create(MODEL, "Shop", ENV), Ids.seeded(7), 100, Map.of());

  UUID create(String stereotype, UUID owner, String name) {
    return editor.execute(new CreateItem(s(stereotype), owner, named(name))).created().getFirst();
  }

  Item item(UUID id) {
    return editor.state().snapshot().item(id).orElseThrow();
  }

  @Test
  void createsItemsWithDefaultsDerivedRolesAndMemberIds() {
    var team = create("Team", MODEL, "Payments");
    var service = create("Service", team, "Billing");
    assertEquals(new Literal("core"), item(service).get("tier").orElseThrow(), "declared default");
    assertNull(item(service).ownerRole(), "the only containment role is derived, not stored");

    var endpoint = new Struct(null, new TreeMap<>(Map.of("path", new Text("/pay"))));
    editor.execute(SetValue.of(service, "endpoints", new Many(List.of(endpoint))));
    var stored = (Struct) ((Many) item(service).get("endpoints").orElseThrow()).values().getFirst();
    assertNotNull(stored.memberId(), "identified members get an ID");
    assertEquals(new Literal("http"), stored.fields().get("protocol"), "field defaults apply");
    assertEquals(new Int(BigInteger.valueOf(8080)), stored.fields().get("port"));

    editor.execute(SetValue.of(service, "endpoints[0].port", Int.of(9090)));
    var edited = (Struct) ((Many) item(service).get("endpoints").orElseThrow()).values().getFirst();
    assertEquals(Int.of(9090), edited.fields().get("port"));
    assertEquals(stored.memberId(), edited.memberId(), "editing a field keeps the member");

    editor.undo();
    assertEquals(stored, ((Many) item(service).get("endpoints").orElseThrow()).values().getFirst());
    editor.redo();
    assertEquals(edited, ((Many) item(service).get("endpoints").orElseThrow()).values().getFirst());
  }

  @Test
  void rejectsEditsThatIntroduceProfileProblemsAndKeepsTheState() {
    var team = create("Team", MODEL, "Payments");
    var before = editor.state();
    var wrongOwner =
        assertThrows(
            CommandException.class,
            () -> editor.execute(new CreateItem(s("Service"), MODEL, named("Orphan"))));
    assertEquals("OWNER_NOT_ALLOWED", wrongOwner.code());
    var unknown =
        assertThrows(
            CommandException.class,
            () -> editor.execute(SetValue.of(team, "colour", new Text("x"))));
    assertEquals("UNKNOWN_PROPERTY", unknown.code());
    var missing =
        assertThrows(CommandException.class, () -> editor.execute(SetValue.of(team, "name", null)));
    assertEquals("MISSING_VALUE", missing.code());
    var badLiteral =
        assertThrows(
            CommandException.class,
            () ->
                editor.execute(
                    new CreateItem(
                        null,
                        s("Service"),
                        team,
                        null,
                        Map.of("name", new Text("A"), "tier", new Literal("gold")))));
    assertEquals("UNKNOWN_LITERAL", badLiteral.code());
    var abstractOne =
        assertThrows(
            CommandException.class,
            () -> editor.execute(new CreateItem(s("Element"), MODEL, named("E"))));
    assertEquals("ABSTRACT_STEREOTYPE", abstractOne.code());
    // A profile-defined structural rule rejects the edit like a built-in check.
    var service = create("Service", team, "Billing");
    var twoPorts =
        new Many(
            List.of(
                new Struct(null, new TreeMap<>(Map.of("port", Int.of(80)))),
                new Struct(null, new TreeMap<>(Map.of("port", Int.of(80))))));
    var duplicate =
        assertThrows(
            CommandException.class,
            () -> editor.execute(SetValue.of(service, "endpoints", twoPorts)));
    assertEquals("DUPLICATE_PORT", duplicate.code());
    assertNotSame(before, editor.state());
    assertEquals(2, editor.history().size(), "only the accepted transactions are recorded");
  }

  @Test
  void anImportCanDeleteWhatItsRecordsNoLongerReferToInOneStep() {
    var team = create("Team", MODEL, "Payments");
    var billing = create("Service", team, "Billing");
    var ops = create("Team", MODEL, "Operations");
    editor.execute(SetValue.of(billing, "onCall", new Ref(ops)));
    // Deleting the on-call team alone is restricted ...
    assertThrows(CommandException.class, () -> editor.execute(DeleteItems.of(ops)));
    // ... but a record that drops the reference, written in the same import, releases it.
    var released = item(billing);
    var values = new TreeMap<>(released.values());
    values.remove("onCall");
    var record =
        new Item(
            billing,
            released.ownerId(),
            released.ownerRole(),
            released.order(),
            released.stereotype(),
            values,
            released.extensions());
    int before = editor.history().size();
    editor.execute(new ImportItems("Replace", List.of(record), Set.of(ops)));
    assertTrue(editor.state().snapshot().item(ops).isEmpty());
    assertFalse(item(billing).values().containsKey("onCall"));
    assertEquals(before + 1, editor.history().size(), "one undo step");
    editor.undo();
    assertTrue(editor.state().snapshot().item(ops).isPresent());

    var both =
        assertThrows(
            CommandException.class,
            () -> editor.execute(new ImportItems("Both", List.of(record), Set.of(billing))));
    assertEquals("INVALID_VALUE", both.code());
  }

  @Test
  void connectionsResolveRolesAndDeletionFollowsReferencePolicies() {
    var team = create("Team", MODEL, "Payments");
    var billing = create("Service", team, "Billing");
    var ledger = create("Service", team, "Ledger");
    var audit = create("Service", team, "Audit");
    var topic = create("Topic", MODEL, "Invoices");
    var ops = create("Team", MODEL, "Operations");
    editor.execute(SetValue.of(billing, "onCall", new Ref(ops)));
    editor.execute(SetValue.of(billing, "consumes", new Many(List.of(new Ref(topic)))));
    var dependency =
        editor
            .execute(CreateConnection.between(ENV, s("DependsOn"), billing, ledger))
            .created()
            .getFirst();
    assertEquals(billing, item(dependency).ownerId(), "the client is the storage owner");
    assertEquals(
        List.of(billing, ledger),
        Connections.ends(ENV, item(dependency)).stream().map(Connections.End::target).toList());
    var bus =
        editor
            .execute(
                new CreateConnection(
                    null,
                    s("Bus"),
                    Map.of("member", List.of(billing, ledger)),
                    MODEL,
                    named("Events")))
            .created()
            .getFirst();
    assertEquals(2, ((Many) item(bus).get("members").orElseThrow()).values().size());
    var index = editor.state().index();
    assertEquals(
        Set.of(dependency, bus),
        index.ends(ledger).stream()
            .map(Index.EndUse::connection)
            .collect(java.util.stream.Collectors.toSet()));

    // restrict: the on-call team cannot be deleted while Billing, owned elsewhere, names it.
    var refused = assertThrows(CommandException.class, () -> editor.execute(DeleteItems.of(ops)));
    assertEquals("DELETE_RESTRICTED", refused.code());
    assertEquals(List.of(ops, billing), refused.problems().getFirst().ids());
    // Deleting the owning team deletes Billing with it, so its own reference does not block.
    assertTrue(editor.previewDelete(List.of(team)).deleted().contains(billing));

    // cascade (top level and in a list member) and clear, in one deletion.
    var impact = editor.previewDelete(List.of(ledger, topic));
    assertEquals(new TreeSet<>(Set.of(ledger, topic, dependency, bus)), impact.deleted());
    assertEquals(new TreeSet<>(Set.of(billing)), impact.updated());
    editor.execute(new DeleteItems(Set.of(ledger, topic)));
    var s = editor.state().snapshot();
    assertTrue(s.item(dependency).isEmpty(), "the supplier's deletion cascades to the dependency");
    assertTrue(s.item(bus).isEmpty(), "a bus left with one member cannot exist");
    assertTrue(
        item(billing).get("consumes").isEmpty(), "cleared: a list without members is absent");
    assertTrue(s.item(audit).isPresent());
    editor.undo();
    assertEquals(
        4,
        editor.state().snapshot().itemMap().values().stream()
            .filter(
                i ->
                    i.stereotype().name().equals("Service")
                        || i.stereotype().name().equals("Topic"))
            .count());
  }

  @Test
  void cascadingDeletionChecksRestrictionsOnlyAfterTheWholeClosureIsKnown() {
    var files = new TreeMap<String, byte[]>();
    var profile = ENV.packages().getLast();
    for (var path : profile.paths()) files.put(path, profile.bytes(path).orElseThrow());
    var service =
        new String(files.get("stereotypes/service.json"), StandardCharsets.UTF_8)
            .replace("\"onDelete\": \"clear\"", "\"onDelete\": \"cascade\"")
            .replace(
                "\"properties\": [",
                """
            "properties": [{
              "key": "dependsOnService", "label": "Depends on service",
              "type": {"reference": ["Service"], "onDelete": "cascade"}
            },
            """);
    files.put("stereotypes/service.json", service.getBytes(StandardCharsets.UTF_8));
    var compiled =
        Profiles.compile(TestProfiles.pack(files), Repository.empty(), Capabilities.none());
    assertTrue(compiled.ok(), compiled.problems().toString());
    for (boolean teamFirst : List.of(true, false)) {
      var ops = new UUID(0, teamFirst ? 1 : 2);
      var topic = new UUID(0, teamFirst ? 2 : 1);
      var team = new UUID(0, 3);
      var billing = new UUID(0, 4);
      var dependent = new UUID(0, 5);
      var e = new Editor(Snapshot.create(MODEL, "M", compiled.environment()));
      e.execute(new CreateItem(ops, s("Team"), MODEL, null, named("Operations")));
      e.execute(new CreateItem(topic, s("Topic"), MODEL, null, named("Topic")));
      e.execute(new CreateItem(team, s("Team"), MODEL, null, named("Payments")));
      e.execute(
          new CreateItem(
              billing,
              s("Service"),
              team,
              null,
              Map.of(
                  "name",
                  new Text("Billing"),
                  "onCall",
                  new Ref(ops),
                  "consumes",
                  new Many(List.of(new Ref(topic))))));
      e.execute(
          new CreateItem(
              dependent,
              s("Service"),
              team,
              null,
              Map.of(
                  "name",
                  new Text("Dependent"),
                  "onCall",
                  new Ref(ops),
                  "dependsOnService",
                  new Ref(billing))));
      var before = e.state().snapshot();
      assertEquals(
          Set.of(ops, topic, billing, dependent), e.previewDelete(List.of(ops, topic)).deleted());
      assertSame(before, e.state().snapshot(), "preview does not change the model");
      e.execute(DeleteItems.of(ops, topic));
      assertEquals(Set.of(MODEL, team), e.state().snapshot().itemMap().keySet());
      assertEquals(List.of(), e.state().structuralFindings());
      e.undo();
      assertEquals(before.itemMap(), e.state().snapshot().itemMap());
    }
  }

  @Test
  void recipesCreateItemsAndViewsInOneTransaction() {
    var diagram =
        editor
            .execute(
                new CreateDiagram(
                    new DiagramTypeId(TestProfiles.SERVICES, "ServiceMap"), MODEL, "Map"))
            .created()
            .getFirst();
    var team =
        editor.execute(new RunRecipe(diagram, "newTeam", Map.of("owner", MODEL), Point.of(10, 10)));
    var teamId = team.created().getFirst();
    var a =
        editor.execute(
            new RunRecipe(diagram, "newService", Map.of("owner", teamId), Point.of(40, 60)));
    var b =
        editor.execute(
            new RunRecipe(diagram, "newService", Map.of("owner", teamId), Point.of(300, 60)));
    var serviceA = a.created().getFirst();
    var serviceB = b.created().getFirst();
    assertEquals(
        new Ref(teamId), item(serviceA).get("onCall").orElseThrow(), "recipe placeholders");
    var link =
        editor.execute(
            new RunRecipe(
                diagram, "dependsOn", Map.of("client", serviceA, "supplier", serviceB), null));
    var s = editor.state().snapshot();
    var edge =
        s.edges().values().stream()
            .filter(e -> e.itemId().equals(link.created().getFirst()))
            .findFirst()
            .orElseThrow();
    assertEquals(
        List.of("client", "supplier"), edge.ends().stream().map(EdgeView.End::role).toList());
    assertEquals(
        List.of(serviceA, serviceB),
        edge.endViews().stream().map(v -> s.nodes().get(v).itemId()).toList());
    assertEquals(List.of(), editor.state().structuralFindings());
    editor.undo();
    assertTrue(editor.state().snapshot().edges().isEmpty(), "the recipe is one undo step");

    var ineligible =
        assertThrows(
            CommandException.class,
            () ->
                editor.execute(new RunRecipe(diagram, "newService", Map.of("owner", MODEL), null)));
    assertEquals("RECIPE_INPUT", ineligible.code());
  }

  @Test
  void duplicationCopiesOutgoingConnectionsAndKeepsExternalTargets() {
    var team = create("Team", MODEL, "Payments");
    var billing = create("Service", team, "Billing");
    var ledger = create("Service", team, "Ledger");
    var audit = create("Service", team, "Audit");
    editor.execute(
        SetValue.of(billing, "endpoints", new Many(List.of(new Struct(null, new TreeMap<>())))));
    var outgoing =
        editor
            .execute(CreateConnection.between(ENV, s("DependsOn"), billing, ledger))
            .created()
            .getFirst();
    var incoming =
        editor
            .execute(CreateConnection.between(ENV, s("DependsOn"), audit, billing))
            .created()
            .getFirst();
    var copy = editor.execute(new DuplicateItems(Set.of(billing), null)).created().getFirst();
    var s = editor.state().snapshot();
    var copied = s.children(copy);
    assertEquals(1, copied.size(), "the outgoing dependency is copied");
    assertEquals(
        new Ref(ledger), copied.getFirst().get("supplier").orElseThrow(), "external target kept");
    assertNotEquals(outgoing, copied.getFirst().id());
    assertEquals(1, s.children(audit).size(), "the incoming dependency is not copied");
    assertEquals(new Ref(billing), s.item(incoming).orElseThrow().get("supplier").orElseThrow());
    var member = (Struct) ((Many) item(billing).get("endpoints").orElseThrow()).values().getFirst();
    var copiedMember =
        (Struct) ((Many) item(copy).get("endpoints").orElseThrow()).values().getFirst();
    assertNotEquals(member.memberId(), copiedMember.memberId(), "members get new identities");
  }

  @Test
  void staleRevisionsAndEnvironmentsAreRefused() {
    var preview = editor.preview(List.of(new CreateItem(s("Team"), MODEL, named("A"))));
    assertEquals(editor.state().environment(), preview.environment());
    assertEquals(0, editor.state().revision(), "a preview changes nothing");
    create("Team", MODEL, "B");
    assertThrows(
        StaleRevisionException.class,
        () -> editor.execute("x", 0L, null, List.of(new CreateItem(s("Team"), MODEL, named("A")))));
    var stale =
        assertThrows(
            StaleEnvironmentException.class,
            () ->
                editor.execute(
                    "x",
                    null,
                    "sha256:" + "0".repeat(64),
                    List.of(new CreateItem(s("Team"), MODEL, named("A")))));
    assertEquals("STALE_ENVIRONMENT", stale.code());
    var ok =
        editor.execute(
            "x",
            editor.state().revision(),
            preview.environment(),
            List.of(new CreateItem(s("Team"), MODEL, named("A"))));
    assertTrue(ok.changed());
    assertEquals(preview.environment(), ok.transaction().environment());
  }
}
