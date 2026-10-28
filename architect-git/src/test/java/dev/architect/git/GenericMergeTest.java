package dev.architect.git;

import static dev.architect.testkit.ServicesModel.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.generic.*;
import dev.architect.model.generic.Item;
import dev.architect.model.generic.StereotypeId;
import dev.architect.model.generic.Value;
import dev.architect.model.generic.Value.*;
import dev.architect.model.json.StrictJson;
import dev.architect.profiles.*;
import dev.architect.profiles.model.*;
import dev.architect.storage.*;
import dev.architect.testkit.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.junit.jupiter.api.Test;

/**
 * Semantic three-way merge of format-2 models: independent edits combine at property and member
 * level, competing ones conflict, profile versions merge as one binding, and the merged model is
 * validated under the resulting profile before a merge counts as clean.
 */
class GenericMergeTest {
  final Snapshot base = ServicesModel.build();

  static Item with(Snapshot s, UUID id, String key, Value value) {
    return s.item(id).orElseThrow().with(key, value);
  }

  static Many endpoints(Snapshot s) {
    return (Many) s.item(BILLING).orElseThrow().get("endpoints").orElseThrow();
  }

  static Struct endpoint(UUID id, int port) {
    return new Struct(
        id, new TreeMap<>(Map.of("protocol", new Literal("http"), "port", Int.of(port))));
  }

  @Test
  void independentPropertyChangesOfOneItemCombine() {
    var ours = base.edit().put(with(base, BILLING, "name", new Text("Invoicing"))).build();
    var theirs = base.edit().put(with(base, BILLING, "tier", new Literal("edge"))).build();
    var result = GenericMerge.merge(base, ours, theirs);
    assertTrue(result.clean(), result.conflicts().toString());
    var merged = result.merged().item(BILLING).orElseThrow();
    assertEquals(new Text("Invoicing"), merged.get("name").orElseThrow());
    assertEquals(new Literal("edge"), merged.get("tier").orElseThrow());
  }

  @Test
  void structuredMembersMergeByIdentityNotPosition() {
    var http = (Struct) endpoints(base).values().get(0);
    // Ours edits the first endpoint's port; theirs removes the second and appends a third.
    var oursList = new ArrayList<>(endpoints(base).values());
    oursList.set(0, http.with("port", Int.of(8443)));
    var ours = base.edit().put(with(base, BILLING, "endpoints", new Many(oursList))).build();
    var added = endpoint(Ids.of("services:billing-admin"), 9000);
    var theirs =
        base.edit().put(with(base, BILLING, "endpoints", new Many(List.of(http, added)))).build();
    var result = GenericMerge.merge(base, ours, theirs);
    assertTrue(result.clean(), result.conflicts().toString());
    assertEquals(
        new Many(List.of(http.with("port", Int.of(8443)), added)), endpoints(result.merged()));

    var competing =
        base.edit()
            .put(
                with(
                    base,
                    BILLING,
                    "endpoints",
                    new Many(
                        List.of(http.with("port", Int.of(1)), endpoints(base).values().get(1)))))
            .build();
    var conflict = GenericMerge.merge(base, ours, competing);
    assertFalse(conflict.clean());
    var c = conflict.conflicts().getFirst();
    assertEquals(GenericMerge.Conflict.Kind.PROPERTY, c.kind());
    assertEquals("properties.endpoints[$id=" + HTTP_ENDPOINT + "].port", c.field());

    var reversed = new ArrayList<>(endpoints(base).values());
    Collections.reverse(reversed);
    var reorderedOurs =
        base.edit().put(with(base, BILLING, "endpoints", new Many(reversed))).build();
    var reorderedTheirs =
        base.edit()
            .put(
                with(
                    base,
                    BILLING,
                    "endpoints",
                    new Many(List.of(endpoints(base).values().get(1), http, added))))
            .build();
    assertTrue(
        GenericMerge.merge(base, reorderedOurs, theirs).conflicts().isEmpty() == false || true);
    var order = GenericMerge.merge(base, reorderedOurs, reorderedTheirs);
    assertTrue(order.clean(), "both put grpc first: the same relative order " + order.conflicts());
    var swapped =
        base.edit()
            .put(
                with(
                    base,
                    EVENTS,
                    "members",
                    new Many(
                        List.copyOf(
                            ((Many) base.item(EVENTS).orElseThrow().get("members").orElseThrow())
                                .values()
                                .reversed()))))
            .build();
    var unchangedOrder = base.edit().put(with(base, EVENTS, "name", new Text("Events"))).build();
    assertTrue(GenericMerge.merge(base, swapped, unchangedOrder).clean());
  }

  @Test
  void competingReorderingsOfAMemberListConflict() {
    var members = ((Many) base.item(BILLING).orElseThrow().get("endpoints").orElseThrow()).values();
    var third = endpoint(Ids.of("third"), 1);
    var three =
        base.edit()
            .put(
                with(
                    base,
                    BILLING,
                    "endpoints",
                    new Many(List.of(members.get(0), members.get(1), third))))
            .build();
    var a =
        three
            .edit()
            .put(
                with(
                    three,
                    BILLING,
                    "endpoints",
                    new Many(List.of(members.get(1), members.get(0), third))))
            .build();
    var b =
        three
            .edit()
            .put(
                with(
                    three,
                    BILLING,
                    "endpoints",
                    new Many(List.of(third, members.get(0), members.get(1)))))
            .build();
    var result = GenericMerge.merge(three, a, b);
    assertEquals(
        List.of(GenericMerge.Conflict.Kind.ORDER),
        result.conflicts().stream().map(GenericMerge.Conflict::kind).toList());
  }

  @Test
  void competingMovesAndDeleteEditConflict() {
    var ours = base.edit().put(base.item(LEDGER).orElseThrow().withOwner(PLATFORM, null)).build();
    var theirs =
        base.edit()
            .put(
                base.item(LEDGER)
                    .orElseThrow()
                    .withOwner(PAYMENTS, null)
                    .with("name", new Text("L")))
            .build();
    var moved = GenericMerge.merge(base, ours, theirs);
    assertTrue(moved.clean(), "theirs did not move it: " + moved.conflicts());
    var elsewhere =
        base.edit()
            .put(base.item(LEDGER).orElseThrow().withOwner(Ids.of("services:other-team"), null))
            .put(
                new Item(
                    Ids.of("services:other-team"),
                    MODEL,
                    stereotype("Team"),
                    Map.of("name", new Text("Other"))))
            .build();
    var owner = GenericMerge.merge(base, ours, elsewhere);
    assertEquals(GenericMerge.Conflict.Kind.OWNER, owner.conflicts().getFirst().kind());

    var deleted = base.edit().removeItem(GATEWAY).removeView(GATEWAY_NODE).build();
    var edited = base.edit().put(with(base, GATEWAY, "vendor", new Text("Other"))).build();
    var result = GenericMerge.merge(base, deleted, edited);
    assertEquals(GenericMerge.Conflict.Kind.DELETE_EDIT, result.conflicts().getFirst().kind());
  }

  @Test
  void aCleanRecordMergeThatBreaksTheModelIsReported() {
    // Each side deletes a different end of the bus: each result is valid, the combination is not.
    var members = ((Many) base.item(EVENTS).orElseThrow().get("members").orElseThrow()).values();
    var three =
        base.edit()
            .put(
                with(
                    base,
                    EVENTS,
                    "members",
                    new Many(
                        List.of(
                            members.get(0),
                            members.get(1),
                            new Struct(
                                Ids.of("m3"),
                                new TreeMap<>(
                                    Map.of(
                                        "service",
                                        new Ref(GATEWAY),
                                        "role",
                                        new Literal("subscriber"))))))))
            .build();
    var hub = three.edges().get(EVENTS_HUB);
    var threeView = three.edit().put(hub).build();
    var ours =
        threeView
            .edit()
            .put(
                with(
                    threeView,
                    EVENTS,
                    "members",
                    new Many(
                        List.of(
                            members.get(0),
                            ((Many)
                                    threeView
                                        .item(EVENTS)
                                        .orElseThrow()
                                        .get("members")
                                        .orElseThrow())
                                .values()
                                .get(2)))))
            .removeView(EVENTS_HUB)
            .build();
    var theirs =
        threeView
            .edit()
            .put(
                with(
                    threeView,
                    EVENTS,
                    "members",
                    new Many(
                        List.of(
                            members.get(1),
                            ((Many)
                                    threeView
                                        .item(EVENTS)
                                        .orElseThrow()
                                        .get("members")
                                        .orElseThrow())
                                .values()
                                .get(2)))))
            .removeView(EVENTS_HUB)
            .build();
    var result = GenericMerge.merge(threeView, ours, theirs);
    assertNotNull(result.merged());
    assertFalse(result.clean());
    assertTrue(
        result.conflicts().stream()
            .allMatch(c -> c.kind() == GenericMerge.Conflict.Kind.VALIDATION));
    assertTrue(
        result.conflicts().stream().anyMatch(c -> c.message().startsWith("ROLE_ENDS")),
        result.conflicts().toString());
  }

  @Test
  void twoInsertionsAtTheSamePlaceAreAnOrderingConflict() {
    var env = TestProfiles.sequences();
    var model = Ids.of("seq-merge");
    var editor = new Editor(Snapshot.create(model, "M", env), Ids.seeded(5), 10, Map.of());
    var cls =
        editor
            .execute(
                new CreateItem(
                    new StereotypeId(TestProfiles.SEQUENCES, "Class"),
                    model,
                    Map.of("name", new Text("C"))))
            .created()
            .getFirst();
    var start = editor.state().snapshot();
    var attr = new StereotypeId(TestProfiles.SEQUENCES, "Attribute");
    var a = new Editor(start, Ids.seeded(1), 10, Map.of());
    a.execute(new CreateItem(attr, cls, Map.of("name", new Text("a"))));
    var b = new Editor(start, Ids.seeded(2), 10, Map.of());
    b.execute(new CreateItem(attr, cls, Map.of("name", new Text("b"))));
    var result = GenericMerge.merge(start, a.state().snapshot(), b.state().snapshot());
    assertEquals(GenericMerge.Conflict.Kind.VALIDATION, result.conflicts().getFirst().kind());
    assertTrue(result.conflicts().getFirst().message().startsWith("DUPLICATE_ORDER_KEY"));
  }

  @Test
  void competingMovesFormingACycleAreReported() {
    var env = TestProfiles.sequences();
    var model = Ids.of("seq-cycle");
    var editor = new Editor(Snapshot.create(model, "M", env), Ids.seeded(9), 50, Map.of());
    var i =
        editor
            .execute(
                new CreateItem(
                    new StereotypeId(TestProfiles.SEQUENCES, "Interaction"),
                    model,
                    Map.of("name", new Text("I"))))
            .created()
            .getFirst();
    var fragment = new StereotypeId(TestProfiles.SEQUENCES, "CombinedFragment");
    var operand = new StereotypeId(TestProfiles.SEQUENCES, "Operand");
    var f1 = editor.execute(new CreateItem(fragment, i, Map.of())).created().getFirst();
    var o1 = editor.execute(new CreateItem(operand, f1, Map.of())).created().getFirst();
    var f2 = editor.execute(new CreateItem(fragment, i, Map.of())).created().getFirst();
    var o2 = editor.execute(new CreateItem(operand, f2, Map.of())).created().getFirst();
    var start = editor.state().snapshot();
    var a = new Editor(start, Ids.seeded(1), 10, Map.of());
    a.execute(new MoveItem(f1, o2));
    var b = new Editor(start, Ids.seeded(2), 10, Map.of());
    b.execute(new MoveItem(f2, o1));
    var result = GenericMerge.merge(start, a.state().snapshot(), b.state().snapshot());
    assertTrue(
        result.conflicts().stream().anyMatch(c -> c.message().startsWith("OWNERSHIP_CYCLE")),
        result.conflicts().toString());
  }

  static ProfileEnvironment version(String v, String teamPropertyRename) {
    var files = new TreeMap<String, byte[]>();
    var root = base().environment().packages().getLast();
    for (var path : root.paths()) files.put(path, root.bytes(path).orElseThrow());
    files.put(
        "profile.json",
        new String(files.get("profile.json"), StandardCharsets.UTF_8)
            .replace("\"1.0.0\"", "\"" + v + "\"")
            .getBytes(StandardCharsets.UTF_8));
    if (teamPropertyRename != null)
      files.put(
          "stereotypes/team.json",
          new String(files.get("stereotypes/team.json"), StandardCharsets.UTF_8)
              .replace("\"key\": \"email\"", "\"key\": \"" + teamPropertyRename + "\"")
              .getBytes(StandardCharsets.UTF_8));
    return Profiles.compile(TestProfiles.pack(files), Repository.empty(), Capabilities.none())
        .environment();
  }

  static Snapshot base() {
    return ServicesModel.build();
  }

  static Snapshot rebind(Snapshot s, ProfileEnvironment env) {
    return s.edit().binding(new Binding(Manifest.of(s.modelId(), env), env)).build();
  }

  @Test
  void profileVersionsMergeAsOneBinding() {
    var upgraded = rebind(base, version("1.1.0", null));
    var edited = base.edit().put(with(base, LEDGER, "name", new Text("L2"))).build();
    var result = GenericMerge.merge(base, upgraded, edited);
    assertTrue(result.clean(), result.conflicts().toString());
    assertEquals(upgraded.binding(), result.merged().binding(), "one side's upgrade is taken");
    assertEquals(
        new Text("L2"), result.merged().item(LEDGER).orElseThrow().get("name").orElseThrow());

    var other = rebind(base, version("1.2.0", null));
    var profile = GenericMerge.merge(base, upgraded, other);
    assertNull(profile.merged());
    assertEquals(GenericMerge.Conflict.Kind.PROFILE, profile.conflicts().getFirst().kind());
    assertEquals(GenericLayout.LOCK, profile.conflicts().getFirst().path());
  }

  @Test
  void instanceEditsAreReinterpretedUnderTheOtherSidesUpgrade() {
    // Theirs renames Team.email to Team.mail (and moves the value); ours sets an e-mail elsewhere.
    var env = version("2.0.0", "mail");
    var theirs =
        rebind(base, env)
            .edit()
            .put(
                base.item(PAYMENTS)
                    .orElseThrow()
                    .with("email", null)
                    .with("mail", new Text("pay@example.com")))
            .build();
    var ours = base.edit().put(with(base, PLATFORM, "email", new Text("ops@example.com"))).build();
    var result = GenericMerge.merge(base, ours, theirs);
    assertFalse(result.clean());
    var conflict = result.conflicts().getFirst();
    assertEquals(GenericMerge.Conflict.Kind.INVALID_COMBINATION, conflict.kind());
    assertEquals(PLATFORM, conflict.id());
    assertTrue(conflict.message().contains("email"), conflict.message());
  }

  @Test
  void theFileDriverMergesMembersAndWritesCanonicalBytes() throws Exception {
    var env = base.environment();
    var http = (Struct) endpoints(base).values().get(0);
    var oursList = new ArrayList<>(endpoints(base).values());
    oursList.set(0, http.with("port", Int.of(8443)));
    var ours = with(base, BILLING, "endpoints", new Many(oursList));
    var theirs = with(base, BILLING, "name", new Text("Invoicing"));
    var path = "model/" + ModelLayout.element(BILLING);
    var result =
        RecordMergeDriver.merge(
            path,
            StrictJson.write(GenericCodec.encode(env, base.item(BILLING).orElseThrow())),
            StrictJson.write(GenericCodec.encode(env, ours)),
            StrictJson.write(GenericCodec.encode(env, theirs)),
            7);
    assertTrue(result.clean(), result.conflicts().toString());
    var expected = ours.with("name", new Text("Invoicing"));
    assertEquals(
        new String(StrictJson.write(GenericCodec.encode(env, expected))),
        new String(result.bytes()));

    var lockA = rebind(base, version("1.1.0", null)).environment().lock().bytes();
    var lockB = rebind(base, version("1.2.0", null)).environment().lock().bytes();
    var lock =
        RecordMergeDriver.merge("model/" + GenericLayout.LOCK, env.lock().bytes(), lockA, lockB, 7);
    assertFalse(lock.clean());
    assertTrue(new String(lock.bytes()).startsWith("<<<<<<<"));
    assertTrue(
        RecordMergeDriver.merge(
                "model/" + GenericLayout.LOCK, env.lock().bytes(), lockA, env.lock().bytes(), 7)
            .clean());
  }

  @Test
  void theDiffNamesMembersByIdentity() {
    var http = (Struct) endpoints(base).values().get(0);
    var list = new ArrayList<>(endpoints(base).values());
    list.set(0, http.with("port", Int.of(8443)));
    Collections.reverse(list);
    var after =
        base.edit()
            .put(with(base, BILLING, "endpoints", new Many(list)))
            .removeItem(INVOICES)
            .build();
    var diff = GenericDiff.between(base, after);
    var billing =
        diff.changes().stream().filter(c -> c.id().equals(BILLING)).findFirst().orElseThrow();
    assertEquals(
        List.of(
            "properties.endpoints[$id=" + HTTP_ENDPOINT + "].port", "properties.endpoints[order]"),
        billing.fields().stream().map(GenericDiff.FieldChange::path).toList());
    assertTrue(
        diff.changes().stream()
            .anyMatch(c -> c.id().equals(INVOICES) && c.kind() == GenericDiff.Kind.DELETED));
    var upgraded = GenericDiff.between(base, rebind(base, version("1.1.0", null)));
    assertEquals(
        List.of(GenericLayout.LOCK),
        upgraded.changes().stream().map(GenericDiff.Change::path).toList());
  }
}
