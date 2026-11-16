package dev.architect.profile.sysml2;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.generic.Editor;
import dev.architect.commands.generic.ImportItems;
import dev.architect.commands.generic.MoveItem;
import dev.architect.commands.generic.SetValue;
import dev.architect.model.generic.Item;
import dev.architect.model.generic.ItemLookup;
import dev.architect.model.generic.Value;
import dev.architect.model.generic.Value.Text;
import dev.architect.profile.kerml.mapping.StableIds;
import dev.architect.profile.kerml.mapping.TextReader;
import dev.architect.profile.kerml.syntax.Dialect;
import dev.architect.profile.kerml.syntax.Parser;
import dev.architect.profiles.Finding;
import dev.architect.profiles.model.Snapshot;
import dev.architect.testkit.Ids;
import dev.architect.validation.SnapshotValidator;
import java.util.*;
import org.junit.jupiter.api.Test;

/**
 * The KerML semantics capability on SysML models (ADR 0018; SV2-01, 04, 06, 07): names in
 * expressions resolve or are reported, multiplicities and typings are checked, members are
 * distinguishable, and renaming or moving an element rewrites the expressions that name it in the
 * same transaction. Each check has a valid and an invalid case.
 */
class Sysml2SemanticsTest {
  final java.util.function.Supplier<UUID> ids = Ids.seeded(21);
  final Editor editor =
      new Editor(
          Snapshot.create(ids.get(), "Semantics", Sysml2Environments.sysml()), ids, 100, Map.of());

  /** Reads {@code text} into the model, its top-level elements owned by the root. */
  void load(String text) {
    var parsed = Parser.parse(text, Dialect.SYSML);
    assertEquals(List.of(), parsed.diagnostics());
    var read =
        TextReader.read(
            Sysml2Environments.sysml(),
            Sysml2Language.SYSML,
            ItemLookup.of(List.of()),
            List.of(new TextReader.Source("text", parsed.root(), Dialect.SYSML)),
            "",
            key -> StableIds.of("Semantics", key));
    assertEquals(List.of(), read.problems());
    var root = editor.state().snapshot().modelId();
    var items = new ArrayList<Item>();
    for (var i : read.items())
      items.add(
          i.ownerId() != null
              ? i
              : new Item(
                  i.id(), root, null, i.order(), i.stereotype(), i.values(), i.extensions()));
    try {
      editor.execute(new ImportItems("text", items));
    } catch (dev.architect.commands.CommandException e) {
      var counts = new TreeMap<String, Integer>();
      for (var d : e.problems())
        counts.merge(
            d.code() + " " + d.path() + ": " + d.message().replaceAll("[0-9a-f-]{36}", "ID"),
            1,
            Integer::sum);
      counts.forEach((k, v) -> System.out.println("STRUCT " + v + " " + k));
      throw e;
    }
  }

  List<String> codes() {
    return new SnapshotValidator()
        .all(editor.state().snapshot()).stream().map(f -> f.diagnostic().code()).sorted().toList();
  }

  List<Finding> findings(String code) {
    return new SnapshotValidator()
        .all(editor.state().snapshot()).stream()
            .filter(f -> f.diagnostic().code().equals(code))
            .toList();
  }

  Item named(String name) {
    return editor.state().snapshot().items().stream()
        .filter(i -> i.values().get("name") instanceof Text t && t.value().equals(name))
        .findFirst()
        .orElseThrow(() -> new AssertionError("no " + name));
  }

  Value value(UUID id, String key) {
    return editor.state().snapshot().item(id).orElseThrow().values().get(key);
  }

  Value value(String name, String key) {
    return editor.state().snapshot().item(named(name).id()).orElseThrow().values().get(key);
  }

  @Test
  void namesInExpressionsResolveThroughMembersChainsAndImports() {
    load(
        """
        package Cars {
          private import ScalarValues::*;
          part def Engine { attribute power : Real; }
          part def Car {
            part engine : Engine;
            attribute mass : Real;
            attribute ratio : Real = engine.power / mass;
            attribute limit : Real = Other::cap;
          }
          package Other { attribute cap : Real = 1; }
        }
        """);
    assertEquals(List.of(), codes());
  }

  @Test
  void unresolvedNamesAndMalformedExpressionsAreReported() {
    load(
        """
        package Cars {
          private import ScalarValues::*;
          part def Car {
            attribute mass : Real = weight * 2;
            attribute speed : Real = mass.nothing;
          }
        }
        """);
    var unresolved = findings("NAME_UNRESOLVED");
    assertEquals(2, unresolved.size(), unresolved.toString());
    assertTrue(unresolved.getFirst().diagnostic().message().contains("weight"));
    editor.execute(SetValue.of(named("speed").id(), "value", new Text("1 +")));
    assertEquals(List.of("EXPRESSION_SYNTAX", "NAME_UNRESOLVED"), codes());
  }

  @Test
  void multiplicitiesAreBoundsOrRanges() {
    load(
        """
        package P {
          part def W;
          part def Car {
            part a : W [0..*];
            part b : W [2];
            part c : W [1..4];
            part d : W [5..2];
            part e : W [*..3];
          }
        }
        """);
    var bad = findings("MULTIPLICITY_INVALID");
    assertEquals(2, bad.size(), bad.toString());
    assertEquals(
        Set.of(named("d").id(), named("e").id()),
        Set.of(bad.get(0).diagnostic().ids().getFirst(), bad.get(1).diagnostic().ids().getFirst()));
  }

  @Test
  void membersAreDistinguishableByNameAndShortName() {
    load(
        """
        package P {
          part def <e> Engine;
          part def Motor;
        }
        """);
    assertEquals(List.of(), codes());
    editor.execute(SetValue.of(named("Motor").id(), "shortName", new Text("e")));
    assertEquals(List.of("DISTINGUISHABLE_MEMBERS", "DISTINGUISHABLE_MEMBERS"), codes());
  }

  @Test
  void anOwnedFeatureMayNotHideAnInheritedOne() {
    load(
        """
        package P {
          part def Vehicle { attribute mass; }
          part def Car :> Vehicle { attribute :>> mass; attribute speed; }
        }
        """);
    assertEquals(List.of(), codes());
    editor.execute(SetValue.of(named("speed").id(), "name", new Text("mass")));
    var hidden = findings("DISTINGUISHABLE_MEMBERS");
    // The redefinition is named mass too: both members of Car are reported against each other,
    // and neither hides Vehicle's mass, which the redefinition replaces.
    assertEquals(2, hidden.size(), hidden.toString());
    assertEquals(List.of("DISTINGUISHABLE_MEMBERS", "DISTINGUISHABLE_MEMBERS"), codes());
  }

  @Test
  void anOwnedFeatureNamedLikeAnUnredefinedInheritedOneIsReported() {
    load(
        """
        package P {
          part def Vehicle { attribute mass; }
          part def Car :> Vehicle { attribute weight; }
        }
        """);
    assertEquals(List.of(), codes());
    editor.execute(SetValue.of(named("weight").id(), "name", new Text("mass")));
    var hidden = findings("MEMBER_HIDES_INHERITED");
    assertEquals(1, hidden.size(), hidden.toString());
    assertEquals(
        "Hides the inherited P::Vehicle::mass; redefine it or rename this one",
        hidden.getFirst().diagnostic().message());
    assertEquals(dev.architect.model.Severity.WARNING, hidden.getFirst().diagnostic().severity());
  }

  @Test
  void endFeaturesHaveNoDirection() {
    load(
        """
        package P {
          part def A; part def B;
          connection def Link { end part a : A; end part b : B; }
        }
        """);
    assertEquals(List.of(), codes());
    editor.execute(SetValue.of(named("a").id(), "direction", new Value.Literal("in")));
    assertEquals(List.of("FEATURE_END_NO_DIRECTION"), codes());
  }

  @Test
  void usagesAreTypedByTheirKindOfDefinitionAndLibraryDataTypesTypeAttributes() {
    load(
        """
        package P {
          private import ScalarValues::*;
          part def Engine;
          port def Fuel;
          attribute def Mass;
          part def Car {
            attribute real : Real;
            attribute mass : Mass;
            port fuel : Fuel;
          }
        }
        """);
    assertEquals(List.of(), codes());
    editor.execute(
        SetValue.of(
            named("real").id(),
            "types",
            new Value.Many(List.of(new Value.Ref(named("Engine").id())))));
    editor.execute(
        SetValue.of(
            named("fuel").id(),
            "types",
            new Value.Many(List.of(new Value.Ref(named("Mass").id())))));
    // A port is an occurrence too: an attribute definition is neither a port definition nor a
    // class.
    assertEquals(
        List.of(
            "ATTRIBUTE_USAGE_DEFINITION", "OCCURRENCE_USAGE_DEFINITION", "PORT_USAGE_DEFINITION"),
        codes());
  }

  @Test
  void portFeaturesOtherThanPortsAreReferencesUnlessDirected() {
    load(
        """
        package P {
          item def Fuel;
          port def FuelPort { out item fuel : Fuel; }
          part def Tank { port p : FuelPort { item spare : Fuel; } }
        }
        """);
    assertEquals(List.of("PORT_USAGE_NESTED_NOT_COMPOSITE"), codes());
    editor.execute(SetValue.of(named("spare").id(), "isReference", new Value.Bool(true)));
    assertEquals(List.of(), codes());
  }

  @Test
  void expressionsFollowARenameAndAMoveInTheSameUndoStep() {
    load(
        """
        package Cars {
          private import ScalarValues::*;
          part def Engine { attribute power : Real; }
          part def Car {
            part engine : Engine;
            attribute mass : Real;
            attribute ratio : Real = engine.power / mass;
          }
          package Limits { attribute cap : Real = 1; }
          part def Truck { attribute limit : Real = Limits::cap; }
        }
        """);
    var before = editor.state().snapshot().items();
    editor.execute(SetValue.of(named("power").id(), "name", new Text("output")));
    assertEquals(new Text("engine.output / mass"), value("ratio", "value"));
    editor.execute(SetValue.of(named("mass").id(), "name", new Text("total mass")));
    assertEquals(new Text("engine.output / 'total mass'"), value("ratio", "value"));
    assertEquals(List.of(), codes());

    // A move: the qualified name follows.
    var cars = named("Cars").id();
    editor.execute(new MoveItem(named("cap").id(), cars));
    assertEquals(new Text("cap"), value("limit", "value"));
    assertEquals(List.of(), codes());

    editor.undo();
    editor.undo();
    editor.undo();
    assertEquals(before, editor.state().snapshot().items(), "each rename is one undo step");
  }

  @Test
  void anExpressionEditedInTheSameTransactionIsNotRewritten() {
    load(
        """
        package P {
          private import ScalarValues::*;
          part def Car {
            attribute mass : Real;
            attribute twice : Real = mass * 2;
          }
        }
        """);
    editor.execute(
        "rename and edit",
        List.of(
            SetValue.of(named("mass").id(), "name", new Text("weight")),
            SetValue.of(named("twice").id(), "value", new Text("mass * 3"))));
    assertEquals(new Text("mass * 3"), value("twice", "value"));
    assertEquals(List.of("NAME_UNRESOLVED"), codes());
  }

  @Test
  void literalValuesConformToTheScalarTypesOfTheirFeatures() {
    load(
        """
        package P {
          private import ScalarValues::*;
          attribute def Count :> Natural;
          part def Car {
            attribute wheels : Count = 4;
            attribute mass : Real = 1500;
            attribute ratio : Rational = -2;
            attribute name : String = "car";
            attribute ok : Boolean = true;
            attribute total : Real = wheels * 2;
            attribute spare :> wheels = 1;
          }
        }
        """);
    assertEquals(List.of(), codes());
    editor.execute(SetValue.of(named("wheels").id(), "value", new Text("-1")));
    editor.execute(SetValue.of(named("name").id(), "value", new Text("1.5")));
    editor.execute(SetValue.of(named("ok").id(), "value", new Text("\"yes\"")));
    editor.execute(SetValue.of(named("spare").id(), "value", new Text("true")));
    var bad = findings("VALUE_TYPE_MISMATCH");
    assertEquals(
        Set.of(named("wheels").id(), named("name").id(), named("ok").id(), named("spare").id()),
        Set.copyOf(bad.stream().map(f -> f.diagnostic().ids().getFirst()).toList()),
        bad.toString());
    assertTrue(
        bad.stream()
            .anyMatch(
                f ->
                    f.diagnostic().message().equals("'1.5' is a Real, not a ScalarValues::String")),
        bad.toString());
  }

  @Test
  void quantityValuesHaveUnitsOfTheirQuantity() {
    load(
        """
        package P {
          private import ISQ::*;
          private import SI::*;
          part def Car {
            attribute mass : MassValue = 1500 [kg];
            attribute length :> ISQ::length = 4.5 [m];
            attribute width : LengthValue = 1800 [mm];
          }
        }
        """);
    assertEquals(List.of(), codes());
    editor.execute(SetValue.of(named("mass").id(), "value", new Text("1500 [m]")));
    editor.execute(SetValue.of(named("length").id(), "value", new Text("4.5 [s]")));
    var bad = findings("UNIT_MISMATCH");
    assertEquals(2, bad.size(), bad.toString());
    assertTrue(bad.getFirst().diagnostic().message().contains("MassUnit"), bad.toString());
  }

  @Test
  void featuresHaveEffectiveTypesAndTypesInheritedFeatures() {
    load(
        """
        package P {
          private import ISQ::*;
          port def FuelPort;
          port def DataPort;
          part def Vehicle {
            port fuel : FuelPort;
            port data : DataPort;
            attribute mass :> ISQ::mass;
          }
          part def Car :> Vehicle { port :>> data; }
          part car : Car;
        }
        """);
    var env = editor.state().snapshot().environment();
    var model = editor.state().snapshot();
    var mass = model.item(named("mass").id()).orElseThrow();
    var types = env.value(model, mass, "effectiveTypes").orElseThrow();
    var kerml = dev.architect.profile.kerml.semantics.Kerml.of(env, model);
    assertEquals(
        List.of("ISQBase::MassValue"),
        ((Value.Many) types)
            .values().stream().map(v -> kerml.qualifiedName(((Value.Ref) v).target())).toList());
    var car = model.item(named("Car").id()).orElseThrow();
    var inherited = (Value.Many) env.value(model, car, "inheritedFeatures").orElseThrow();
    assertTrue(inherited.values().contains(new Value.Ref(named("fuel").id())));
    assertFalse(inherited.values().contains(new Value.Ref(named("data").id())), "redefined");
    assertEquals(
        Optional.of(new Value.Many(List.of(new Text("^fuel : FuelPort")))),
        env.value(model, car, "inheritedPorts"),
        "the library's ports are not listed");
    // A usage inherits from its definition, the redefinition included.
    var usage = model.item(named("car").id()).orElseThrow();
    assertEquals(
        Optional.of(new Value.Many(List.of(new Text("^:>> data"), new Text("^fuel : FuelPort")))),
        env.value(model, usage, "inheritedPorts"));
    // Declarations name library types as they resolve from the usage.
    assertEquals(Optional.of(new Text("mass :> mass")), env.value(model, mass, "declaration"));
  }

  @Test
  void theOmgVehicleExampleHasOnlyItsTwoKnownFindings() throws Exception {
    var path =
        java.nio.file.Path.of("..", "target", "standards", "SysML-2.0", "ptc-25-04-31.sysml");
    if (!java.nio.file.Files.isRegularFile(path)) Sysml2LibrariesTest.requireCache();
    org.junit.jupiter.api.Assumptions.assumeTrue(java.nio.file.Files.isRegularFile(path));
    load(java.nio.file.Files.readString(path));
    long start = System.nanoTime();
    var codes = codes();
    long ms = (System.nanoTime() - start) / 1_000_000;
    System.out.println("validated the vehicle example in " + ms + " ms");
    // The published example sets a velocity in metres ('vehicle_b_1_t0 { :>>Vehicle::velocity=0
    // [m]; }'), and vehicle_b's fuelCmdPort declares 'in item fuelCmd redefines pwrCmd' while its
    // type FuelCmdPort already has a fuelCmd that it inherits: its two findings.
    assertEquals(List.of("MEMBER_HIDES_INHERITED", "UNIT_MISMATCH"), codes);
    assertEquals(
        "Hides the inherited SimpleVehicleModel::Definitions::PortDefinitions::FuelCmdPort::fuelCmd;"
            + " redefine it or rename this one",
        findings("MEMBER_HIDES_INHERITED").getFirst().diagnostic().message());
    var unit = findings("UNIT_MISMATCH").getFirst().diagnostic();
    assertEquals(
        "'m' is a ISQBase::LengthUnit, not a ISQSpaceTime::SpeedUnit as ISQSpaceTime::SpeedValue"
            + " needs",
        unit.message());
    assertEquals(new Text("0 [m]"), value(unit.ids().getFirst(), "value"));
  }
}
