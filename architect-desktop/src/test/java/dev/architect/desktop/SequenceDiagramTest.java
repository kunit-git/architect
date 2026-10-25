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

/** Sequence diagrams in the desktop editor: palette, lifelines, messages and fragments. */
class SequenceDiagramTest {
  static final UUID PLACE = Ids.of("shop:message:Checkout.placeOrder");
  static final UUID CREATE = Ids.of("shop:message:Checkout.create");
  static final UUID AUTHORIZE = Ids.of("shop:message:Checkout.authorize");
  static final UUID AUTHORIZED = Ids.of("shop:message:Checkout.authorized");
  static final UUID CONFIRM = Ids.of("shop:message:Checkout.confirm");
  static final UUID STATUS = Ids.of("shop:message:Checkout.status");

  @TempDir Path temp;
  Workspace workspace;
  ScriptedDialogs dialogs;
  ArchitectPanel panel;

  static UUID view(UUID element) {
    return Ids.of("shop:node:q/" + element);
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

  List<UUID> fragments(UUID owner) {
    return Interactions.fragments(
            ComponentRules.lookup(snapshot(), workspace.state().index()), owner)
        .stream()
        .map(Element::id)
        .toList();
  }

  /** Draws a message with {@code tool} from {@code from} to {@code to}; returns its element. */
  UUID draw(DiagramCanvas canvas, DiagramTool tool, Pt from, Pt to) {
    canvas.setTool(tool);
    canvas.press(from, false);
    canvas.drag(to, false);
    canvas.release(to);
    var edge = canvas.selection().getFirst();
    return snapshot().edges().get(edge).elementId();
  }

  /** Clicks with a node tool; {@code name} null means no name is asked for. */
  UUID click(DiagramCanvas canvas, DiagramTool tool, Pt at, String name) {
    canvas.setTool(tool);
    if (name != null) dialogs.then(name);
    canvas.press(at, false);
    canvas.release(at);
    var view = canvas.selection().getFirst();
    return snapshot().nodes().get(view).elementId();
  }

  @Test
  void theSingleSequenceTreeEntryOpensTheDiagramAndSearchDoesNotDuplicateIt() throws Exception {
    Edt.run(
        () -> {
          var id = UUID.randomUUID();
          workspace.execute(
              "New sequence",
              List.of(
                  new CreateDiagram(id, DOMAIN, DiagramKind.SEQUENCE_DIAGRAM, "Unified calls")));
          var owner = snapshot().diagrams().get(id).ownerId();
          var tree = panel.treePanel();
          assertTrue(tree.select(id));
          assertEquals(List.of(TreeRef.element(owner)), tree.selection());
          assertTrue(tree.model().children(TreeRef.element(owner)).isEmpty());
          assertTrue(tree.openSelected());
          assertEquals(id, panel.activeCanvas().orElseThrow().diagramId());
          tree.filterField().setText("Unified calls");
          assertEquals(1, tree.resultList().getModel().getSize());
          tree.clearFilter();
          assertTrue(panel.actions().rename(owner, "Unified renamed"));
          assertEquals(
              "Unified renamed", panel.activeCanvas().orElseThrow().scene().diagram().name());
          assertTrue(tree.select(id));
          assertEquals(List.of(TreeRef.element(owner)), tree.selection());
          workspace.undo();
          assertEquals("Unified calls", snapshot().diagrams().get(id).name());
          workspace.undo();
          assertFalse(snapshot().elements().containsKey(owner));
          workspace.redo();
          assertTrue(tree.select(id));
          assertTrue(tree.model().children(TreeRef.element(owner)).isEmpty());
        });
  }

  @Test
  void messagesGoWhereTheyAreDrawn() throws Exception {
    Edt.run(
        () -> {
          var palette = DiagramTool.palette(DiagramKind.SEQUENCE_DIAGRAM);
          assertEquals(DiagramTool.SELECT, palette.getFirst());
          assertTrue(
              palette.containsAll(
                  List.of(
                      DiagramTool.LIFELINE,
                      DiagramTool.ALT,
                      DiagramTool.LOOP,
                      DiagramTool.SYNCH_MESSAGE,
                      DiagramTool.REPLY_MESSAGE,
                      DiagramTool.DELETE_MESSAGE)));
          assertEquals("Sequence diagram", Labels.kind(DiagramKind.SEQUENCE_DIAGRAM));
          var canvas = panel.openDiagram(SEQUENCE_DIAGRAM).canvas();
          // Between the create message (y 186) and the authorization (y 246): one undo step, no
          // view other than the new edge.
          var depth = undoDepth();
          var nodes = snapshot().nodes();
          var check = draw(canvas, DiagramTool.ASYNCH_MESSAGE, new Pt(105, 200), new Pt(600, 200));
          assertEquals(depth + 1, undoDepth());
          assertEquals(nodes, snapshot().nodes());
          var message = (Message) snapshot().elements().get(check);
          assertEquals(MessageSort.ASYNCH_CALL, message.messageSort());
          assertEquals(CUSTOMER_LIFELINE, message.ownerId());
          assertEquals(GATEWAY_LIFELINE, message.targetId());
          assertEquals(
              List.of(PLACE, CREATE, check, AUTHORIZE, AUTHORIZED, PAYMENT_ALT, STATUS),
              fragments(CHECKOUT));
          // The new message has a row: the authorization moved down.
          assertEquals(
              286,
              canvas
                  .scene()
                  .edge(Ids.of("shop:edge:q/" + AUTHORIZE))
                  .orElseThrow()
                  .path()
                  .getFirst()
                  .y());
          // Inside the first operand of the alt fragment, under the frame: among its fragments.
          var gift = draw(canvas, DiagramTool.SYNCH_MESSAGE, new Pt(280, 426), new Pt(450, 426));
          assertEquals(PAID_OPERAND, ((Message) snapshot().elements().get(gift)).enclosingId());
          assertEquals(List.of(CONFIRM, gift), fragments(PAID_OPERAND));
          // A message to itself; a message between lifelines of different interactions is
          // refused and explained.
          var self = draw(canvas, DiagramTool.REPLY_MESSAGE, new Pt(600, 120), new Pt(600, 130));
          assertEquals(GATEWAY_LIFELINE, ((Message) snapshot().elements().get(self)).targetId());
          assertEquals(PLACE, fragments(CHECKOUT).get(1));
          assertEquals(List.of(), workspace.state().structuralDiagnostics());
        });
  }

  @Test
  void drawingInsideAHiddenFragmentKeepsItsOperandAndSupportsUndo() throws Exception {
    Edt.run(
        () -> {
          var canvas = panel.openDiagram(SEQUENCE_DIAGRAM).canvas();
          workspace.execute("Hide fragment", List.of(Delete.of(view(PAYMENT_ALT))));
          var before = snapshot();
          var depth = undoDepth();
          var message =
              draw(canvas, DiagramTool.ASYNCH_MESSAGE, new Pt(280, 335), new Pt(450, 335));
          assertEquals(PAID_OPERAND, ((Message) snapshot().elements().get(message)).enclosingId());
          assertEquals(List.of(CONFIRM, message), fragments(PAID_OPERAND));
          assertEquals(depth + 1, undoDepth());
          assertEquals(List.of(), workspace.state().diagnostics());
          workspace.undo();
          assertEquals(before.elements(), snapshot().elements());
          workspace.redo();
          assertEquals(PAID_OPERAND, ((Message) snapshot().elements().get(message)).enclosingId());
        });
  }

  @Test
  void lifelinesAndFragmentsBelongToTheInteraction() throws Exception {
    Edt.run(
        () -> {
          var canvas = panel.openDiagram(SEQUENCE_DIAGRAM).canvas();
          // An anonymous lifeline drawn in the frame: its head lines up with the others.
          var clerk = click(canvas, DiagramTool.LIFELINE, new Pt(700, 300), "");
          var lifeline = (Lifeline) snapshot().elements().get(clerk);
          assertEquals(CHECKOUT, lifeline.ownerId());
          assertEquals("", lifeline.name());
          var head = snapshot().nodes().get(canvas.selection().getFirst());
          assertEquals(60, head.bounds().y().doubleValue());
          // A loop fragment after the authorization, with its first operand, in one undo step.
          var depth = undoDepth();
          var loop = click(canvas, DiagramTool.LOOP, new Pt(300, 295), null);
          assertEquals(depth + 1, undoDepth());
          assertEquals(
              InteractionOperator.LOOP,
              ((CombinedFragment) snapshot().elements().get(loop)).interactionOperator());
          assertEquals(
              List.of(PLACE, CREATE, AUTHORIZE, AUTHORIZED, loop, PAYMENT_ALT, STATUS),
              fragments(CHECKOUT));
          var operands =
              Interactions.operands(
                  ComponentRules.lookup(snapshot(), workspace.state().index()), loop);
          assertEquals(1, operands.size());
          // The fragment's shape is laid out, not stored: dragging it changes nothing.
          var fragmentView = canvas.selection().getFirst();
          canvas.setTool(DiagramTool.SELECT);
          var before = workspace.state();
          // Its left margin, outside every lifeline.
          var bounds = canvas.scene().node(fragmentView).orElseThrow().bounds();
          var at = new Pt(bounds.x() + 3, bounds.y() + 2);
          assertEquals(Optional.of(fragmentView), canvas.scene().hit(at, 1));
          canvas.press(at, false);
          canvas.drag(new Pt(at.x() + 80, at.y() + 80), false);
          canvas.release(new Pt(at.x() + 80, at.y() + 80));
          assertSame(before, workspace.state());
          assertEquals(List.of(), workspace.state().structuralDiagnostics());
        });
  }

  @Test
  void aNewSequenceDiagramOwnsItsInteractionAndAcceptsLifelinesImmediately() throws Exception {
    var diagram = UUID.randomUUID();
    Edt.run(
        () -> {
          workspace.execute(
              "Create diagram",
              List.of(new CreateDiagram(diagram, DOMAIN, DiagramKind.SEQUENCE_DIAGRAM, "Calls")));
          var canvas = panel.openDiagram(diagram).canvas();
          var refund = snapshot().diagrams().get(diagram).ownerId();
          assertInstanceOf(UmlInteraction.class, snapshot().elements().get(refund));
          assertEquals(DOMAIN, snapshot().elements().get(refund).ownerId());
          assertFalse(
              DiagramTool.palette(DiagramKind.SEQUENCE_DIAGRAM).contains(DiagramTool.INTERACTION));
          assertTrue(canvas.scene().frame().isPresent());
          var clerk = click(canvas, DiagramTool.LIFELINE, new Pt(60, 80), "clerk");
          assertEquals(refund, snapshot().elements().get(clerk).ownerId());
          var bank = click(canvas, DiagramTool.LIFELINE, new Pt(240, 80), "bank");
          var call =
              panel
                  .diagramActions()
                  .connect(
                      diagram,
                      DiagramTool.SYNCH_MESSAGE,
                      canvas.scene().viewsOf(clerk).getFirst(),
                      canvas.scene().viewsOf(bank).getFirst());
          var message = snapshot().elements().get(snapshot().edges().get(call).elementId());
          assertEquals(refund, ((Message) message).enclosingId());
          assertEquals(
              "Synchronous call (clerk → bank)", Labels.summary(workspace.state(), message));
          assertEquals(List.of(), workspace.state().structuralDiagnostics());
        });
  }

  @Test
  void everyDiagramHasAResizableFrameThatDefinesBothExports() throws Exception {
    Edt.run(
        () -> {
          for (var kind : DiagramKind.values()) {
            var id = UUID.randomUUID();
            workspace.execute(
                "Create", List.of(new CreateDiagram(id, DOMAIN, kind, "Framed " + kind)));
            var canvas = panel.openDiagram(id).canvas();
            assertEquals(DiagramFrame.DEFAULT, canvas.scene().exportBounds());
            canvas.setTool(DiagramTool.SELECT);
            canvas.press(new Pt(10, 10), false);
            canvas.release(new Pt(10, 10));
            assertEquals(List.of(id), canvas.selection());
            canvas.press(new Pt(960, 640), false);
            canvas.drag(new Pt(1120, 720), false);
            assertEquals(new Rect(0, 0, 1120, 720), canvas.shownScene().exportBounds());
            canvas.release(new Pt(1120, 720));
            assertEquals(new Rect(0, 0, 1120, 720), canvas.scene().exportBounds());
            var image = DiagramPainter.image(canvas.scene(), 1, canvas.getFont());
            assertEquals(1120, image.getWidth());
            assertEquals(720, image.getHeight());
            if (kind == DiagramKind.SEQUENCE_DIAGRAM) {
              var file = temp.resolve("framed.png");
              dialogs.then(file);
              assertTrue(panel.diagramActions().exportPng(canvas.scene(), canvas.getFont()));
              var exported = javax.imageio.ImageIO.read(file.toFile());
              assertEquals(1120, exported.getWidth());
              assertEquals(720, exported.getHeight());
            }
            assertTrue(SvgExport.write(canvas.scene()).contains("viewBox=\"0 0 1120 720\""));
            workspace.undo();
            assertEquals(DiagramFrame.DEFAULT, canvas.scene().exportBounds());
            workspace.redo();
            assertEquals(new Rect(0, 0, 1120, 720), canvas.scene().exportBounds());
            canvas.removeSelection();
            assertTrue(
                snapshot().diagrams().containsKey(id), "the frame cannot be deleted as a view");
          }
        });
  }

  @Test
  void shrinkingTheFrameKeepsAllContentAndExportsInside() throws Exception {
    Edt.run(
        () -> {
          var canvas = panel.openDiagram(SEQUENCE_DIAGRAM).canvas();
          assertTrue(panel.diagramActions().resize(SEQUENCE_DIAGRAM, new Rect(50, 50, 80, 80)));
          var bounds = canvas.scene().exportBounds();
          assertTrue(bounds.contains(canvas.scene().contentExtent()));
          assertEquals(bounds, DiagramFrame.bounds(snapshot().diagrams().get(SEQUENCE_DIAGRAM)));
          var image = DiagramPainter.image(canvas.scene(), 1, canvas.getFont());
          assertEquals((int) Math.ceil(bounds.width()), image.getWidth());
          assertEquals((int) Math.ceil(bounds.height()), image.getHeight());
          assertTrue(panel.actions().save());
          assertTrue(panel.actions().closeModel());
          assertTrue(panel.actions().openPath(temp.resolve("shop")));
          assertEquals(bounds, panel.openDiagram(SEQUENCE_DIAGRAM).canvas().scene().exportBounds());
        });
  }

  @Test
  void legacyEmptySequenceDiagramsAcquireAnInteractionOnFirstEdit() throws Exception {
    Edt.run(
        () -> {
          var diagramId = UUID.randomUUID();
          workspace.execute(
              "Legacy diagram",
              List.of(
                  new CreateDiagram(diagramId, CHECKOUT, DiagramKind.SEQUENCE_DIAGRAM, "Legacy"),
                  Move.to(diagramId, DOMAIN)));
          var canvas = panel.openDiagram(diagramId).canvas();
          var lifeline = click(canvas, DiagramTool.LIFELINE, new Pt(80, 80), "caller");
          var interaction = snapshot().elements().get(lifeline).ownerId();
          assertInstanceOf(UmlInteraction.class, snapshot().elements().get(interaction));
          assertEquals(interaction, snapshot().diagrams().get(diagramId).ownerId());
          workspace.undo();
          assertEquals(DOMAIN, snapshot().diagrams().get(diagramId).ownerId());
          assertFalse(snapshot().elements().containsKey(interaction));
        });
  }

  @Test
  void theTreeOffersMessagesAndReordersThem() throws Exception {
    Edt.run(
        () -> {
          assertEquals(
              List.of(ElementKind.MESSAGE),
              ModelActions.relationshipKinds(snapshot().elements().get(ORDER_LIFELINE)));
          // "Message to…" offers the interaction's lifelines, the source included.
          dialogs.then(
              (Function<List<Dialogs.Choice>, UUID>)
                  choices -> {
                    assertEquals(4, choices.size(), choices.toString());
                    return CUSTOMER_LIFELINE;
                  });
          assertTrue(panel.actions().createRelationship(SERVICE_LIFELINE, ElementKind.MESSAGE));
          assertEquals(7, fragments(CHECKOUT).size());
          // Reordering moves a message among messages and fragments alike.
          assertTrue(panel.actions().reorder(TreeRef.element(STATUS), true));
          assertEquals(List.of(STATUS, PAYMENT_ALT), fragments(CHECKOUT).subList(4, 6));
          // A combined fragment created from the tree gets its first operand.
          var count = snapshot().elements().size();
          assertTrue(panel.actions().createElement(CHECKOUT, ElementKind.COMBINED_FRAGMENT));
          assertEquals(count + 2, snapshot().elements().size());
          assertEquals(List.of(), workspace.state().diagnostics());
        });
  }
}
