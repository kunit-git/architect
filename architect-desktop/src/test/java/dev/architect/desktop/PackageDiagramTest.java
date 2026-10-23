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
import javax.swing.JComboBox;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/** Package diagrams in the desktop editor: palette, nesting, import, access and merge. */
class PackageDiagramTest {
  static final UUID P_COMPONENTS = Ids.of("shop:node:p/Components");
  static final UUID P_INTERFACES = Ids.of("shop:node:p/Interfaces");
  static final UUID P_DOMAIN = Ids.of("shop:node:p/Domain");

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
  void thePaletteCreatesElementsInsideThePackageShapeTheyAreDrawnIn() throws Exception {
    Edt.run(
        () -> {
          assertEquals(
              List.of(
                  DiagramTool.SELECT,
                  DiagramTool.PACKAGE,
                  DiagramTool.CLASS,
                  DiagramTool.INTERFACE,
                  DiagramTool.COMPONENT,
                  DiagramTool.PACKAGE_IMPORT,
                  DiagramTool.PACKAGE_ACCESS,
                  DiagramTool.PACKAGE_MERGE,
                  DiagramTool.DEPENDENCY),
              DiagramTool.palette(DiagramKind.PACKAGE_DIAGRAM));
          assertEquals("Package diagram", Labels.kind(DiagramKind.PACKAGE_DIAGRAM));
          var canvas = panel.openDiagram(PACKAGE_DIAGRAM).canvas();
          var depth = undoDepth();
          // Inside the Domain package (360,240 180×90): owned by Domain.
          var inside = click(canvas, DiagramTool.PACKAGE, new Pt(400, 300), "Pricing");
          assertEquals(DOMAIN, snapshot().elements().get(inside).ownerId());
          assertEquals(depth + 1, undoDepth(), "element and view in one step");
          var nestedClass = click(canvas, DiagramTool.CLASS, new Pt(80, 100), "Cart");
          assertEquals(COMPONENTS, snapshot().elements().get(nestedClass).ownerId());
          // Outside every package: owned by the diagram's owner, the model.
          var outside = click(canvas, DiagramTool.PACKAGE, new Pt(700, 400), "Reporting");
          assertEquals(MODEL, snapshot().elements().get(outside).ownerId());
          assertEquals(List.of(), workspace.state().structuralDiagnostics());
        });
  }

  @Test
  void importAccessAndMergeToolsAreOwnedByTheirSourcePackage() throws Exception {
    Edt.run(
        () -> {
          var canvas = panel.openDiagram(PACKAGE_DIAGRAM).canvas();
          var actions = panel.diagramActions();
          var accessEdge =
              actions.connect(PACKAGE_DIAGRAM, DiagramTool.PACKAGE_ACCESS, P_DOMAIN, P_INTERFACES);
          var access =
              (PackageImport)
                  snapshot().elements().get(snapshot().edges().get(accessEdge).elementId());
          assertEquals(DOMAIN, access.ownerId(), "owned by the importing package");
          assertEquals(INTERFACES, access.importedPackageId());
          assertEquals(Visibility.PRIVATE, access.visibility());
          assertEquals("Accesses → Interfaces", Labels.summary(workspace.state(), access));
          assertEquals(
              "«access»", canvas.scene().edge(accessEdge).orElseThrow().notation().label());

          var mergeEdge =
              actions.connect(
                  PACKAGE_DIAGRAM, DiagramTool.PACKAGE_MERGE, P_INTERFACES, P_COMPONENTS);
          var merge =
              (PackageMerge)
                  snapshot().elements().get(snapshot().edges().get(mergeEdge).elementId());
          assertEquals(INTERFACES, merge.ownerId(), "owned by the receiving package");
          assertEquals(COMPONENTS, merge.mergedPackageId());
          assertEquals("Merges → Components", Labels.summary(workspace.state(), merge));
          assertEquals("«merge»", canvas.scene().edge(mergeEdge).orElseThrow().notation().label());

          // An import from a class is refused and explained; nothing changes.
          click(canvas, DiagramTool.CLASS, new Pt(700, 400), "Cart");
          var classNode = canvas.selection().getFirst();
          var before = workspace.state();
          assertNull(
              actions.connect(PACKAGE_DIAGRAM, DiagramTool.PACKAGE_IMPORT, classNode, P_DOMAIN));
          assertSame(before, workspace.state());
          assertFalse(dialogs.errors.isEmpty());
        });
  }

  @Test
  void theTreeOffersPackageRelationshipsAndPublicOrPrivateVisibility() throws Exception {
    Edt.run(
        () -> {
          assertTrue(
              ModelActions.relationshipKinds(snapshot().elements().get(DOMAIN))
                  .containsAll(List.of(ElementKind.PACKAGE_IMPORT, ElementKind.PACKAGE_MERGE)));
          assertTrue(
              ModelActions.relationshipKinds(snapshot().elements().get(MODEL))
                  .contains(ElementKind.PACKAGE_IMPORT));
          assertFalse(
              ModelActions.relationshipKinds(snapshot().elements().get(ORDER))
                  .contains(ElementKind.PACKAGE_IMPORT));
          // The tree's "Package import to…" offers packages only.
          dialogs.then(
              (Function<List<Dialogs.Choice>, UUID>)
                  choices -> {
                    assertTrue(
                        choices.stream()
                            .allMatch(c -> snapshot().elements().get(c.id()) instanceof UmlPackage),
                        choices.toString());
                    return REQUIREMENTS;
                  });
          assertTrue(panel.actions().createRelationship(DOMAIN, ElementKind.PACKAGE_IMPORT));

          assertTrue(panel.treePanel().select(COMPONENTS_IMPORT_INTERFACES));
          var props = panel.properties();
          @SuppressWarnings("unchecked")
          JComboBox<Enum<?>> visibility = named(props, JComboBox.class, "Visibility");
          assertEquals(2, visibility.getItemCount(), "public or private only");
          var depth = undoDepth();
          visibility.setSelectedItem(Visibility.PRIVATE);
          assertEquals(
              Visibility.PRIVATE,
              ((PackageImport) snapshot().elements().get(COMPONENTS_IMPORT_INTERFACES))
                  .visibility());
          assertEquals(depth + 1, undoDepth());
        });
  }
}
