package dev.architect.profiles;

import static dev.architect.profiles.Fixtures.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.generic.Item;
import dev.architect.model.generic.Value.*;
import dev.architect.model.generic.ValuePath;
import dev.architect.model.json.StrictJson;
import dev.architect.profiles.ValueType.ReferencePolicy;
import dev.architect.profiles.Values.Removal;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.junit.jupiter.api.Test;

/**
 * Typed values (PM0-01, now on the milestone 1 contracts): references are found structurally at any
 * depth by one traversal that indexing, deletion and copying share; text containing a UUID is never
 * one; canonical JSON keeps exact types.
 */
class ValuesTest {
  private final ProfileEnvironment env = services();
  private final Model m = new Model(env);
  private final Item landscape = m.add("Landscape", null, Map.of("name", text("Shop")));
  private final Item team = m.add("Team", landscape, Map.of("name", text("Payments")));
  private final Item orders = m.add("Topic", landscape, Map.of("name", text("orders")));
  private final Item refunds = m.add("Topic", landscape, Map.of("name", text("refunds")));
  private final Item ledger =
      m.add(
          "Service",
          team,
          Map.of("name", text("Ledger"), "tier", literal("data"), "onCall", ref(team)));
  private final Item billing =
      m.add(
          "Service",
          team,
          Map.of(
              "name", text("Billing"),
              "tier", literal("core"),
              // Text that happens to be the ID of another item.
              "notes", text(ledger.id().toString()),
              "onCall", ref(team),
              "consumes", many(ref(orders), ref(refunds)),
              "endpoints",
                  many(
                      m.member(Map.of("protocol", literal("http"), "port", Int.of(443))),
                      m.member(
                          Map.of(
                              "protocol",
                              literal("grpc"),
                              "port",
                              Int.of(9090),
                              "timeout",
                              new Decimal(new BigDecimal("1.50")))))));
  private final Item bus =
      m.add(
          "Bus",
          landscape,
          Map.of(
              "name", text("Events"),
              "members",
                  many(
                      m.member(Map.of("service", ref(billing), "role", literal("publisher"))),
                      m.member(Map.of("service", ref(ledger), "role", literal("subscriber"))))));

  @Test
  void referencesAreFoundStructurallyAndTextIsNotAReference() {
    var refs = Values.references(env, billing);
    assertEquals(
        List.of("consumes[0]", "consumes[1]", "onCall"),
        refs.stream().map(r -> r.path().toString()).sorted().toList());
    assertTrue(refs.stream().noneMatch(r -> r.target().equals(ledger.id())));
    var nested = Values.references(env, bus);
    assertEquals(
        List.of("members[0].service", "members[1].service"),
        nested.stream().map(r -> r.path().toString()).toList());
    assertEquals(ReferencePolicy.CASCADE, nested.getFirst().policy());
    assertEquals(List.of(), m.checkAll());
  }

  @Test
  void deletionAppliesTheDeclaredPolicyAtThePathItFinds() {
    var cleared =
        assertInstanceOf(
                Removal.Updated.class, Values.removeReferencesTo(env, billing, orders.id()))
            .item();
    assertEquals(
        many(ref(refunds)), cleared.values().get("consumes"), "cleared from the list, order kept");
    assertEquals(
        new Removal.Refused(ValuePath.of("onCall")),
        Values.removeReferencesTo(env, billing, team.id()));
    var withoutLedger =
        assertInstanceOf(Removal.Updated.class, Values.removeReferencesTo(env, bus, ledger.id()))
            .item();
    assertEquals(
        1,
        ((Many) withoutLedger.values().get("members")).values().size(),
        "the member, not the bus");
    assertEquals(new Removal.Unchanged(), Values.removeReferencesTo(env, billing, ledger.id()));
    var dependency =
        m.add("DependsOn", billing, Map.of("supplier", ref(ledger), "critical", new Bool(false)));
    assertEquals(
        new Removal.Cascade(ValuePath.of("supplier")),
        Values.removeReferencesTo(env, dependency, ledger.id()));
  }

  @Test
  void duplicationRemapsCopiedTargetsKeepsExternalOnesAndRenewsMemberIds() {
    var copies = Map.of(billing.id(), m.newId(), bus.id(), m.newId(), ledger.id(), m.newId());
    var busCopy = Values.remap(env, bus, copies, m::newId);
    assertEquals(copies.get(bus.id()), busCopy.id());
    var members = ((Many) busCopy.values().get("members")).values();
    assertEquals(
        new Ref(copies.get(ledger.id())), ((Struct) members.get(1)).fields().get("service"));
    var oldMembers = ((Many) bus.values().get("members")).values();
    for (int i = 0; i < 2; i++)
      assertNotEquals(
          ((Struct) oldMembers.get(i)).memberId(), ((Struct) members.get(i)).memberId());
    var billingCopy = Values.remap(env, billing, copies, m::newId);
    assertEquals(new Ref(team.id()), billingCopy.values().get("onCall"), "external target kept");
    assertEquals(text(ledger.id().toString()), billingCopy.values().get("notes"), "text untouched");
  }

  @Test
  void canonicalJsonRoundTripsTypesExactlyAndRejectsMisshapenValues() throws Exception {
    var bytes = StrictJson.write(ValueCodec.encode(env, billing));
    var decoded = ValueCodec.decode(env, StrictJson.parse(bytes));
    assertEquals(billing, decoded);
    assertArrayEquals(bytes, StrictJson.write(ValueCodec.encode(env, decoded)));
    var json = new String(bytes, StandardCharsets.UTF_8);
    assertTrue(json.contains("1.50"), "decimal scale kept");
    assertTrue(json.indexOf("\"consumes\"") < json.indexOf("\"endpoints\""), "keys sorted");
    assertTrue(
        json.indexOf("\"ownerId\"") < json.indexOf("\"stereotype\""),
        "a rename or move changes one line");

    var broken = json.replace(orders.id().toString(), "not-a-uuid");
    assertEquals(
        "consumes[0]: not a canonical lowercase UUID",
        assertThrows(
                ValueFormatException.class, () -> ValueCodec.decode(env, StrictJson.parse(broken)))
            .getMessage());
    var unknown = json.replace("\"timeout\"", "\"retries\"");
    assertEquals(
        "endpoints[1].retries: unknown field",
        assertThrows(
                ValueFormatException.class, () -> ValueCodec.decode(env, StrictJson.parse(unknown)))
            .getMessage());
    var literal = json.replace("\"grpc\"", "\"ftp\"");
    assertThrows(
        ValueFormatException.class, () -> ValueCodec.decode(env, StrictJson.parse(literal)));
  }
}
