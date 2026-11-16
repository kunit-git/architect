package dev.architect.profile.sysml2;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.generic.MoveItem;
import dev.architect.commands.generic.SetValue;
import dev.architect.model.generic.Value;
import dev.architect.model.generic.Value.Text;
import java.util.*;
import org.junit.jupiter.api.Test;

/**
 * The KerML semantics capability on SysML models (ADR 0018; SV2-01, 04, 06, 07): names in
 * expressions resolve or are reported, multiplicities and typings are checked, members are
 * distinguishable, and renaming or moving an element rewrites the expressions that name it in the
 * same transaction. Each check has a valid and an invalid case.
 */
class Sysml2SemanticsTest extends Sysml2Fixture {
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
  void expressionsAreTypedByTheirOperatorsAndTheFeaturesTheyName() {
    load(
        """
        package P {
          private import ScalarValues::*;
          part def Car {
            attribute wheels : Natural = 4;
            attribute spare : Natural = wheels + 1;
            attribute delta : Integer = wheels - 5;
            attribute share : Real = wheels / 2;
            attribute heavy : Boolean = wheels > 4 and not (spare == 0);
            attribute label : String = "car " + "one";
            attribute pick : Real = if heavy ? 1.5 else wheels;
            attribute n : Natural = wheels * spare;
          }
        }
        """);
    assertEquals(List.of(), codes());
    editor.execute(SetValue.of(named("spare").id(), "value", new Text("wheels - 1")));
    editor.execute(SetValue.of(named("heavy").id(), "value", new Text("wheels * 2")));
    editor.execute(SetValue.of(named("label").id(), "value", new Text("heavy or false")));
    editor.execute(SetValue.of(named("n").id(), "value", new Text("wheels / 2")));
    var bad = findings("VALUE_TYPE_MISMATCH");
    assertEquals(
        List.of(
            "'heavy or false' is a Boolean, not a ScalarValues::String",
            "'wheels * 2' is a Natural, not a ScalarValues::Boolean",
            "'wheels - 1' is an Integer, not a ScalarValues::Natural",
            "'wheels / 2' is a Rational, not a ScalarValues::Natural"),
        bad.stream().map(f -> f.diagnostic().message()).sorted().toList());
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

  /** The qualified names of the supertypes of the element named {@code name}. */
  List<String> supertypes(String name) {
    var model = editor.state().snapshot();
    var env = model.environment();
    var kerml = dev.architect.profile.kerml.semantics.Kerml.of(env, model);
    var item = model.item(named(name).id()).orElseThrow();
    if (!(env.value(model, item, "supertypes").orElse(null) instanceof Value.Many m))
      return List.of();
    return m.values().stream().map(v -> kerml.qualifiedName(((Value.Ref) v).target())).toList();
  }

  @Test
  void usagesSpecializeTheLibraryFeaturesOfTheirContext() {
    load(
        """
        package P {
          attribute def Sig;
          action def Drive {
            action step1;
            action setx assign x := 1;
            action sendit send 1 to step1;
            action acc accept Sig;
            action loop2 while true { }
            action each for i in (1, 2) { }
            terminate;
            transition jump first step1 then setx;
            attribute x;
          }
          analysis def An { analysis subAn; }
          verification def Ve { verification subVe; }
          case def Ca { case subCa; }
          rendering def Re { rendering subRe; }
          item def Box { part lid; constraint fits; }
          part def Car {
            action go;
            state running;
            port fuel;
            action drive : Drive;
            perform drive;
            exhibit state running2 { }
          }
          state def Machine { state off; state on; transition first off then on; }
          state def Both parallel { state left; state right; }
          port def Plug { port pin; }
          occurrence def Life { snapshot birth; timeslice youth; occurrence part1; event occurrence ev; }
          requirement def R { actor a; stakeholder s; assume constraint asm { true } require constraint req1 { true } requirement subReq; }
          view def V { view subView; viewpoint vp; }
          use case def U { use case subUse; include use case incl : U2; }
          use case def U2;
        }
        """);
    var expected =
        new String[][] {
          {"step1", "Actions::Action::subactions"},
          {"go", "Parts::Part::ownedActions"},
          {"running", "Parts::Part::ownedStates"},
          {"fuel", "Parts::Part::ownedPorts"},
          {"running2", "Parts::Part::exhibitedStates"},
          {"lid", "Items::Item::subparts"},
          {"fits", "Items::Item::checkedConstraints"},
          {"off", "States::StateAction::exclusiveStates"},
          {"left", "States::StateAction::substates"},
          {"pin", "Ports::Port::subports"},
          {"birth", "Occurrences::Occurrence::snapshots"},
          {"youth", "Occurrences::Occurrence::timeSlices"},
          {"part1", "Occurrences::Occurrence::suboccurrences"},
          {"ev", "Occurrences::Occurrence::timeEnclosedOccurrences"},
          {"a", "Requirements::RequirementCheck::actors"},
          {"s", "Requirements::RequirementCheck::stakeholders"},
          {"subReq", "Requirements::RequirementCheck::subrequirements"},
          {"subView", "Views::View::subviews"},
          {"subUse", "UseCases::UseCase::subUseCases"},
          {"incl", "UseCases::UseCase::includedUseCases"},
          {"setx", "Actions::Action::assignments"},
          {"sendit", "Actions::Action::sendSubactions"},
          {"acc", "Actions::Action::acceptSubactions"},
          {"loop2", "Actions::Action::whileLoops"},
          {"each", "Actions::Action::forLoops"},
          {"jump", "Actions::Action::decisionTransitions"},
          {"subAn", "AnalysisCases::AnalysisCase::subAnalysisCases"},
          {"subVe", "VerificationCases::VerificationCase::subVerificationCases"},
          {"subCa", "Cases::Case::subcases"},
          {"subRe", "Views::Rendering::subrenderings"},
          {"vp", "Views::View::viewpointSatisfactions"},
          {"asm", "Requirements::RequirementCheck::assumptions"},
          {"req1", "Requirements::RequirementCheck::constraints"},
        };
    var wrong = new ArrayList<String>();
    for (var e : expected) {
      var all = supertypes(e[0]);
      if (!all.contains(e[1])) wrong.add(e[0] + " lacks " + e[1] + ": " + all);
    }
    // Unnamed subactions, by kind.
    for (var e :
        Map.of("TerminateActionUsage", "Actions::Action::terminateSubactions").entrySet()) {
      var m = editor.state().snapshot();
      var k = dev.architect.profile.kerml.semantics.Kerml.of(m.environment(), m);
      var item =
          m.items().stream()
              .filter(i -> i.stereotype().name().equals(e.getKey()))
              .findFirst()
              .orElseThrow();
      var all = k.supertypes(item.id()).stream().map(k::qualifiedName).toList();
      if (!all.contains(e.getValue()))
        wrong.add(e.getKey() + " lacks " + e.getValue() + ": " + all);
    }
    assertEquals(List.of(), wrong);
    // A transition between states of a state is a state transition.
    var transition =
        editor.state().snapshot().children(named("Machine").id()).stream()
            .filter(i -> i.stereotype().name().equals("TransitionUsage"))
            .findFirst()
            .orElseThrow();
    var model = editor.state().snapshot();
    var kerml = dev.architect.profile.kerml.semantics.Kerml.of(model.environment(), model);
    assertTrue(
        kerml.supertypes(transition.id()).stream()
            .map(kerml::qualifiedName)
            .toList()
            .contains("States::StateAction::stateTransitions"));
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
        "'m' is an ISQBase::LengthUnit, not an ISQSpaceTime::SpeedUnit as ISQSpaceTime::SpeedValue"
            + " needs",
        unit.message());
    assertEquals(new Text("0 [m]"), value(unit.ids().getFirst(), "value"));
  }
}
