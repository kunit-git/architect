package dev.architect.profile.sysml2;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.generic.Item;
import dev.architect.model.generic.ItemLookup;
import dev.architect.model.generic.StereotypeId;
import dev.architect.model.generic.Value;
import dev.architect.model.generic.Value.*;
import java.util.*;
import org.junit.jupiter.api.Test;

/** The texts of capability org.architect.sysml2.text/1. */
class Sysml2TextTest {
  static final UUID ENGINE = UUID.fromString("00000000-0000-0000-0000-000000000001");
  static final UUID PART = UUID.fromString("00000000-0000-0000-0000-000000000002");
  static final UUID BASE = UUID.fromString("00000000-0000-0000-0000-000000000003");
  static final UUID PORT = UUID.fromString("00000000-0000-0000-0000-000000000004");

  static Item item(UUID id, String kind, Map<String, Value> values) {
    return new Item(id, null, new StereotypeId(Sysml2Profile.NS, kind), values);
  }

  static Many refs(UUID... ids) {
    return new Many(Arrays.stream(ids).map(id -> (Value) new Ref(id)).toList());
  }

  final ItemLookup model =
      ItemLookup.of(
          List.of(
              item(ENGINE, "PartDefinition", Map.of("name", new Text("Engine"))),
              item(BASE, "PartUsage", Map.of("name", new Text("parts"))),
              item(PORT, "PortDefinition", Map.of("name", new Text("DrivePort")))));

  /** The declaration of {@code item} in {@link #model}, names as the resolver finds them. */
  String declaration(Item item) {
    var all = new ArrayList<>(model.items());
    all.add(item);
    var env = Sysml2Environments.sysml();
    return Sysml2Text.declaration(
        dev.architect.profile.kerml.semantics.Kerml.of(env, ItemLookup.of(all)), item);
  }

  static String label(
      dev.architect.profiles.ProfileEnvironment env, ItemLookup model, Item transition) {
    return Sysml2Text.transitionLabel(
        env, dev.architect.profile.kerml.semantics.Kerml.of(env, model), model, transition);
  }

  @Test
  void displayNamesCombineShortNameAndName() {
    assertEquals(
        "Engine",
        Sysml2Text.displayName(item(PART, "PartUsage", Map.of("name", new Text("Engine")))));
    assertEquals(
        "<R1> Mass",
        Sysml2Text.displayName(
            item(
                PART,
                "RequirementDefinition",
                Map.of("name", new Text("Mass"), "shortName", new Text("R1")))));
    assertEquals(
        "<R1>",
        Sysml2Text.displayName(
            item(PART, "RequirementDefinition", Map.of("shortName", new Text("R1")))));
    assertEquals("", Sysml2Text.displayName(item(PART, "PartUsage", Map.of())));
  }

  @Test
  void declarationsFollowTheTextualNotationOrder() {
    var engine =
        item(
            PART,
            "PartUsage",
            Map.of(
                "name", new Text("engine"),
                "types", refs(ENGINE),
                "multiplicity", new Text("1..2"),
                "subsets", refs(BASE),
                "value", new Text("e1")));
    assertEquals("engine : Engine [1..2] :> parts = e1", declaration(engine));
    var redefined =
        item(
            PART,
            "PartUsage",
            Map.of("redefines", refs(BASE), "value", new Text("x"), "isDefault", new Bool(true)));
    assertEquals(":>> parts default = x", declaration(redefined));
    var initial =
        item(
            PART,
            "AttributeUsage",
            Map.of("name", new Text("speed"), "value", new Text("0"), "isInitial", new Bool(true)));
    assertEquals("speed := 0", declaration(initial));
    var reference =
        item(PART, "ReferenceUsage", Map.of("name", new Text("r"), "references", new Ref(BASE)));
    assertEquals("r ::> parts", declaration(reference));
  }

  @Test
  void conjugatedPortTypingsAreMarkedAndDanglingReferencesShown() {
    var port =
        item(
            PART,
            "PortUsage",
            Map.of(
                "name", new Text("p"),
                "types", refs(PORT, UUID.fromString("00000000-0000-0000-0000-0000000000ff")),
                "isConjugated", new Bool(true)));
    // A semantic error stays visible rather than producing a plausible label (SV2-13).
    assertEquals("p : ~DrivePort, ~(unresolved)", declaration(port));
  }

  @Test
  void transitionLabelsShowTriggerGuardAndEffect() {
    var env = Sysml2Environments.sysml();
    var t = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
    var transition = item(t, "TransitionUsage", Map.of());
    var trigger = child(t, "trigger", "AcceptActionUsage", Map.of("payload", new Text("Start")));
    var guard =
        new Item(
            UUID.fromString("00000000-0000-0000-0000-0000000000a3"),
            t,
            "guard",
            new StereotypeId(dev.architect.profile.kerml.KermlProfile.NS, "BooleanExpression"),
            new TreeMap<String, Value>(Map.of("result", new Text("ready"))));
    var effect = child(t, "effect", "SendActionUsage", Map.of("payload", new Text("new Log()")));
    var all = ItemLookup.of(List.of(transition, trigger, guard, effect));
    assertEquals("accept Start [ready] / send new Log()", label(env, all, transition));
    assertEquals("[ready]", label(env, ItemLookup.of(List.of(transition, guard)), transition));
    assertEquals("", label(env, ItemLookup.of(List.of(transition)), transition));
  }

  private static int children;

  static Item child(UUID owner, String role, String kind, Map<String, Value> values) {
    return new Item(
        new UUID(0xc41d, ++children),
        owner,
        role,
        new StereotypeId(Sysml2Profile.NS, kind),
        new TreeMap<>(values));
  }

  @Test
  void documentationIsWrappedAtWordBoundaries() {
    assertEquals(List.of(), Sysml2Text.docLines(""));
    assertEquals(
        List.of(
            "The total mass of the vehicle shall not", "exceed 2000 kg.", "", "Second paragraph."),
        Sysml2Text.docLines(
            "The total mass of the vehicle shall not exceed 2000 kg.\n\nSecond paragraph."));
    var word = "x".repeat(Sysml2Text.DOC_WIDTH + 5);
    assertEquals(List.of("a", word, "b"), Sysml2Text.docLines("a " + word + " b"));
  }

  @Test
  void theDerivedPropertiesOfTheVehicleModelAreComputed() {
    var vehicle = Sysml2Vehicle.build();
    var s = vehicle.snapshot();
    var env = Sysml2Environments.sysml();
    assertEquals(
        Optional.of(new Text("wheels : Wheel [4]")),
        env.value(s, s.item(vehicle.id("wheels")).orElseThrow(), "declaration"));
    assertEquals(
        Optional.of(new Text("<R1> MassRequirement")),
        env.value(s, s.item(vehicle.id("MassRequirement")).orElseThrow(), "displayName"));
  }
}
