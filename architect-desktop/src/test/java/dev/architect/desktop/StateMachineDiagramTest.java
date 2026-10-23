package dev.architect.desktop;

import static dev.architect.testkit.ShopModel.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.*;
import dev.architect.diagrams.*;
import dev.architect.model.*;
import dev.architect.testkit.Ids;
import java.nio.file.*;
import java.util.*;
import java.util.List;
import java.util.function.Function;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/** State machine diagrams in the desktop editor: palette, regions, vertices and transitions. */
class StateMachineDiagramTest {
  static final UUID S_MACHINE = view(ORDER_LIFECYCLE);
  static final UUID S_PAID = view(PAID);
  static final UUID S_PACKING = view(PACKING);
  static final UUID S_IN_TRANSIT = view(IN_TRANSIT);

  @TempDir Path temp;
  Workspace workspace;
  ScriptedDialogs dialogs;
  ArchitectPanel panel;

  static UUID view(UUID element) {
    return Ids.of("shop:node:s/" + element);
  }

  @BeforeEach
  void setUp() throws Exception {
    var dir = Fixtures.shop(temp.resolve("shop"));
    workspace = new Workspace(-1);
    dialogs = new ScriptedDialogs();
    Edt.run(
        () -> {
          panel = new ArchitectPanel(workspace, UserSettings.load(temp.resolve("config")), dialogs);
          assertTrue(panel.actions().openPath(dir));
        });
  }

  @AfterEach
  void tearDown() throws Exception {
    Edt.run(workspace::close);
  }

  ModelSnapshot snapshot() {
    return workspace.state().snapshot();
  }

  int undoDepth() {
    return workspace.session().history().size();
  }

  /** Draws with a node tool; {@code name} null means no name is asked for. */
  UUID click(DiagramCanvas canvas, DiagramTool tool, Pt at, String name) {
    canvas.setTool(tool);
    if (name != null) dialogs.then(name);
    canvas.press(at, false);
    canvas.release(at);
    var view = canvas.selection().getFirst();
    return snapshot().nodes().get(view).elementId();
  }

  @Test
  void verticesDrawnInAStateBelongToItsRegion() throws Exception {
    Edt.run(
        () -> {
          var palette = DiagramTool.palette(DiagramKind.STATE_MACHINE_DIAGRAM);
          assertEquals(DiagramTool.SELECT, palette.getFirst());
          assertTrue(
              palette.containsAll(
                  List.of(
                      DiagramTool.STATE,
                      DiagramTool.REGION,
                      DiagramTool.FINAL_STATE,
                      DiagramTool.INITIAL_PSEUDOSTATE,
                      DiagramTool.CHOICE,
                      DiagramTool.DEEP_HISTORY,
                      DiagramTool.TRANSITION)));
          assertEquals("State machine diagram", Labels.kind(DiagramKind.STATE_MACHINE_DIAGRAM));
          var canvas = panel.openDiagram(STATE_MACHINE_DIAGRAM).canvas();
          // Inside the frame but no state: the state machine's region.
          var refunded = click(canvas, DiagramTool.STATE, new Pt(150, 300), "Refunded");
          assertEquals(LIFECYCLE_REGION, snapshot().elements().get(refunded).ownerId());
          // Inside the composite Shipping state: its region. Pseudostates are created unnamed,
          // without asking, in one undo step, with the tool's kind.
          var depth = undoDepth();
          var choice = click(canvas, DiagramTool.CHOICE, new Pt(620, 440), null);
          assertEquals(depth + 1, undoDepth());
          var pseudostate = (Pseudostate) snapshot().elements().get(choice);
          assertEquals(PseudostateKind.CHOICE, pseudostate.pseudostateKind());
          assertEquals(SHIPPING_REGION, pseudostate.ownerId());
          assertEquals("", pseudostate.name());
          // Inside the simple Paid state: its first region is created with the state, in one
          // undo step, which makes Paid composite.
          depth = undoDepth();
          var waiting = click(canvas, DiagramTool.STATE, new Pt(560, 100), "Waiting");
          assertEquals(depth + 1, undoDepth());
          var region = snapshot().elements().get(snapshot().elements().get(waiting).ownerId());
          assertEquals(ElementKind.REGION, region.kind());
          assertEquals(PAID, region.ownerId());
          // A region drawn inside a state belongs to it.
          var billing = click(canvas, DiagramTool.REGION, new Pt(650, 230), null);
          assertEquals(SHIPPING, snapshot().elements().get(billing).ownerId());
          assertEquals(List.of(), workspace.state().structuralDiagnostics());
        });
  }

  @Test
  void onAPackagesStateMachineDiagramVerticesNeedAStateMachineShape() throws Exception {
    var diagram = UUID.randomUUID();
    Edt.run(
        () -> {
          workspace.execute(
              "Create diagram",
              List.of(
                  new CreateDiagram(
                      diagram, DOMAIN, DiagramKind.STATE_MACHINE_DIAGRAM, "Accounts")));
          var canvas = panel.openDiagram(diagram).canvas();
          // No state machine here: refused and explained, nothing changes.
          var before = workspace.state();
          canvas.setTool(DiagramTool.STATE);
          canvas.press(new Pt(100, 100), false);
          canvas.release(new Pt(100, 100));
          assertSame(before, workspace.state());
          assertTrue(
              dialogs.errors.getLast().contains("belongs to a state machine"),
              dialogs.errors.toString());
          // A state machine drawn here belongs to the package; a state drawn inside it to its
          // first region, created with it.
          var account = click(canvas, DiagramTool.STATE_MACHINE, new Pt(40, 40), "Account");
          assertEquals(DOMAIN, snapshot().elements().get(account).ownerId());
          var open = click(canvas, DiagramTool.STATE, new Pt(120, 120), "Open");
          var region = snapshot().elements().get(open).ownerId();
          assertEquals(account, snapshot().elements().get(region).ownerId());
          // The next state goes into the same region.
          var closed = click(canvas, DiagramTool.FINAL_STATE, new Pt(300, 200), null);
          assertEquals(region, snapshot().elements().get(closed).ownerId());
          assertEquals(List.of(), workspace.state().structuralDiagnostics());
        });
  }

  @Test
  void transitionToolsJoinVerticesOfOneStateMachine() throws Exception {
    Edt.run(
        () -> {
          var canvas = panel.openDiagram(STATE_MACHINE_DIAGRAM).canvas();
          var actions = panel.diagramActions();
          // Into a substate: owned by the innermost region containing both, the top region.
          var restart =
              actions.connect(STATE_MACHINE_DIAGRAM, DiagramTool.TRANSITION, S_PAID, S_PACKING);
          var transition =
              (Transition) snapshot().elements().get(snapshot().edges().get(restart).elementId());
          assertEquals(LIFECYCLE_REGION, transition.ownerId());
          assertEquals(
              "Transition (Paid → Packing)", Labels.summary(workspace.state(), transition));
          // Between two substates: owned by the composite state's region.
          var back =
              actions.connect(
                  STATE_MACHINE_DIAGRAM, DiagramTool.TRANSITION, S_IN_TRANSIT, S_PACKING);
          assertEquals(
              SHIPPING_REGION,
              snapshot().elements().get(snapshot().edges().get(back).elementId()).ownerId());
          assertFalse(canvas.scene().edge(back).orElseThrow().notation().dashed());

          // A state machine is not a vertex: refused and explained; nothing changes.
          var before = workspace.state();
          assertNull(
              actions.connect(STATE_MACHINE_DIAGRAM, DiagramTool.TRANSITION, S_MACHINE, S_PAID));
          assertSame(before, workspace.state());
          assertTrue(
              dialogs.errors.getLast().contains("two vertices of one state machine"),
              dialogs.errors.toString());
        });
  }

  @Test
  void theTreeOffersTransitionsAndUnnamedVertices() throws Exception {
    var account = UUID.randomUUID();
    var accountRegion = UUID.randomUUID();
    Edt.run(
        () -> {
          // Another state machine, whose vertices must not be offered.
          workspace.execute(
              "Another state machine",
              List.of(
                  new CreateElement(
                      account, ElementKind.STATE_MACHINE, DOMAIN, Map.of("name", "Account"), null),
                  new CreateElement(accountRegion, ElementKind.REGION, account, Map.of(), null),
                  new CreateElement(
                      null, ElementKind.STATE, accountRegion, Map.of("name", "Open"), null)));
          assertEquals(
              List.of(ElementKind.TRANSITION),
              ModelActions.relationshipKinds(snapshot().elements().get(PAID)));
          // "Transition to…" offers vertices of the same state machine, the source included.
          var lookup = ComponentRules.lookup(snapshot(), workspace.state().index());
          dialogs.then(
              (Function<List<Dialogs.Choice>, UUID>)
                  choices -> {
                    assertTrue(
                        choices.stream()
                            .allMatch(
                                c ->
                                    StateMachines.machineOf(lookup, c.id())
                                        .equals(Optional.of(ORDER_LIFECYCLE))),
                        choices.toString());
                    assertTrue(choices.stream().anyMatch(c -> c.id().equals(PAID)));
                    return PAID;
                  });
          assertTrue(panel.actions().createRelationship(PAID, ElementKind.TRANSITION));

          // Regions and pseudostates are created from the tree without a name.
          var count = snapshot().elements().size();
          assertTrue(panel.actions().createElement(SHIPPING, ElementKind.REGION));
          assertTrue(panel.actions().createPseudostate(accountRegion, PseudostateKind.TERMINATE));
          assertEquals(count + 2, snapshot().elements().size());
          assertTrue(
              snapshot().elements().values().stream()
                  .anyMatch(
                      e ->
                          e instanceof Pseudostate p
                              && p.pseudostateKind() == PseudostateKind.TERMINATE
                              && p.ownerId().equals(accountRegion)));
          assertEquals(List.of(), workspace.state().structuralDiagnostics());
        });
  }
}
