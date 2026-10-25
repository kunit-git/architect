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

/** Activity diagrams in the desktop editor: palette, activities, swimlanes and flows. */
class ActivityDiagramTest {
  static final UUID A_CHECK_OUT = view(CHECK_OUT);
  static final UUID A_DONE = view(DONE);
  static final UUID A_ORDER = view(ORDER_OBJECT);
  static final UUID A_SHOP = view(SHOP);
  static final UUID A_CUSTOMER = view(CUSTOMER);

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
  void nodesDrawnInALaneAreExecutedByItsElement() throws Exception {
    Edt.run(
        () -> {
          var palette = DiagramTool.palette(DiagramKind.ACTIVITY_DIAGRAM);
          assertEquals(DiagramTool.SELECT, palette.getFirst());
          assertTrue(
              palette.containsAll(
                  List.of(
                      DiagramTool.OBJECT,
                      DiagramTool.CLASS,
                      DiagramTool.COMPONENT,
                      DiagramTool.ACTOR,
                      DiagramTool.ACTION,
                      DiagramTool.DECISION_NODE,
                      DiagramTool.FORK_NODE,
                      DiagramTool.CONTROL_FLOW,
                      DiagramTool.OBJECT_FLOW)));
          assertEquals("Activity diagram", Labels.kind(DiagramKind.ACTIVITY_DIAGRAM));
          var canvas = panel.openDiagram(ACTIVITY_DIAGRAM).canvas();
          // The Customer actor and the Shop component are drawn as swimlanes.
          var shop = canvas.scene().node(A_SHOP).orElseThrow().content();
          assertEquals(NodeContent.Shape.PARTITION, shop.shape());
          assertEquals(List.of("«component»"), shop.keywords());
          assertEquals("Customer", canvas.scene().node(A_CUSTOMER).orElseThrow().content().name());
          // In the Customer lane (20,20 300×750): owned by the activity, executed by Customer.
          var browse = click(canvas, DiagramTool.ACTION, new Pt(250, 150), "Browse");
          var action = (OpaqueAction) snapshot().elements().get(browse);
          assertEquals(PLACE_ORDER_ACTIVITY, action.ownerId());
          assertEquals(CUSTOMER, action.responsibleId());
          assertNull(action.partitionId());
          assertEquals(
              Optional.of(A_CUSTOMER), canvas.scene().parent(canvas.selection().getFirst()));
          // Control nodes are created unnamed, without asking, in one undo step.
          var depth = undoDepth();
          var decision = click(canvas, DiagramTool.DECISION_NODE, new Pt(560, 300), null);
          assertEquals(depth + 1, undoDepth());
          var control = (ControlNode) snapshot().elements().get(decision);
          assertEquals(ElementKind.DECISION_NODE, control.kind());
          assertEquals("", control.name());
          assertEquals(SHOP, control.responsibleId());
          // Outside every lane: owned by the diagram's activity, executed by nothing in particular.
          var audit = click(canvas, DiagramTool.ACTION, new Pt(700, 300), "Audit");
          assertNull(((OpaqueAction) snapshot().elements().get(audit)).responsibleId());
          assertEquals(PLACE_ORDER_ACTIVITY, snapshot().elements().get(audit).ownerId());
          assertEquals(List.of(), workspace.state().structuralDiagnostics());
        });
  }

  @Test
  void movingANodeToAnotherLaneChangesWhoExecutesIt() throws Exception {
    Edt.run(
        () -> {
          panel.openDiagram(ACTIVITY_DIAGRAM);
          var actions = panel.diagramActions();
          // Check out (70,190 100×40) is in the Customer lane; the Shop lane is at 320,20 300×750.
          assertTrue(actions.move(List.of(A_CHECK_OUT), 300, 0));
          assertEquals(SHOP, ((OpaqueAction) snapshot().elements().get(CHECK_OUT)).responsibleId());
          assertEquals(A_SHOP, snapshot().nodes().get(A_CHECK_OUT).parentId());
          // Out of its lane, onto free space: executed by nothing; its owner never changes.
          assertTrue(actions.move(List.of(A_CHECK_OUT), 400, 0));
          var moved = (OpaqueAction) snapshot().elements().get(CHECK_OUT);
          assertNull(moved.responsibleId());
          assertEquals(PLACE_ORDER_ACTIVITY, moved.ownerId());
          assertNull(snapshot().nodes().get(A_CHECK_OUT).parentId());
          workspace.undo();
          workspace.undo();
          assertEquals(
              CUSTOMER, ((OpaqueAction) snapshot().elements().get(CHECK_OUT)).responsibleId());
        });
  }

  @Test
  void aPackagesActivityDiagramHoldsTopLevelContentAndLanes() throws Exception {
    var diagram = UUID.randomUUID();
    Edt.run(
        () -> {
          workspace.execute(
              "Create diagram",
              List.of(
                  new CreateDiagram(
                      diagram, REQUIREMENTS, DiagramKind.ACTIVITY_DIAGRAM, "Refunds")));
          var canvas = panel.openDiagram(diagram).canvas();
          // No activity needed: an action drawn here belongs to the diagram's package.
          var receive = click(canvas, DiagramTool.ACTION, new Pt(60, 400), "Receive request");
          assertEquals(REQUIREMENTS, snapshot().elements().get(receive).ownerId());
          // A class created here is a new element of the package, drawn as a lane.
          var clerk = click(canvas, DiagramTool.CLASS, new Pt(300, 20), "Clerk");
          assertEquals(REQUIREMENTS, snapshot().elements().get(clerk).ownerId());
          var lane = canvas.selection().getFirst();
          assertEquals(
              NodeContent.Shape.PARTITION,
              canvas.scene().node(lane).orElseThrow().content().shape());
          var laneBounds = canvas.scene().node(lane).orElseThrow().bounds();
          var check =
              click(
                  canvas,
                  DiagramTool.ACTION,
                  new Pt(laneBounds.x() + 20, laneBounds.y() + 100),
                  "Check receipt");
          var checkAction = (OpaqueAction) snapshot().elements().get(check);
          assertEquals(REQUIREMENTS, checkAction.ownerId(), "the lane does not own it");
          assertEquals(clerk, checkAction.responsibleId());
          // Its lane is a class, so the action should call one of its operations.
          assertTrue(
              dev.architect.validation.ModelValidator.validate(snapshot()).stream()
                  .anyMatch(
                      d -> d.code().equals("ACTION_NOT_A_FUNCTION") && d.ids().contains(check)));
          // Flows join nodes outside activities, owned by their source node.
          var actions = panel.diagramActions();
          var receiveView = canvas.scene().viewsOf(receive).getFirst();
          var checkView = canvas.scene().viewsOf(check).getFirst();
          var flow = actions.connect(diagram, DiagramTool.CONTROL_FLOW, receiveView, checkView);
          assertEquals(
              receive,
              snapshot().elements().get(snapshot().edges().get(flow).elementId()).ownerId());
          // An activity drawn here belongs to the package; an action drawn inside it to it, and
          // no flow joins it to the top-level nodes.
          var refund = click(canvas, DiagramTool.ACTIVITY, new Pt(40, 900), "Refund");
          assertEquals(REQUIREMENTS, snapshot().elements().get(refund).ownerId());
          var pay = click(canvas, DiagramTool.ACTION, new Pt(120, 980), "Pay back");
          assertEquals(refund, snapshot().elements().get(pay).ownerId());
          var before = workspace.state();
          assertNull(
              actions.connect(
                  diagram,
                  DiagramTool.CONTROL_FLOW,
                  checkView,
                  canvas.scene().viewsOf(pay).getFirst()));
          assertSame(before, workspace.state());
          assertEquals(List.of(), workspace.state().structuralDiagnostics());

          // Deleting the diagram deletes its views only: lanes and nodes stay in the model.
          workspace.execute("Delete", List.of(Delete.of(diagram)));
          assertTrue(snapshot().elements().containsKey(clerk));
          assertTrue(snapshot().elements().containsKey(check));
          assertEquals(clerk, ((OpaqueAction) snapshot().elements().get(check)).responsibleId());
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
          assertEquals(CHECK_OUT, flow.ownerId(), "owned by its source node");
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

          // A lane is not a node: refused and explained; nothing changes.
          var before = workspace.state();
          assertNull(actions.connect(ACTIVITY_DIAGRAM, DiagramTool.CONTROL_FLOW, A_SHOP, A_DONE));
          assertSame(before, workspace.state());
          assertTrue(
              dialogs.errors.getLast().contains("control nodes or object nodes of one activity"),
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

          // The responsible editor offers objects, classes, components and actors.
          assertTrue(panel.treePanel().select(CHECK_OUT));
          dialogs.then(
              (Function<List<Dialogs.Choice>, UUID>)
                  choices -> {
                    assertTrue(
                        choices.stream()
                            .allMatch(
                                c ->
                                    UmlRules.LANE_KINDS.contains(
                                        snapshot().elements().get(c.id()).kind())),
                        choices.toString());
                    assertTrue(choices.stream().anyMatch(c -> c.id().equals(ORDER_42)));
                    return SHOP;
                  });
          named(panel.properties(), JButton.class, "Choose responsible").doClick();
          assertEquals(SHOP, ((OpaqueAction) snapshot().elements().get(CHECK_OUT)).responsibleId());

          // Control nodes are created from the tree without a name.
          var count = snapshot().elements().size();
          assertTrue(panel.actions().createElement(refund, ElementKind.FORK_NODE));
          assertEquals(count + 1, snapshot().elements().size());
          assertEquals(List.of(), workspace.state().structuralDiagnostics());
        });
  }

  @Test
  void flowsJoinActivitiesAsTheyJoinActions() throws Exception {
    var diagram = UUID.randomUUID();
    Edt.run(
        () -> {
          workspace.execute(
              "Create diagram",
              List.of(
                  new CreateDiagram(
                      diagram, REQUIREMENTS, DiagramKind.ACTIVITY_DIAGRAM, "Handover")));
          var canvas = panel.openDiagram(diagram).canvas();
          var class1 = click(canvas, DiagramTool.CLASS, new Pt(20, 20), "Class1");
          var lane1 = canvas.scene().node(canvas.selection().getFirst()).orElseThrow().bounds();
          var class2 = click(canvas, DiagramTool.CLASS, new Pt(lane1.maxX() + 800, 20), "Class2");
          var lane2 = canvas.scene().node(canvas.selection().getFirst()).orElseThrow().bounds();
          // An activity drawn in a lane is a behavior of the lane's class.
          var activity1 =
              click(
                  canvas,
                  DiagramTool.ACTIVITY,
                  new Pt(lane1.x() + 20, lane1.y() + 80),
                  "Activity1");
          assertEquals(class1, snapshot().elements().get(activity1).ownerId());
          var activity2 =
              click(
                  canvas,
                  DiagramTool.ACTIVITY,
                  new Pt(lane2.x() + 20, lane2.y() + 80),
                  "Activity2");
          assertEquals(class2, snapshot().elements().get(activity2).ownerId());
          var action =
              click(canvas, DiagramTool.ACTION, new Pt(lane2.x() + 20, lane2.y() + 400), "Action1");
          var actions = panel.diagramActions();
          var view1 = canvas.scene().viewsOf(activity1).getFirst();
          var view2 = canvas.scene().viewsOf(activity2).getFirst();
          var viewAction = canvas.scene().viewsOf(action).getFirst();
          // Activity to activity, activity to action and action to activity, control or object
          // flows alike, each owned by its source.
          for (var ends :
              List.of(
                  List.of(view1, view2, activity1),
                  List.of(view1, viewAction, activity1),
                  List.of(viewAction, view2, action)))
            for (var tool : List.of(DiagramTool.CONTROL_FLOW, DiagramTool.OBJECT_FLOW)) {
              var edge = actions.connect(diagram, tool, ends.get(0), ends.get(1));
              assertNotNull(edge, tool + " " + ends);
              var flow =
                  (ActivityEdge)
                      snapshot().elements().get(snapshot().edges().get(edge).elementId());
              assertEquals(ends.get(2), flow.ownerId());
              assertEquals(tool.kind, flow.kind());
            }
          assertEquals(List.of(), workspace.state().structuralDiagnostics());
          assertTrue(
              dev.architect.validation.ModelValidator.validate(snapshot()).stream()
                  .noneMatch(d -> d.code().equals("ACTIVITY_EDGE_OUT_OF_SCOPE")));
          // The tree offers flows from an activity, to activities too.
          assertTrue(
              ModelActions.relationshipKinds(snapshot().elements().get(activity1))
                  .contains(ElementKind.CONTROL_FLOW));

          // A node inside an activity is not joined to steps outside it.
          var inner =
              click(canvas, DiagramTool.ACTION, new Pt(lane1.x() + 60, lane1.y() + 140), "Inner");
          assertEquals(activity1, snapshot().elements().get(inner).ownerId());
          var before = workspace.state();
          assertNull(
              actions.connect(
                  diagram,
                  DiagramTool.CONTROL_FLOW,
                  canvas.scene().viewsOf(inner).getFirst(),
                  view2));
          assertSame(before, workspace.state());
        });
  }

  @Test
  void doubleClickingAnActivityOrACallToItOpensItsWorkflow() throws Exception {
    Edt.run(
        () -> {
          panel.openDiagram(ACTIVITY_DIAGRAM);
          // Pay has no diagram yet; Place order's diagram is the one already shown.
          assertFalse(panel.openWorkflow(PAY_CALL, ACTIVITY_DIAGRAM));
          assertFalse(panel.openWorkflow(PLACE_ORDER_ACTIVITY, ACTIVITY_DIAGRAM));
          assertFalse(panel.openWorkflow(CHECK_OUT, ACTIVITY_DIAGRAM));
          var payDiagram = UUID.randomUUID();
          workspace.execute(
              "Create diagram",
              List.of(
                  new CreateDiagram(
                      payDiagram, PAY_ACTIVITY, DiagramKind.ACTIVITY_DIAGRAM, "Pay flow")));
          assertTrue(panel.openWorkflow(PAY_CALL, ACTIVITY_DIAGRAM));
          assertEquals(payDiagram, panel.activeCanvas().orElseThrow().diagramId());
          assertTrue(panel.openWorkflow(PLACE_ORDER_ACTIVITY, payDiagram));
          assertEquals(ACTIVITY_DIAGRAM, panel.activeCanvas().orElseThrow().diagramId());
        });
  }

  @Test
  void droppingAnOperationOnAnActivityDiagramCreatesACallToIt() throws Exception {
    Edt.run(
        () -> {
          assertTrue(
              DiagramTool.palette(DiagramKind.ACTIVITY_DIAGRAM)
                  .contains(DiagramTool.CALL_OPERATION_ACTION));
          assertTrue(
              DiagramTool.palette(DiagramKind.CLASS_DIAGRAM).contains(DiagramTool.DATA_TYPE));
          var canvas = panel.openDiagram(ACTIVITY_DIAGRAM).canvas();
          var authorize = Ids.of("shop:operation:IPayments.authorize");
          int depth = undoDepth();
          // In the Shop lane (320,20 300×750): owned by the activity, executed by Shop, one step.
          canvas.dropElements(List.of(authorize), new Pt(340, 600));
          assertEquals(depth + 1, undoDepth());
          var view = canvas.selection().getFirst();
          var action =
              (CallOperationAction)
                  snapshot().elements().get(snapshot().nodes().get(view).elementId());
          assertEquals(
              new CallOperationAction(
                  action.id(),
                  PLACE_ORDER_ACTIVITY,
                  "authorize",
                  authorize,
                  null,
                  SHOP,
                  "",
                  Extensions.NONE),
              action);
          assertEquals(
              "authorize → IPayments::authorize", Labels.summary(workspace.state(), action));
          // Dropping it again calls it again: an operation may be called by many actions.
          canvas.dropElements(List.of(authorize), new Pt(340, 600));
          assertEquals(
              2,
              snapshot().elements().values().stream()
                  .filter(
                      e -> e instanceof CallOperationAction c && authorize.equals(c.operationId()))
                  .count());
          workspace.undo();
          workspace.undo();
          assertFalse(snapshot().elements().containsKey(action.id()));

          // On a class diagram an operation is shown inside its classifier, not as a node.
          var domain = panel.openDiagram(DOMAIN_DIAGRAM).canvas();
          int nodes = snapshot().nodes().size();
          domain.dropElements(List.of(authorize), new Pt(600, 600));
          assertEquals(nodes, snapshot().nodes().size());
        });
  }
}
