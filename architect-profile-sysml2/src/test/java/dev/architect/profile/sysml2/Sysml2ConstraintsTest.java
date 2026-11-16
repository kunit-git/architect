package dev.architect.profile.sysml2;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.generic.Edit;
import dev.architect.commands.generic.MoveItem;
import dev.architect.commands.generic.SetValue;
import dev.architect.model.generic.Item;
import dev.architect.model.generic.Value.Bool;
import dev.architect.model.generic.Value.Ref;
import dev.architect.model.generic.Value.Text;
import java.util.*;
import org.junit.jupiter.api.Test;

/**
 * The SysML 2.0 constraints mapped one by one (SV2-07): one model satisfies all of them, and each
 * edit or variant below breaks exactly one, reported under its code.
 */
class Sysml2ConstraintsTest extends Sysml2Fixture {
  static final String MODEL =
      """
      package P {
        private import ScalarValues::*;
        private import SI::*;
        attribute def Sig;
        action def Drive { action a1; decide d; then a1; merge m; fork f; join j; }
        variation part def Engines { variant part small; variant part big; }
        part def Car;
        part c : Car { timeslice t; }
        occurrence def Life;
        individual occurrence def TheLife :> Life;
        individual occurrence life : TheLife;
        attribute def Spec { attribute weight : Real; ref part holder : Car; }
        flow def Fuel { end part a : Car; end part b : Car; part spare : Car; }
        view def V;
        view v : V { expose P::*; }
        requirement def R { subject s : Car; require constraint { true } assume constraint { true } }
        use case def U { objective { } }
        state def S {
          entry; then off;
          state off; state on;
          transition t first off accept Sig if true then on;
        }
        state def Par parallel { state s1; state s2; }
        action def A2 { attribute x : Real; action set assign x := 1; }
        requirement req : R;
        satisfy req by c;
      }
      """;

  /** Applies {@code edit} to the valid model, expects exactly {@code code} and undoes it. */
  void breaks(String code, Edit edit) {
    editor.execute(edit);
    assertEquals(List.of(code), codes(), code);
    editor.undo();
    assertEquals(List.of(), codes());
  }

  Item first(String stereotype) {
    return editor.state().snapshot().items().stream()
        .filter(i -> i.stereotype().name().equals(stereotype))
        .findFirst()
        .orElseThrow(() -> new AssertionError("no " + stereotype));
  }

  Item inRole(UUID owner, String role) {
    return editor.state().snapshot().children(owner).stream()
        .filter(i -> role.equals(i.ownerRole()))
        .findFirst()
        .orElseThrow(() -> new AssertionError("no " + role));
  }

  @Test
  void oneModelSatisfiesEveryConstraintAndEachEditBreaksOne() {
    load(MODEL);
    assertEquals(List.of(), codes());
    var pkg = named("P").id();

    breaks("CONTROL_NODE_OWNER", new MoveItem(named("d").id(), pkg));
    breaks("CONTROL_NODE_COMPOSITE", SetValue.of(named("m").id(), "isReference", new Bool(true)));
    breaks("VARIANT_OWNER", SetValue.of(named("Engines").id(), "isVariation", new Bool(false)));
    breaks("VARIATION_FEATURES", new MoveItem(named("weight").id(), named("Engines").id()));
    breaks("PORTION_OWNER", new MoveItem(named("t").id(), pkg));
    breaks(
        "INDIVIDUAL_DEFINITION",
        SetValue.of(named("TheLife").id(), "isIndividual", new Bool(false)));
    breaks(
        "ATTRIBUTE_FEATURES_NONCOMPOSITE",
        SetValue.of(named("holder").id(), "isReference", new Bool(false)));
    breaks("FLOW_DEFINITION_ENDS", SetValue.of(named("spare").id(), "isEnd", new Bool(true)));
    var r = named("R").id();
    breaks(
        "REQUIREMENT_CONSTRAINT_COMPOSITE",
        SetValue.of(inRole(r, "requiredConstraints").id(), "isReference", new Bool(true)));
    breaks(
        "OBJECTIVE_COMPOSITE",
        SetValue.of(inRole(named("U").id(), "objective").id(), "isReference", new Bool(true)));
    var t = first("TransitionUsage");
    breaks(
        "TRANSITION_TRIGGER_SOURCE",
        SetValue.of(t.id(), "source", new Ref(inRole(named("S").id(), "entryAction").id())));
    breaks("ASSIGNMENT_REFERENT", SetValue.of(named("set").id(), "target", null));
    breaks("GUARD_BOOLEAN", SetValue.of(inRole(t.id(), "guard").id(), "result", new Text("1 + 1")));
    var trigger = inRole(t.id(), "trigger").id();
    breaks("TRIGGER_ARGUMENT", SetValue.of(trigger, "payload", new Text("when 1 + 2")));
    breaks("TRIGGER_ARGUMENT", SetValue.of(trigger, "payload", new Text("after 5 [m]")));
    editor.execute(SetValue.of(trigger, "payload", new Text("after 5 [s]")));
    assertEquals(List.of(), codes(), "a delay in seconds");
  }

  @Test
  void referencedFeaturesAreOfTheirKindAtTheEndOfTheirChains() {
    // d performs an action through a chain; e "performs" a time slice.
    load(
        """
        package P {
          part def Car { action drive; }
          part c : Car { timeslice t; }
          part d { perform c.drive; }
          part e { perform c.t; }
        }
        """);
    var bad = findings("REFERENCED_FEATURE_KIND");
    assertEquals(1, bad.size(), bad.toString());
    assertEquals(
        "References P::c::t, which is not an action usage", bad.getFirst().diagnostic().message());
  }

  @Test
  void aVariationSpecializesNoVariation() {
    load(
        """
        package P {
          variation part def Engines { variant part small; }
          part def Big :> Engines;
        }
        """);
    assertEquals(List.of(), codes());
    editor.execute(SetValue.of(named("Big").id(), "isVariation", new Bool(true)));
    assertEquals(List.of("VARIATION_SPECIALIZATION"), codes());
  }

  @Test
  void noTransitionConnectsTheSubstatesOfAParallelState() {
    load(
        """
        package P {
          state def Par parallel { state s1; state s2; }
          state def Seq { state s1; state s2; transition first s1 then s2; }
        }
        """);
    assertEquals(List.of(), codes());
    editor.execute(SetValue.of(named("Seq").id(), "isParallel", new Bool(true)));
    assertEquals(List.of("PARALLEL_STATE_TRANSITIONS"), codes());
  }
}
