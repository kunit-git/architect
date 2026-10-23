package dev.architect.commands;

import static dev.architect.testkit.ShopModel.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.*;
import dev.architect.storage.*;
import dev.architect.testkit.*;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/** State machines, regions, states, final states, pseudostates and transitions (ADR 0008 §10). */
class StateMachineCommandsTest {
  @TempDir Path temp;
  ModelEditor editor;

  @BeforeEach
  void setUp() {
    editor = new ModelEditor(ShopModel.snapshot(), Ids.seeded(29), 100);
  }

  ModelSnapshot snapshot() {
    return editor.state().snapshot();
  }

  String rejection(Command... commands) {
    var before = editor.state();
    var e = assertThrows(CommandException.class, () -> editor.execute("test", List.of(commands)));
    assertSame(before, editor.state(), "a rejected transaction must not change the state");
    return e.code();
  }

  UUID create(ElementKind kind, UUID owner, Map<String, Object> properties) {
    return editor
        .execute(new CreateElement(null, kind, owner, properties, null))
        .created()
        .getFirst();
  }

  CreateElement creation(ElementKind kind, UUID owner, Map<String, Object> properties) {
    return new CreateElement(null, kind, owner, properties, null);
  }

  @Test
  void stateMachineContentIsOwnedByRegions() {
    var machine = create(ElementKind.STATE_MACHINE, DOMAIN, Map.of("name", "Account"));
    // Regions, final states and pseudostates need no name and label themselves by kind.
    var region = create(ElementKind.REGION, machine, Map.of());
    assertEquals("Region", snapshot().elements().get(region).label());
    var initial = create(ElementKind.PSEUDOSTATE, region, Map.of());
    assertEquals(
        new Pseudostate(initial, region, "", PseudostateKind.INITIAL, "", Extensions.NONE),
        snapshot().elements().get(initial));
    var choice =
        create(ElementKind.PSEUDOSTATE, region, Map.of("pseudostateKind", PseudostateKind.CHOICE));
    assertEquals("Choice", snapshot().elements().get(choice).label());
    var active =
        create(
            ElementKind.STATE, region, Map.of("name", "Active", "entry", "notify", "exit", "log"));
    assertEquals(
        new UmlState(active, region, "Active", "notify", "", "log", "", Extensions.NONE),
        snapshot().elements().get(active));
    // A state owning a region is composite; its substates are owned by that region.
    var inner = create(ElementKind.REGION, active, Map.of("name", "usage"));
    var browsing = create(ElementKind.STATE, inner, Map.of("name", "Browsing"));
    var closed = create(ElementKind.FINAL_STATE, region, Map.of());
    assertEquals("Final state", snapshot().elements().get(closed).label());
    var transition =
        create(
            ElementKind.TRANSITION,
            region,
            Map.of(
                "sourceId",
                browsing,
                "targetId",
                closed,
                "trigger",
                "close",
                "guard",
                "balance == 0",
                "effect",
                "archive"));
    assertEquals(
        new Transition(
            transition,
            region,
            "",
            browsing,
            closed,
            "close",
            "balance == 0",
            "archive",
            "",
            Extensions.NONE),
        snapshot().elements().get(transition));

    // States belong to regions, not to state machines or packages; regions to state machines and
    // states; states need a name; transitions join vertices.
    assertEquals(
        "INVALID_OWNER_KIND",
        rejection(creation(ElementKind.STATE, machine, Map.of("name", "Loose"))));
    assertEquals(
        "INVALID_OWNER_KIND", rejection(creation(ElementKind.REGION, REQUIREMENTS, Map.of())));
    assertEquals(
        "INVALID_OWNER_KIND",
        rejection(
            creation(
                ElementKind.TRANSITION, machine, Map.of("sourceId", active, "targetId", closed))));
    assertEquals("MISSING_PROPERTY", rejection(creation(ElementKind.STATE, region, Map.of())));
    assertEquals(
        "INVALID_REFERENCE_KIND",
        rejection(
            creation(
                ElementKind.TRANSITION, region, Map.of("sourceId", active, "targetId", region))));
    assertEquals(
        "INVALID_VALUE", rejection(new SetProperty(choice, "pseudostateKind", "entryPoint")));
    assertEquals(List.of(), editor.state().structuralDiagnostics());
  }

  @Test
  void transitionsStayWithinTheirStateMachine() {
    var machine = create(ElementKind.STATE_MACHINE, DOMAIN, Map.of("name", "Account"));
    var region = create(ElementKind.REGION, machine, Map.of());
    var active = create(ElementKind.STATE, region, Map.of("name", "Active"));
    // A transition between two state machines' vertices is a structural error the engine refuses.
    assertEquals(
        "TRANSITION_OUT_OF_SCOPE",
        rejection(
            creation(
                ElementKind.TRANSITION,
                LIFECYCLE_REGION,
                Map.of("sourceId", PAID, "targetId", active))));
    // Moving a connected state, or the composite state's region, to another state machine is
    // refused.
    assertEquals("TRANSITION_OUT_OF_SCOPE", rejection(Move.to(PAID, region)));
    assertEquals("TRANSITION_OUT_OF_SCOPE", rejection(Move.to(SHIPPING, region)));
    // Moving a state into a composite state of the same machine keeps its transitions in scope.
    editor.execute(Move.to(PAID, SHIPPING_REGION));
    assertEquals(SHIPPING_REGION, snapshot().elements().get(PAID).ownerId());
    assertEquals(List.of(), editor.state().structuralDiagnostics());
  }

  @Test
  void changingATransitionsEndsReconnectsIt() {
    var id = of("shop:transition:paid-shipping");
    editor.execute(new ChangeEnd(id, ChangeEnd.End.TARGET, ORDER_CLOSED));
    var transition = (Transition) snapshot().elements().get(id);
    assertEquals(ORDER_CLOSED, transition.targetId());
    assertEquals(LIFECYCLE_REGION, transition.ownerId(), "the region still owns the transition");
    assertTrue(
        snapshot().edges().values().stream().noneMatch(e -> e.elementId().equals(id)),
        "the edge to Shipping no longer shows the transition");
    // Retargeting to a substate crosses the composite state's boundary, which UML allows.
    editor.execute(new ChangeEnd(id, ChangeEnd.End.TARGET, IN_TRANSIT));
    assertEquals(IN_TRANSIT, ((Transition) snapshot().elements().get(id)).targetId());
    assertEquals(
        "INVALID_REFERENCE_KIND",
        rejection(new ChangeEnd(id, ChangeEnd.End.SOURCE, SHIPPING_REGION)));
    assertEquals(List.of(), editor.state().structuralDiagnostics());
  }

  @Test
  void invalidJoinTransitionsRemainEditableAndUndoable() {
    var join =
        create(
            ElementKind.PSEUDOSTATE,
            LIFECYCLE_REGION,
            Map.of("pseudostateKind", PseudostateKind.JOIN));
    var transition =
        create(
            ElementKind.TRANSITION,
            LIFECYCLE_REGION,
            Map.of("sourceId", PAID, "targetId", join, "trigger", "done", "guard", "ready"));
    assertEquals(List.of(), editor.state().structuralDiagnostics());
    assertEquals(
        List.of("INVALID_JOIN_TRANSITION"),
        editor.state().diagnostics().stream().map(Diagnostic::code).toList());
    editor.execute(
        "Clear join conditions",
        List.of(
            new SetProperty(transition, "trigger", ""), new SetProperty(transition, "guard", "")));
    assertEquals(List.of(), editor.state().diagnostics());
    editor.undo();
    assertEquals(
        List.of("INVALID_JOIN_TRANSITION"),
        editor.state().diagnostics().stream().map(Diagnostic::code).toList());
    editor.redo();
    assertEquals(List.of(), editor.state().diagnostics());
  }

  @Test
  void deletingVerticesDeletesTheirTransitionsAndDeletingACompositeStateDeletesItsRegions() {
    var impact = editor.previewDelete(List.of(PAID));
    assertTrue(
        impact
            .elements()
            .containsAll(
                Set.of(of("shop:transition:created-paid"), of("shop:transition:paid-shipping"))));
    assertFalse(impact.elements().contains(SHIPPING));
    editor.execute(Delete.of(PAID));
    assertEquals(List.of(), editor.state().structuralDiagnostics());
    editor.undo();

    // A composite state owns its regions, their vertices and their transitions.
    editor.execute(Delete.of(SHIPPING));
    for (var id :
        List.of(
            SHIPPING_REGION,
            PACKING,
            IN_TRANSIT,
            of("shop:transition:packing-transit"),
            of("shop:transition:shipping-closed")))
      assertFalse(snapshot().elements().containsKey(id), id.toString());
    assertEquals(List.of(), editor.state().structuralDiagnostics());
    editor.undo();

    // Deleting the class deletes its state machine with all of its content and diagram.
    editor.execute(Delete.of(ORDER));
    assertFalse(snapshot().elements().containsKey(ORDER_LIFECYCLE));
    assertFalse(snapshot().elements().containsKey(of("shop:transition:created-paid")));
    assertFalse(snapshot().diagrams().containsKey(STATE_MACHINE_DIAGRAM));
    assertEquals(List.of(), editor.state().structuralDiagnostics());
  }

  @Test
  void duplicatingAStateMachineCopiesItsRegionsAndRemapsTransitions() {
    var copyId = UUID.randomUUID();
    editor.execute(new Duplicate(ORDER_LIFECYCLE, DOMAIN, copyId));
    var lookup = ComponentRules.lookup(snapshot(), editor.state().index());
    var copied =
        snapshot().elements().values().stream()
            .filter(e -> StateMachines.machineOf(lookup, e.id()).equals(Optional.of(copyId)))
            .toList();
    assertEquals(
        snapshot().elements().values().stream()
            .filter(
                e -> StateMachines.machineOf(lookup, e.id()).equals(Optional.of(ORDER_LIFECYCLE)))
            .count(),
        copied.size());
    for (var e : copied)
      if (e instanceof Transition t) {
        assertEquals(Optional.of(copyId), StateMachines.machineOf(lookup, t.sourceId()));
        assertEquals(Optional.of(copyId), StateMachines.machineOf(lookup, t.targetId()));
      }
    assertEquals(List.of(), editor.state().structuralDiagnostics());
  }

  @Test
  void aTransitionSavesAsOneFileAndReloadsUnchanged() throws Exception {
    var dir = temp.resolve("shop");
    try (var store = ModelStore.create(dir, MODEL, "Shop")) {
      store.save(ShopModel.snapshot());
    }
    UUID created;
    try (var session = ModelSession.open(dir, Ids.seeded(5), 100)) {
      var before = DirectoryContents.read(dir);
      created =
          session
              .execute(
                  new CreateElement(
                      null,
                      ElementKind.TRANSITION,
                      LIFECYCLE_REGION,
                      Map.of("sourceId", PAID, "targetId", PAID, "trigger", "remind"),
                      null))
              .created()
              .getFirst();
      session.save();
      var changed = DirectoryContents.changedPaths(before, DirectoryContents.read(dir));
      assertEquals(1, changed.size(), changed.toString());
    }
    var reloaded = ModelReader.load(dir);
    assertEquals(List.of(), reloaded.diagnostics());
    assertEquals(
        new Transition(
            created, LIFECYCLE_REGION, "", PAID, PAID, "remind", "", "", "", Extensions.NONE),
        reloaded.snapshot().elements().get(created));
  }

  private static UUID of(String name) {
    return Ids.of(name);
  }
}
