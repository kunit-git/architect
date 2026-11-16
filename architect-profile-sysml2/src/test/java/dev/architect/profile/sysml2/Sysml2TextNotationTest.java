package dev.architect.profile.sysml2;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.generic.ImportItems;
import dev.architect.model.generic.Value.Text;
import dev.architect.profile.kerml.KermlProfile;
import dev.architect.profiles.TextNotation;
import java.util.*;
import org.junit.jupiter.api.Test;

/**
 * The text notation of a SysML model (ADR 0018, phase 5): a scope prints deterministically, an
 * unchanged print reads back as no change, and an edited text changes only what it says, keeping
 * the identity of what it still holds.
 */
class Sysml2TextNotationTest extends Sysml2Fixture {
  static final String MODEL =
      """
      package Cars {
        private import ScalarValues::*;
        part def Engine { attribute power : Real; }
        part def Car {
          doc /* A car. */
          part engine : Engine;
          attribute mass : Real = 1500;
        }
        part def Truck :> Car;
      }
      """;

  TextNotation notation() {
    var env = editor.state().snapshot().environment();
    return env.capabilities().textNotations().get(KermlProfile.TEXT.id());
  }

  TextNotation.Rendering print(UUID scope) {
    var s = editor.state().snapshot();
    return notation().print(s.environment(), s, scope);
  }

  TextNotation.TextChange parse(UUID scope, String text) {
    var s = editor.state().snapshot();
    return notation().parse(s.environment(), s, scope, text, null, ids);
  }

  /** Applies {@code change} as the commands do: one import with deletions. */
  void apply(TextNotation.TextChange change) {
    assertTrue(change.ok(), change.diagnostics().toString());
    editor.execute(new ImportItems("Edit text", change.records(), change.deletions()));
  }

  @Test
  void anUnchangedPrintReadsBackAsNoChange() {
    load(MODEL);
    var cars = named("Cars").id();
    var root = editor.state().snapshot().modelId();
    for (var scope : List.of(cars, root)) {
      var rendering = print(scope);
      var change = parse(scope, rendering.text());
      assertTrue(change.ok(), change.diagnostics().toString());
      assertEquals(List.of(), change.records(), rendering.text());
      assertEquals(Set.of(), change.deletions());
    }
    var rendering = print(cars);
    assertTrue(rendering.text().contains("part def Engine"), rendering.text());
    // Each element has the range it was printed at.
    var engine = rendering.spans().get(named("Engine").id());
    assertNotNull(engine);
    assertTrue(rendering.text().substring(engine.start(), engine.end()).startsWith("part def"));
    assertEquals(
        Optional.of(named("power").id()), rendering.elementAt(rendering.text().indexOf("power")));
    assertTrue(rendering.tokens().stream().anyMatch(t -> t.kind().equals("keyword")));
  }

  @Test
  void aRenameKeepsTheIdentityAndOneEditIsOneUndoStep() {
    load(MODEL);
    var cars = named("Cars").id();
    var engine = named("Engine").id();
    var text = print(cars).text();
    var change = parse(cars, text.replace("Engine", "Motor"));
    assertEquals(Set.of(), change.deletions());
    // The definition is renamed; the usage typed by it is unchanged (it refers to it by ID).
    assertEquals(List.of(engine), change.records().stream().map(i -> i.id()).toList());
    int history = editor.history().size();
    apply(change);
    assertEquals(new Text("Motor"), value(engine, "name"));
    assertEquals(history + 1, editor.history().size());
    assertTrue(print(cars).text().contains("part engine : Motor;"), print(cars).text());
    editor.undo();
    assertEquals(new Text("Engine"), value(engine, "name"));
  }

  @Test
  void additionsAndRemovalsChangeOnlyWhatTheySay() {
    load(MODEL);
    var cars = named("Cars").id();
    var mass = named("mass").id();
    var text = print(cars).text();
    var edited = text.replace("attribute mass : Real = 1500;", "attribute mass : Real = 1600;");
    var change = parse(cars, edited);
    assertEquals(List.of(mass), change.records().stream().map(i -> i.id()).toList());
    apply(change);
    assertEquals(new Text("1600"), value(mass, "value"));

    // A new part, and the truck removed: one record, one deletion.
    text = print(cars).text();
    edited =
        text.replace("part def Truck specializes Car;", "")
            .replace("part engine : Engine;", "part engine : Engine;\n    part spare : Engine;");
    change = parse(cars, edited);
    assertEquals(Set.of(named("Truck").id()), change.deletions());
    assertEquals(1, change.records().size(), change.records().toString());
    apply(change);
    assertEquals(List.of(), codes());
    assertTrue(print(cars).text().contains("part spare : Engine;"));
  }

  @Test
  void aKindChangeDeletesAndCreates() {
    load(MODEL);
    var cars = named("Cars").id();
    var engine = named("engine").id();
    var change = parse(cars, print(cars).text().replace("part engine", "item engine"));
    assertEquals(Set.of(engine), change.deletions());
    assertEquals(1, change.records().size());
    assertNotEquals(engine, change.records().getFirst().id());
  }

  @Test
  void syntaxErrorsAreRangedAndChangeNothing() {
    load(MODEL);
    var cars = named("Cars").id();
    var text =
        print(cars)
            .text()
            .replace("part def Truck specializes Car;", "part def Truck specializes ;");
    var change = parse(cars, text);
    assertFalse(change.ok());
    assertTrue(change.empty());
    var range = change.diagnostics().getFirst().range();
    assertTrue(range.start() >= text.indexOf("Truck"), change.diagnostics().toString());
    // An unresolved name is an error too.
    change = parse(cars, print(cars).text().replace("specializes Car", "specializes Bus"));
    assertFalse(change.ok());
  }

  @Test
  void theOmgVehicleExampleReadsBackAsNoChange() throws Exception {
    var path =
        java.nio.file.Path.of("..", "target", "standards", "SysML-2.0", "ptc-25-04-31.sysml");
    if (!java.nio.file.Files.isRegularFile(path)) Sysml2LibrariesTest.requireCache();
    org.junit.jupiter.api.Assumptions.assumeTrue(java.nio.file.Files.isRegularFile(path));
    load(java.nio.file.Files.readString(path));
    var root = editor.state().snapshot().modelId();
    var rendering = print(root);
    var change = parse(root, rendering.text());
    assertTrue(change.ok(), change.diagnostics().toString());
    assertEquals(Set.of(), change.deletions());
    assertEquals(List.of(), change.records().stream().map(i -> i.id()).toList());
  }
}
