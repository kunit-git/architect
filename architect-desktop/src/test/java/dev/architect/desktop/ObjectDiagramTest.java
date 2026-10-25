package dev.architect.desktop;

import static dev.architect.testkit.ShopModel.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.diagrams.*;
import dev.architect.model.*;
import dev.architect.testkit.Ids;
import java.nio.file.*;
import java.util.*;
import java.util.List;
import java.util.function.Function;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 * Object diagrams in the desktop editor: objects, slots and links; objects dropped on sequence
 * diagrams become lifelines representing them (ADR 0008 §13).
 */
class ObjectDiagramTest {
  static final UUID O_ORDER = Ids.of("shop:node:o/order42");
  static final UUID O_LINE = Ids.of("shop:node:o/line1");
  static final UUID NUMBER = Ids.of("shop:attribute:Order.number");

  @TempDir Path temp;
  Workspace workspace;
  ScriptedDialogs dialogs;
  ArchitectPanel panel;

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

  UUID click(DiagramCanvas canvas, DiagramTool tool, Pt at, String name) {
    canvas.setTool(tool);
    dialogs.then(name);
    canvas.press(at, false);
    canvas.release(at);
    return canvas.selection().getFirst();
  }

  static Function<List<Dialogs.Choice>, UUID> choose(UUID id) {
    return choices -> {
      assertTrue(choices.stream().anyMatch(c -> c.id().equals(id)), choices.toString());
      return id;
    };
  }

  @Test
  void thePaletteCreatesObjectsThatMayBeAnonymousAndLinksThatFindTheirAssociation()
      throws Exception {
    Edt.run(
        () -> {
          assertEquals(
              List.of(
                  DiagramTool.SELECT,
                  DiagramTool.OBJECT,
                  DiagramTool.CLASS,
                  DiagramTool.PACKAGE,
                  DiagramTool.LINK,
                  DiagramTool.DEPENDENCY),
              DiagramTool.palette(DiagramKind.OBJECT_DIAGRAM));
          assertEquals("Object diagram", Labels.kind(DiagramKind.OBJECT_DIAGRAM));
          assertEquals("Object", Labels.kind(ElementKind.INSTANCE_SPECIFICATION));
          var canvas = panel.openDiagram(OBJECT_DIAGRAM).canvas();
          int depth = undoDepth();
          var anonymousView = click(canvas, DiagramTool.OBJECT, new Pt(80, 300), "  ");
          var anonymous =
              (InstanceSpecification)
                  snapshot().elements().get(snapshot().nodes().get(anonymousView).elementId());
          assertEquals("", anonymous.name(), "an empty name makes an anonymous object");
          assertEquals(DOMAIN, anonymous.ownerId(), "owned by the diagram's package");
          assertEquals(depth + 1, undoDepth(), "object and view in one step");
          assertEquals(":", canvas.scene().node(anonymousView).orElseThrow().content().name());

          // A link between objects of Order and OrderLine is an instance of their only
          // association; one between unclassified objects is of none.
          workspace.execute(
              "Classify",
              List.of(
                  new dev.architect.commands.SetProperty(
                      anonymous.id(), "classifierId", ORDER_LINE)));
          var edge =
              panel
                  .diagramActions()
                  .connect(OBJECT_DIAGRAM, DiagramTool.LINK, O_ORDER, anonymousView);
          var link = (Link) snapshot().elements().get(snapshot().edges().get(edge).elementId());
          assertEquals(ORDER_LINES, link.associationId());
          assertEquals(ORDER_42, link.ownerId());
          assertEquals(
              List.of("lines"),
              canvas.scene().edge(edge).orElseThrow().notation().targetLabels(),
              "the new line plays the lines end");
          var other = click(canvas, DiagramTool.OBJECT, new Pt(400, 300), "x");
          var plain =
              panel
                  .diagramActions()
                  .connect(OBJECT_DIAGRAM, DiagramTool.LINK, other, anonymousView);
          assertNull(
              ((Link) snapshot().elements().get(snapshot().edges().get(plain).elementId()))
                  .associationId());
          assertEquals(
              "Link of Association (order42 — Object)",
              Labels.summary(workspace.state(), link),
              "the anonymous object is named by its kind in the tree");
          assertEquals(List.of(), workspace.state().structuralDiagnostics());
        });
  }

  @Test
  void theTreeInstantiatesClassifiersAndGivesSlotsToTheirAttributes() throws Exception {
    Edt.run(
        () -> {
          var actions = panel.actions();
          dialogs.then("order7");
          assertTrue(actions.instantiate(ORDER));
          var order7 =
              snapshot().elements().values().stream()
                  .filter(e -> e instanceof InstanceSpecification i && i.name().equals("order7"))
                  .map(InstanceSpecification.class::cast)
                  .findFirst()
                  .orElseThrow();
          assertEquals(ORDER, order7.classifierId());
          assertEquals(DOMAIN, order7.ownerId(), "in the classifier's package");
          assertEquals("order7 : Order", Labels.summary(workspace.state(), order7));

          dialogs.then(choose(NUMBER), "7");
          assertTrue(actions.createSlot(order7.id()));
          var slot =
              snapshot().elements().values().stream()
                  .filter(e -> e instanceof Slot s && s.ownerId().equals(order7.id()))
                  .map(Slot.class::cast)
                  .findFirst()
                  .orElseThrow();
          assertEquals(NUMBER, slot.definingFeatureId());
          assertEquals("number = 7", Labels.summary(workspace.state(), slot));

          // Only attributes without a slot are offered; with none left, the tree explains why.
          dialogs.then(
              (Function<List<Dialogs.Choice>, UUID>)
                  choices -> {
                    assertEquals(
                        List.of(Ids.of("shop:attribute:Order.total")),
                        choices.stream().map(Dialogs.Choice::id).toList());
                    return null;
                  });
          assertFalse(actions.createSlot(order7.id()));
          assertFalse(actions.createSlot(ORDER_42));
          assertTrue(dialogs.errors.getLast().contains("has a slot"), dialogs.errors.toString());

          // The generic tree creation asks for an object's name and allows none.
          dialogs.then("");
          assertTrue(actions.createElement(DOMAIN, ElementKind.INSTANCE_SPECIFICATION));
          assertTrue(
              ModelActions.relationshipKinds(order7)
                  .containsAll(List.of(ElementKind.LINK, ElementKind.DEPENDENCY)));
          assertEquals(List.of(), workspace.state().structuralDiagnostics());
        });
  }

  @Test
  void droppingAnObjectOnASequenceDiagramCreatesALifelineRepresentingIt() throws Exception {
    Edt.run(
        () -> {
          var canvas = panel.openDiagram(SEQUENCE_DIAGRAM).canvas();
          var heads = new TreeSet<Double>();
          for (var node : snapshot().nodes().values())
            if (node.diagramId().equals(SEQUENCE_DIAGRAM)
                && snapshot().elements().get(node.elementId()) instanceof Lifeline)
              heads.add(node.bounds().y().doubleValue());
          int depth = undoDepth();
          canvas.dropElements(List.of(ORDER_42), new Pt(100, 300));
          assertEquals(depth + 1, undoDepth());
          var view = canvas.selection().getFirst();
          var lifeline =
              (Lifeline) snapshot().elements().get(snapshot().nodes().get(view).elementId());
          assertEquals(CHECKOUT, lifeline.ownerId());
          assertEquals(ORDER_42, lifeline.instanceId());
          assertEquals("", lifeline.name());
          assertNull(lifeline.typeId());
          assertEquals(
              heads.first(),
              snapshot().nodes().get(view).bounds().y().doubleValue(),
              "the head is level with the others");
          var shape = canvas.scene().node(view).orElseThrow();
          assertEquals("order42 : Order", shape.content().name());
          for (var n : canvas.scene().nodes())
            if (n != shape && n.kind() == ElementKind.LIFELINE)
              assertFalse(
                  n.bounds().x() < shape.bounds().maxX() && shape.bounds().x() < n.bounds().maxX(),
                  "in a free column");
          assertEquals("order42 : Order → order42", Labels.summary(workspace.state(), lifeline));
          workspace.undo();
          assertFalse(snapshot().elements().containsKey(lifeline.id()));

          // On an object diagram the object itself is shown.
          var objects = panel.openDiagram(OBJECT_DIAGRAM).canvas();
          objects.dropElements(List.of(ORDER_42), new Pt(600, 300));
          assertEquals(
              ORDER_42, snapshot().nodes().get(objects.selection().getFirst()).elementId());
        });
  }
}
