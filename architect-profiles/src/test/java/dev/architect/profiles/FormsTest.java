package dev.architect.profiles;

import static dev.architect.profiles.Fixtures.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.generic.Item;
import dev.architect.model.generic.Value.*;
import dev.architect.model.generic.ValuePath;
import dev.architect.profiles.Forms.*;
import java.util.*;
import org.junit.jupiter.api.Test;

/**
 * Descriptor-driven property forms (PM0-05, now on the milestone 1 contracts): structured
 * collections, enumerations and references are edited without stereotype-specific UI code, pickers
 * offer only valid targets, and invalid edits are reported at their path.
 */
class FormsTest {
  private final ProfileEnvironment env = services();
  private final Model m = new Model(env);
  private final Item landscape = m.add("Landscape", null, Map.of("name", text("Shop")));
  private final Item team = m.add("Team", landscape, Map.of("name", text("Core")));
  private final Item topic = m.add("Topic", landscape, Map.of("name", text("orders")));
  private final Item ledger =
      m.add("Service", team, Map.of("name", text("Ledger"), "tier", literal("data")));
  private final Item stripe =
      m.add(
          "ExternalService",
          team,
          Map.of("name", text("Stripe"), "tier", literal("edge"), "vendor", text("Stripe")));
  private final Item billing =
      m.add("Service", team, Map.of("name", text("Billing"), "tier", literal("core")));

  private Forms forms() {
    return new Forms(env, m.lookup());
  }

  @Test
  void theFormFollowsTheDescriptorsIncludingInheritedProperties() {
    var form = forms().form(billing);
    assertEquals(
        List.of("name", "notes", "tier", "onCall", "consumes", "endpoints"),
        form.stream().map(field -> field.path().toString()).toList());
    assertEquals(
        List.of("edge", "core", "data"), assertInstanceOf(Choice.class, form.get(2)).literals());
    assertEquals(List.of(team.id()), assertInstanceOf(Picker.class, form.get(3)).candidates());
    var endpoints = assertInstanceOf(Forms.Collection.class, form.get(5));
    assertTrue(endpoints.canAdd());
    assertEquals(List.of(), endpoints.members());
  }

  @Test
  void structuredMembersAreAddedEditedReorderedAndRemoved() {
    var forms = forms();
    var edit = forms.add(billing, ValuePath.of("endpoints"), m::newId);
    assertEquals(List.of(), edit.problems());
    edit = forms.add(edit.item(), ValuePath.of("endpoints"), m::newId);
    var item = edit.item();
    var first = (Struct) Values.get(item, ValuePath.parse("endpoints[0]")).orElseThrow();
    assertNotNull(first.memberId());
    assertEquals(Map.of("port", Int.of(8080), "protocol", literal("http")), first.fields());

    edit = forms.set(item, ValuePath.parse("endpoints[1].protocol"), literal("grpc"));
    edit = forms.set(edit.item(), ValuePath.parse("endpoints[1].path"), text("/v1"));
    assertEquals(List.of(), edit.problems());
    edit = forms.move(edit.item(), ValuePath.parse("endpoints[1]"), 0);
    var group = (Group) ((Forms.Collection) forms.form(edit.item()).get(5)).members().getFirst();
    assertEquals("endpoints[0]", group.path().toString());
    assertEquals(literal("grpc"), assertInstanceOf(Choice.class, group.fields().get(0)).value());

    assertEquals(
        List.of("TYPE_MISMATCH endpoints[1].port"),
        findings(
            forms
                .set(edit.item(), ValuePath.parse("endpoints[1].port"), text("eighty"))
                .problems()));
    assertEquals(
        List.of("UNKNOWN_LITERAL endpoints[0].protocol"),
        findings(
            forms
                .set(edit.item(), ValuePath.parse("endpoints[0].protocol"), literal("ftp"))
                .problems()));
    assertEquals(
        List.of("MISSING_VALUE endpoints[0].port"),
        findings(forms.set(edit.item(), ValuePath.parse("endpoints[0].port"), null).problems()));
    var removed = forms.remove(edit.item(), ValuePath.parse("endpoints[0]"));
    assertEquals(1, ((Many) removed.item().values().get("endpoints")).values().size());
  }

  @Test
  void referencePickersOfferValidTargetsAndOwnerDerivedEndsAreReadOnly() {
    var uses =
        m.add("DependsOn", billing, Map.of("supplier", ref(stripe), "critical", new Bool(false)));
    var supplier = (Picker) forms().form(uses).getFirst();
    assertEquals(
        new TreeSet<>(List.of(ledger.id(), stripe.id(), billing.id())),
        new TreeSet<>(supplier.candidates()),
        "services, specializations included");
    assertFalse(supplier.candidates().contains(topic.id()));

    var sketch = ConnectionsTest.umlSketch();
    var u = new Model(sketch);
    var pkg = u.add(ConnectionsTest.UML + ":Package", null, Map.of());
    var order = u.add(ConnectionsTest.UML + ":Class", pkg, Map.of());
    var line = u.add(ConnectionsTest.UML + ":Class", pkg, Map.of());
    var association =
        u.add(
            ConnectionsTest.UML + ":Association",
            order,
            Map.of(
                "memberEnd",
                many(
                    u.member(Map.of("aggregation", literal("none"), "navigable", new Bool(false))),
                    u.member(
                        Map.of(
                            "type",
                            ref(line),
                            "aggregation",
                            literal("none"),
                            "navigable",
                            new Bool(true))))));
    var ends = (Forms.Collection) new Forms(sketch, u.lookup()).form(association).get(1);
    var ownerEnd = (Picker) ((Group) ends.members().get(0)).fields().get(1);
    assertFalse(ownerEnd.editable());
    assertEquals(new Ref(order.id()), ownerEnd.value());
    assertTrue(((Picker) ((Group) ends.members().get(1)).fields().get(1)).editable());
  }
}
