package dev.architect.desktop;

import static dev.architect.desktop.ArchitectPanelTest.named;
import static dev.architect.testkit.ShopModel.*;
import static org.junit.jupiter.api.Assertions.*;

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

/** Use case diagrams in the desktop editor: palette, subjects, include and extend (ADR 0008). */
class UseCaseDiagramTest {
  static final UUID U_CUSTOMER = Ids.of("shop:node:u/Customer");
  static final UUID U_BROWSE = Ids.of("shop:node:u/Browse");
  static final UUID U_PLACE = Ids.of("shop:node:u/PlaceOrder");
  static final UUID U_PAY = Ids.of("shop:node:u/Pay");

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
    var view = canvas.selection().getFirst();
    return snapshot().nodes().get(view).elementId();
  }

  @Test
  void thePaletteCreatesActorsAndUseCasesInsideOrOutsideASubject() throws Exception {
    Edt.run(
        () -> {
          assertEquals(
              List.of(
                  DiagramTool.SELECT,
                  DiagramTool.ACTOR,
                  DiagramTool.USE_CASE,
                  DiagramTool.COMPONENT,
                  DiagramTool.PACKAGE,
                  DiagramTool.ASSOCIATION,
                  DiagramTool.INCLUDE,
                  DiagramTool.EXTEND,
                  DiagramTool.GENERALIZATION,
                  DiagramTool.DEPENDENCY),
              DiagramTool.palette(DiagramKind.USE_CASE_DIAGRAM));
          var canvas = panel.openDiagram(USE_CASE_DIAGRAM).canvas();
          var depth = undoDepth();
          // Inside the Shop subject (180,40 460×360): owned by the Shop.
          var inside = click(canvas, DiagramTool.USE_CASE, new Pt(300, 360), "Track order");
          assertEquals(SHOP, snapshot().elements().get(inside).ownerId());
          assertEquals(depth + 1, undoDepth(), "element and view in one step");
          // Outside: owned by the diagram's package.
          var outside = click(canvas, DiagramTool.USE_CASE, new Pt(700, 40), "Report");
          assertEquals(REQUIREMENTS, snapshot().elements().get(outside).ownerId());
          var actor = click(canvas, DiagramTool.ACTOR, new Pt(40, 400), "Clerk");
          assertInstanceOf(UmlActor.class, snapshot().elements().get(actor));
          assertEquals(REQUIREMENTS, snapshot().elements().get(actor).ownerId());
          var shape = canvas.scene().node(canvas.selection().getFirst()).orElseThrow();
          assertEquals(NodeContent.Shape.ACTOR, shape.content().shape());
          panel.actions().undo();
          assertFalse(snapshot().elements().containsKey(actor));
        });
  }

  @Test
  void includeExtendAndAssociationToolsChooseTheirOwners() throws Exception {
    Edt.run(
        () -> {
          var canvas = panel.openDiagram(USE_CASE_DIAGRAM).canvas();
          var actions = panel.diagramActions();
          var includeEdge = actions.connect(USE_CASE_DIAGRAM, DiagramTool.INCLUDE, U_BROWSE, U_PAY);
          var include =
              (Include) snapshot().elements().get(snapshot().edges().get(includeEdge).elementId());
          assertEquals(BROWSE, include.ownerId(), "owned by the including case");
          assertEquals(PAY, include.additionId());
          assertEquals("Includes → Pay", Labels.summary(workspace.state(), include));
          assertEquals(
              "«include»", canvas.scene().edge(includeEdge).orElseThrow().notation().label());

          var extendEdge = actions.connect(USE_CASE_DIAGRAM, DiagramTool.EXTEND, U_PAY, U_PLACE);
          var extend =
              (Extend) snapshot().elements().get(snapshot().edges().get(extendEdge).elementId());
          assertEquals(PAY, extend.ownerId(), "owned by the extension");
          assertEquals(PLACE_ORDER, extend.extendedCaseId());

          var associationEdge =
              actions.connect(USE_CASE_DIAGRAM, DiagramTool.ASSOCIATION, U_CUSTOMER, U_PAY);
          var association =
              snapshot().elements().get(snapshot().edges().get(associationEdge).elementId());
          assertEquals(REQUIREMENTS, association.ownerId());

          // An include from an actor is refused and explained; nothing changes.
          var before = workspace.state();
          assertNull(actions.connect(USE_CASE_DIAGRAM, DiagramTool.INCLUDE, U_CUSTOMER, U_PAY));
          assertSame(before, workspace.state());
          assertFalse(dialogs.errors.isEmpty());
        });
  }

  @Test
  void retargetingAnExtendClearsItsExtensionPointInOneUndoStep() throws Exception {
    Edt.run(
        () -> {
          assertTrue(panel.treePanel().select(VOUCHER_EXTEND));
          var props = panel.properties();
          var before = snapshot();
          var depth = undoDepth();
          var edgeId = Ids.of("shop:edge:u/extend");
          assertTrue(before.edges().containsKey(edgeId));

          dialogs.then(PAY);
          named(props, JButton.class, "Choose extended case").doClick();

          assertEquals("", props.problemText());
          var extend = (Extend) snapshot().elements().get(VOUCHER_EXTEND);
          assertEquals(PAY, extend.extendedCaseId());
          assertNull(extend.extensionPointId());
          assertFalse(snapshot().edges().containsKey(edgeId), "the old edge no longer fits");
          assertEquals(depth + 1, undoDepth());
          assertEquals(List.of(), workspace.state().structuralDiagnostics());
          var after = snapshot();

          panel.actions().undo();
          assertEquals(before.elements(), snapshot().elements());
          assertEquals(before.edges(), snapshot().edges());
          panel.actions().redo();
          assertEquals(after.elements(), snapshot().elements());
          assertEquals(after.edges(), snapshot().edges());
        });
  }

  @Test
  void theTreeOffersUseCaseRelationshipsAndScopesTheExtensionPointPicker() throws Exception {
    Edt.run(
        () -> {
          var useCase = snapshot().elements().get(PAY);
          assertTrue(
              ModelActions.relationshipKinds(useCase)
                  .containsAll(
                      List.of(
                          ElementKind.INCLUDE,
                          ElementKind.EXTEND,
                          ElementKind.ASSOCIATION,
                          ElementKind.GENERALIZATION)));
          assertFalse(
              ModelActions.relationshipKinds(snapshot().elements().get(CUSTOMER))
                  .contains(ElementKind.INCLUDE));
          // The tree's "Extend to…" offers use cases only.
          dialogs.then(
              (Function<List<Dialogs.Choice>, UUID>)
                  choices -> {
                    assertTrue(
                        choices.stream()
                            .allMatch(c -> snapshot().elements().get(c.id()) instanceof UmlUseCase),
                        choices.toString());
                    return BROWSE;
                  });
          assertTrue(panel.actions().createRelationship(PAY, ElementKind.EXTEND));

          // Another use case's extension point is not offered for the voucher extend.
          workspace.execute(
              new dev.architect.commands.CreateElement(
                  null, ElementKind.EXTENSION_POINT, PAY, Map.of("name", "confirm"), null));
          assertTrue(panel.treePanel().select(VOUCHER_EXTEND));
          var props = panel.properties();
          dialogs.then(
              (Function<List<Dialogs.Choice>, UUID>)
                  choices -> {
                    assertEquals(
                        List.of(PAYMENT_POINT), choices.stream().map(Dialogs.Choice::id).toList());
                    return PAYMENT_POINT;
                  });
          named(props, JButton.class, "Choose extension point").doClick();
          named(props, JButton.class, "Clear extension point").doClick();
          assertNull(((Extend) snapshot().elements().get(VOUCHER_EXTEND)).extensionPointId());
        });
  }
}
