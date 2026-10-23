package dev.architect.desktop;

import static dev.architect.desktop.ArchitectPanelTest.named;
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
import javax.swing.JButton;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/** Activity diagrams in the desktop editor: palette, activities, partitions and flows. */
class ActivityDiagramTest {
  static final UUID A_CHECK_OUT = view(CHECK_OUT);
  static final UUID A_DONE = view(DONE);
  static final UUID A_ORDER = view(ORDER_OBJECT);
  static final UUID A_SHOP_LANE = view(SHOP_LANE);

  @TempDir Path temp;
  Workspace workspace;
  ScriptedDialogs dialogs;
  ArchitectPanel panel;

  static UUID view(UUID element) {
    return Ids.of("shop:node:a/" + element);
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
  void nodesDrawnInAPartitionAreInItAndBelongToTheActivity() throws Exception {
    Edt.run(
        () -> {
          var palette = DiagramTool.palette(DiagramKind.ACTIVITY_DIAGRAM);
          assertEquals(DiagramTool.SELECT, palette.getFirst());
          assertTrue(
              palette.containsAll(
                  List.of(
                      DiagramTool.ACTION,
                      DiagramTool.DECISION_NODE,
                      DiagramTool.FORK_NODE,
                      DiagramTool.PARTITION,
                      DiagramTool.CONTROL_FLOW,
                      DiagramTool.OBJECT_FLOW)));
          assertEquals("Activity diagram", Labels.kind(DiagramKind.ACTIVITY_DIAGRAM));
          var canvas = panel.openDiagram(ACTIVITY_DIAGRAM).canvas();
          // In the Customer lane (20,20 300×750): owned by the activity, in the lane.
          var browse = click(canvas, DiagramTool.ACTION, new Pt(250, 150), "Browse");
          var action = (OpaqueAction) snapshot().elements().get(browse);
          assertEquals(PLACE_ORDER_ACTIVITY, action.ownerId());
          assertEquals(CUSTOMER_LANE, action.partitionId());
          // Control nodes are created unnamed, without asking, in one undo step.
          var depth = undoDepth();
          var decision = click(canvas, DiagramTool.DECISION_NODE, new Pt(560, 300), null);
          assertEquals(depth + 1, undoDepth());
          var control = (ControlNode) snapshot().elements().get(decision);
          assertEquals(ElementKind.DECISION_NODE, control.kind());
          assertEquals("", control.name());
          assertEquals(SHOP_LANE, control.partitionId());
          // A partition drawn in a partition is its subpartition.
          var web = click(canvas, DiagramTool.PARTITION, new Pt(330, 700), "Warehouse");
          assertEquals(SHOP_LANE, snapshot().elements().get(web).ownerId());
          // Outside every lane: owned by the diagram's activity, in no partition.
          var audit = click(canvas, DiagramTool.ACTION, new Pt(700, 300), "Audit");
          assertNull(((OpaqueAction) snapshot().elements().get(audit)).partitionId());
          assertEquals(PLACE_ORDER_ACTIVITY, snapshot().elements().get(audit).ownerId());
          assertEquals(List.of(), workspace.state().structuralDiagnostics());
        });
  }

  @Test
  void onAPackagesActivityDiagramNodesNeedAnActivityShape() throws Exception {
    var diagram = UUID.randomUUID();
    Edt.run(
        () -> {
          workspace.execute(
              "Create diagram",
              List.of(
                  new CreateDiagram(
                      diagram, REQUIREMENTS, DiagramKind.ACTIVITY_DIAGRAM, "Refunds")));
          var canvas = panel.openDiagram(diagram).canvas();
          // No activity here: refused and explained, nothing changes.
          var before = workspace.state();
          canvas.setTool(DiagramTool.ACTION);
          canvas.press(new Pt(100, 100), false);
          canvas.release(new Pt(100, 100));
          assertSame(before, workspace.state());
          assertTrue(
              dialogs.errors.getLast().contains("belongs to an activity"),
              dialogs.errors.toString());
          // An activity drawn here belongs to the package; an action drawn inside it to it.
          var refund = click(canvas, DiagramTool.ACTIVITY, new Pt(40, 40), "Refund");
          assertEquals(REQUIREMENTS, snapshot().elements().get(refund).ownerId());
          var check = click(canvas, DiagramTool.ACTION, new Pt(120, 120), "Check receipt");
          assertEquals(refund, snapshot().elements().get(check).ownerId());
        });
  }

  @Test
  void flowToolsJoinNodesOfOneActivity() throws Exception {
    Edt.run(
        () -> {
          var canvas = panel.openDiagram(ACTIVITY_DIAGRAM).canvas();
          var actions = panel.diagramActions();
          var cancel =
              actions.connect(ACTIVITY_DIAGRAM, DiagramTool.CONTROL_FLOW, A_CHECK_OUT, A_DONE);
          var flow =
              (ActivityEdge) snapshot().elements().get(snapshot().edges().get(cancel).elementId());
          assertEquals(PLACE_ORDER_ACTIVITY, flow.ownerId(), "owned by the activity");
          assertEquals(ElementKind.CONTROL_FLOW, flow.kind());
          assertEquals(
              "Control flow (Check out → Activity final node)",
              Labels.summary(workspace.state(), flow));
          var objectFlow =
              actions.connect(ACTIVITY_DIAGRAM, DiagramTool.OBJECT_FLOW, A_CHECK_OUT, A_ORDER);
          assertEquals(
              ElementKind.OBJECT_FLOW,
              snapshot().elements().get(snapshot().edges().get(objectFlow).elementId()).kind());
          assertFalse(canvas.scene().edge(cancel).orElseThrow().notation().dashed());

          // A partition is not a node: refused and explained; nothing changes.
          var before = workspace.state();
          assertNull(
              actions.connect(ACTIVITY_DIAGRAM, DiagramTool.CONTROL_FLOW, A_SHOP_LANE, A_DONE));
          assertSame(before, workspace.state());
          assertTrue(
              dialogs.errors.getLast().contains("two nodes of one activity"),
              dialogs.errors.toString());
        });
  }

  @Test
  void theTreeOffersFlowsAndScopedPartitionChoices() throws Exception {
    var refund = UUID.randomUUID();
    Edt.run(
        () -> {
          // Another activity, whose partition and node must not be offered.
          workspace.execute(
              "Another activity",
              List.of(
                  new CreateElement(
                      refund, ElementKind.ACTIVITY, REQUIREMENTS, Map.of("name", "Refund"), null),
                  new CreateElement(
                      null, ElementKind.ACTIVITY_PARTITION, refund, Map.of("name", "Clerk"), null),
                  new CreateElement(
                      null,
                      ElementKind.OPAQUE_ACTION,
                      refund,
                      Map.of("name", "Check receipt"),
                      null)));
          assertTrue(
              ModelActions.relationshipKinds(snapshot().elements().get(CHECK_OUT))
                  .containsAll(List.of(ElementKind.CONTROL_FLOW, ElementKind.OBJECT_FLOW)));
          // "Control flow to…" offers nodes of the same activity only.
          dialogs.then(
              (Function<List<Dialogs.Choice>, UUID>)
                  choices -> {
                    assertTrue(
                        choices.stream()
                            .allMatch(
                                c ->
                                    snapshot()
                                        .elements()
                                        .get(c.id())
                                        .ownerId()
                                        .equals(PLACE_ORDER_ACTIVITY)),
                        choices.toString());
                    return DONE;
                  });
          assertTrue(panel.actions().createRelationship(CHECK_OUT, ElementKind.CONTROL_FLOW));

          // The partition editor offers the activity's partitions (including subpartitions).
          assertTrue(panel.treePanel().select(CHECK_OUT));
          dialogs.then(
              (Function<List<Dialogs.Choice>, UUID>)
                  choices -> {
                    assertEquals(
                        Set.of(CUSTOMER_LANE, SHOP_LANE),
                        new HashSet<>(choices.stream().map(Dialogs.Choice::id).toList()));
                    return SHOP_LANE;
                  });
          named(panel.properties(), JButton.class, "Choose partition").doClick();
          assertEquals(
              SHOP_LANE, ((OpaqueAction) snapshot().elements().get(CHECK_OUT)).partitionId());

          // Control nodes are created from the tree without a name.
          var count = snapshot().elements().size();
          assertTrue(panel.actions().createElement(refund, ElementKind.FORK_NODE));
          assertEquals(count + 1, snapshot().elements().size());
          assertEquals(List.of(), workspace.state().structuralDiagnostics());
        });
  }
}
