package dev.architect.profile.sysml2;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.generic.CreateItem;
import dev.architect.commands.generic.SetValue;
import dev.architect.model.generic.StereotypeId;
import dev.architect.model.generic.Value;
import dev.architect.model.generic.Value.*;
import dev.architect.profiles.Finding;
import dev.architect.validation.SnapshotValidator;
import java.util.*;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

/**
 * Each declarative constraint of the SysML profile, violated and satisfied by one edit of the
 * vehicle model, which itself has no findings.
 */
class Sysml2RulesTest {
  /** The sorted codes of the findings of the vehicle model after {@code edit}. */
  static List<String> codes(Consumer<Sysml2Vehicle> edit) {
    var vehicle = Sysml2Vehicle.build();
    edit.accept(vehicle);
    return new SnapshotValidator()
        .all(vehicle.snapshot()).stream().map(Finding::code).sorted().toList();
  }

  static UUID create(Sysml2Vehicle v, String kind, UUID owner, Map<String, Value> values) {
    return v.editor
        .execute(
            new CreateItem(
                null,
                kind.contains(":")
                    ? StereotypeId.parse(kind)
                    : new StereotypeId(Sysml2Profile.NS, kind),
                owner,
                null,
                values))
        .created()
        .getFirst();
  }

  static void set(Sysml2Vehicle v, UUID item, String key, Value value) {
    v.editor.execute(SetValue.of(item, key, value));
  }

  static Many refs(UUID... ids) {
    return new Many(Arrays.stream(ids).map(id -> (Value) new Ref(id)).toList());
  }

  static UUID succession(Sysml2Vehicle v, UUID first, UUID then) {
    return create(
        v,
        "SuccessionAsUsage",
        v.id("ProvidePower"),
        Map.of("first", new Ref(first), "then", new Ref(then)));
  }

  @Test
  void theVehicleModelHasNoFindings() {
    assertEquals(List.of(), codes(v -> {}));
  }

  @Test
  void specializationCyclesAndSelfSpecializationAreReported() {
    assertEquals(
        List.of("SPECIALIZATION_CYCLE", "SPECIALIZATION_CYCLE"),
        codes(
            v ->
                create(
                    v,
                    "org.architect.kerml:Subclassification",
                    v.id("Vehicle"),
                    Map.of(
                        "specific",
                        new Ref(v.id("Vehicle")),
                        "general",
                        new Ref(v.id("ElectricVehicle"))))));
    assertEquals(
        List.of("SELF_SPECIALIZATION", "SPECIALIZATION_CYCLE"),
        codes(
            v ->
                create(
                    v,
                    "org.architect.kerml:Subclassification",
                    v.id("Engine"),
                    Map.of(
                        "specific", new Ref(v.id("Engine")), "general", new Ref(v.id("Engine"))))));
  }

  @Test
  void subsettingAndRedefinitionCyclesAreReported() {
    assertEquals(
        List.of("SUBSETTING_CYCLE", "SUBSETTING_CYCLE"),
        codes(
            v -> {
              set(v, v.id("engine"), "subsets", refs(v.id("wheels")));
              set(v, v.id("wheels"), "subsets", refs(v.id("engine")));
            }));
    assertEquals(List.of(), codes(v -> set(v, v.id("engine"), "subsets", refs(v.id("wheels")))));
    assertEquals(
        List.of("REDEFINITION_CYCLE"),
        codes(v -> set(v, v.id("engine"), "redefines", refs(v.id("engine")))));
  }

  @Test
  void aPartMustBeDefinedByAPartDefinitionWhenItIsDefined() {
    assertEquals(
        List.of("PART_USAGE_PART_DEFINITION"),
        codes(
            v -> {
              var fuel = create(v, "ItemDefinition", v.root, Map.of("name", new Text("Fuel")));
              set(v, v.id("engine"), "types", refs(fuel));
            }));
    assertEquals(
        List.of(),
        codes(
            v -> {
              var fuel = create(v, "ItemDefinition", v.root, Map.of("name", new Text("Fuel")));
              set(v, v.id("engine"), "types", refs(fuel, v.id("Engine")));
            }));
  }

  @Test
  void membersOfANamespaceMustBeDistinguishable() {
    assertEquals(
        List.of("DISTINGUISHABLE_MEMBERS", "DISTINGUISHABLE_MEMBERS"),
        codes(v -> create(v, "PartUsage", v.id("Vehicle"), Map.of("name", new Text("engine")))));
    assertEquals(
        List.of(),
        codes(v -> create(v, "PartUsage", v.id("Engine"), Map.of("name", new Text("engine")))));
  }

  @Test
  void bindingsAndFlowsHaveExactlyTwoEnds() {
    assertEquals(
        List.of("BINARY_CONNECTOR"),
        codes(
            v -> {
              create(
                  v,
                  "BindingConnectorAsUsage",
                  v.id("Vehicle"),
                  Map.of(
                      "ends",
                      new Many(
                          List.of(
                              end(1, v.id("engine")),
                              end(2, v.id("wheels")),
                              end(3, v.id("mass"))))));
            }));
  }

  /** A connector end with a fixed member ID. */
  static Struct end(int member, UUID feature) {
    return new Struct(
        new UUID(0xe0d, member),
        new TreeMap<String, Value>(Map.of("chain", new Many(List.of(new Ref(feature))))));
  }

  @Test
  void controlNodesLimitTheirSuccessions() {
    assertEquals(
        List.of("FORK_NODE_INCOMING"),
        codes(v -> succession(v, v.id("amplifyTorque"), v.id("fork"))));
    assertEquals(
        List.of("JOIN_NODE_OUTGOING"),
        codes(
            v -> {
              var join =
                  create(v, "JoinNode", v.id("ProvidePower"), Map.of("name", new Text("join")));
              succession(v, join, v.id("amplifyTorque"));
              succession(v, join, v.id("distributeTorque"));
            }));
    assertEquals(
        List.of("DECISION_NODE_INCOMING"),
        codes(
            v -> {
              var decide =
                  create(
                      v, "DecisionNode", v.id("ProvidePower"), Map.of("name", new Text("decide")));
              succession(v, v.id("amplifyTorque"), decide);
              succession(v, v.id("distributeTorque"), decide);
            }));
    assertEquals(
        List.of("MERGE_NODE_OUTGOING"),
        codes(
            v -> {
              var merge =
                  create(v, "MergeNode", v.id("ProvidePower"), Map.of("name", new Text("merge")));
              succession(v, merge, v.id("amplifyTorque"));
              succession(v, merge, v.id("distributeTorque"));
            }));
    assertEquals(
        List.of(),
        codes(
            v -> {
              var merge =
                  create(v, "MergeNode", v.id("ProvidePower"), Map.of("name", new Text("merge")));
              succession(v, v.id("amplifyTorque"), merge);
              succession(v, v.id("distributeTorque"), merge);
              succession(v, merge, v.id("generateTorque"));
            }));
  }

  @Test
  void featuresOfAPortDefinitionOtherThanPortsAreReferences() {
    assertEquals(
        List.of("PORT_DEFINITION_NONCOMPOSITE"),
        codes(
            v -> {
              var port = create(v, "PortDefinition", v.root, Map.of("name", new Text("FuelPort")));
              create(v, "ItemUsage", port, Map.of("name", new Text("fuel")));
            }));
    assertEquals(
        List.of(),
        codes(
            v -> {
              var port = create(v, "PortDefinition", v.root, Map.of("name", new Text("FuelPort")));
              create(
                  v,
                  "ItemUsage",
                  port,
                  Map.of("name", new Text("fuel"), "isReference", new Bool(true)));
              create(v, "AttributeUsage", port, Map.of("name", new Text("pressure")));
              create(v, "PortUsage", port, Map.of("name", new Text("inner")));
            }));
  }
}
