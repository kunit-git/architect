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
          assertEquals(CUSTOMER_LIFELINE, message.sourceId());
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
          // Inside the first operand of the alt fragment, under the frame: owned by the operand.
          var gift = draw(canvas, DiagramTool.SYNCH_MESSAGE, new Pt(280, 426), new Pt(450, 426));
          assertEquals(PAID_OPERAND, snapshot().elements().get(gift).ownerId());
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
          assertEquals(PAID_OPERAND, snapshot().elements().get(message).ownerId());
          assertEquals(List.of(CONFIRM, message), fragments(PAID_OPERAND));
          assertEquals(depth + 1, undoDepth());
          assertEquals(List.of(), workspace.state().diagnostics());
          workspace.undo();
          assertEquals(before.elements(), snapshot().elements());
          workspace.redo();
          assertEquals(PAID_OPERAND, snapshot().elements().get(message).ownerId());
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
  void onAPackagesSequenceDiagramLifelinesNeedAnInteraction() throws Exception {
    var diagram = UUID.randomUUID();
    Edt.run(
        () -> {
          workspace.execute(
              "Create diagram",
              List.of(new CreateDiagram(diagram, DOMAIN, DiagramKind.SEQUENCE_DIAGRAM, "Calls")));
          var canvas = panel.openDiagram(diagram).canvas();
          var before = workspace.state();
          canvas.setTool(DiagramTool.LIFELINE);
          canvas.press(new Pt(100, 100), false);
          canvas.release(new Pt(100, 100));
          assertSame(before, workspace.state());
          assertTrue(
              dialogs.errors.getLast().contains("belongs to an interaction"),
              dialogs.errors.toString());
          // An interaction drawn here belongs to the package; lifelines drawn in its frame to it.
          var refund = click(canvas, DiagramTool.INTERACTION, new Pt(20, 20), "Refund");
          assertEquals(DOMAIN, snapshot().elements().get(refund).ownerId());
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
          assertEquals(refund, message.ownerId());
          assertEquals(
              "Synchronous call (clerk → bank)", Labels.summary(workspace.state(), message));
          assertEquals(List.of(), workspace.state().structuralDiagnostics());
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
