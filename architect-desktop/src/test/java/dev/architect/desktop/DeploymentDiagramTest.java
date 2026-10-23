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
import javax.swing.JTextField;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/** Deployment diagrams in the desktop editor: palette, nesting, deploying by drawing, relations. */
class DeploymentDiagramTest {
  static final UUID D_JVM = Ids.of("shop:node:d/JVM");
  static final UUID D_DATABASE = Ids.of("shop:node:d/DatabaseServer");
  static final UUID D_JAR = Ids.of("shop:node:d/shop.jar");
  static final UUID D_SHOP = Ids.of("shop:node:d/Shop");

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
  void nodesDrawnInsideANodeNestAndArtifactsDrawnThereAreDeployed() throws Exception {
    Edt.run(
        () -> {
          assertEquals(
              List.of(
                  DiagramTool.SELECT,
                  DiagramTool.NODE,
                  DiagramTool.DEVICE,
                  DiagramTool.EXECUTION_ENVIRONMENT,
                  DiagramTool.ARTIFACT,
                  DiagramTool.COMPONENT,
                  DiagramTool.COMMUNICATION_PATH,
                  DiagramTool.DEPLOYMENT,
                  DiagramTool.MANIFESTATION,
                  DiagramTool.DEPENDENCY,
                  DiagramTool.GENERALIZATION),
              DiagramTool.palette(DiagramKind.DEPLOYMENT_DIAGRAM));
          assertEquals("Deployment diagram", Labels.kind(DiagramKind.DEPLOYMENT_DIAGRAM));
          var canvas = panel.openDiagram(DEPLOYMENT_DIAGRAM).canvas();
          // Inside the JVM (60,110 240×100), the topmost node there: nested in the JVM.
          var docker = click(canvas, DiagramTool.EXECUTION_ENVIRONMENT, new Pt(100, 180), "Docker");
          assertEquals(JVM, snapshot().elements().get(docker).ownerId());
          // Inside the app server (40,40 300×190) but outside the JVM.
          var card = click(canvas, DiagramTool.DEVICE, new Pt(320, 70), "Network card");
          assertEquals(APP_SERVER, snapshot().elements().get(card).ownerId());
          // Outside every node: owned by the diagram's owner.
          var cache = click(canvas, DiagramTool.NODE, new Pt(700, 400), "Cache");
          assertEquals(DEPLOYMENT, snapshot().elements().get(cache).ownerId());

          // An artifact drawn inside a node belongs to the package and is deployed to the node,
          // in one undo step.
          var depth = undoDepth();
          var config = click(canvas, DiagramTool.ARTIFACT, new Pt(560, 100), "db.conf");
          assertEquals(depth + 1, undoDepth(), "artifact, deployment and view in one step");
          assertEquals(DEPLOYMENT, snapshot().elements().get(config).ownerId());
          var deployment =
              snapshot().elements().values().stream()
                  .filter(e -> e instanceof Deployment d && d.deployedArtifactId().equals(config))
                  .findFirst()
                  .orElseThrow();
          assertEquals(DATABASE_SERVER, deployment.ownerId());
          assertEquals("Deploys ← db.conf", Labels.summary(workspace.state(), deployment));
          // Elsewhere an artifact is not deployed.
          var loose = click(canvas, DiagramTool.ARTIFACT, new Pt(700, 500), "notes.txt");
          assertTrue(
              snapshot().elements().values().stream()
                  .noneMatch(
                      e -> e instanceof Deployment d && d.deployedArtifactId().equals(loose)));
          assertEquals(List.of(), workspace.state().structuralDiagnostics());
        });
  }

  @Test
  void relationshipToolsFollowTheirOwnershipRules() throws Exception {
    Edt.run(
        () -> {
          var canvas = panel.openDiagram(DEPLOYMENT_DIAGRAM).canvas();
          var actions = panel.diagramActions();
          var deployEdge =
              actions.connect(DEPLOYMENT_DIAGRAM, DiagramTool.DEPLOYMENT, D_JAR, D_DATABASE);
          var deployment =
              (Deployment)
                  snapshot().elements().get(snapshot().edges().get(deployEdge).elementId());
          assertEquals(DATABASE_SERVER, deployment.ownerId(), "owned by the deployment target");
          assertEquals(SHOP_JAR, deployment.deployedArtifactId());
          assertEquals(
              "«deploy»", canvas.scene().edge(deployEdge).orElseThrow().notation().label());

          var pathEdge =
              actions.connect(
                  DEPLOYMENT_DIAGRAM, DiagramTool.COMMUNICATION_PATH, D_JVM, D_DATABASE);
          var path =
              (CommunicationPath)
                  snapshot().elements().get(snapshot().edges().get(pathEdge).elementId());
          assertEquals(DEPLOYMENT, path.ownerId(), "owned by the nearest package");
          assertEquals(
              "Communication path (JVM — Database server)",
              Labels.summary(workspace.state(), path));

          // Deploying a component is refused and explained; nothing changes.
          var before = workspace.state();
          assertNull(
              actions.connect(DEPLOYMENT_DIAGRAM, DiagramTool.DEPLOYMENT, D_SHOP, D_DATABASE));
          assertSame(before, workspace.state());
          assertFalse(dialogs.errors.isEmpty());
        });
  }

  @Test
  void theTreeOffersDeploymentRelationshipsAndTheArtifactFileName() throws Exception {
    Edt.run(
        () -> {
          assertTrue(
              ModelActions.relationshipKinds(snapshot().elements().get(SHOP_JAR))
                  .containsAll(List.of(ElementKind.DEPLOYMENT, ElementKind.MANIFESTATION)));
          assertTrue(
              ModelActions.relationshipKinds(snapshot().elements().get(JVM))
                  .contains(ElementKind.COMMUNICATION_PATH));
          assertFalse(
              ModelActions.relationshipKinds(snapshot().elements().get(JVM))
                  .contains(ElementKind.DEPLOYMENT));
          // The tree's "Deployment to…" offers deployment targets only.
          dialogs.then(
              (Function<List<Dialogs.Choice>, UUID>)
                  choices -> {
                    assertTrue(
                        choices.stream()
                            .allMatch(
                                c ->
                                    UmlRules.DEPLOYMENT_TARGETS.contains(
                                        snapshot().elements().get(c.id()).kind())),
                        choices.toString());
                    return DATABASE_SERVER;
                  });
          assertTrue(panel.actions().createRelationship(SHOP_JAR, ElementKind.DEPLOYMENT));
          assertTrue(
              snapshot().elements().values().stream()
                  .anyMatch(
                      e ->
                          e instanceof Deployment d
                              && d.ownerId().equals(DATABASE_SERVER)
                              && d.deployedArtifactId().equals(SHOP_JAR)));

          assertTrue(panel.treePanel().select(SHOP_JAR));
          var props = panel.properties();
          var fileName = named(props, JTextField.class, "File name");
          assertEquals("shop-1.0.jar", fileName.getText());
          var depth = undoDepth();
          fileName.setText("shop-1.1.jar");
          fileName.postActionEvent();
          assertEquals(
              "shop-1.1.jar", ((UmlArtifact) snapshot().elements().get(SHOP_JAR)).fileName());
          assertEquals(depth + 1, undoDepth());
        });
  }
}
