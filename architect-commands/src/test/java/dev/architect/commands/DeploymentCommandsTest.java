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

/** Nodes, artifacts, deployments, manifestations and communication paths (ADR 0008 §8). */
class DeploymentCommandsTest {
  @TempDir Path temp;
  ModelEditor editor;

  @BeforeEach
  void setUp() {
    editor = new ModelEditor(ShopModel.snapshot(), Ids.seeded(17), 100);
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
  void nodesNestAndArtifactsBelongToPackages() {
    var rack = create(ElementKind.NODE, DEPLOYMENT, Map.of("name", "Rack"));
    var server = create(ElementKind.DEVICE, rack, Map.of("name", "Server"));
    var container = create(ElementKind.EXECUTION_ENVIRONMENT, server, Map.of("name", "Container"));
    var nested = create(ElementKind.NODE, container, Map.of("name", "Sidecar"));
    assertEquals(
        new UmlNode(nested, container, "Sidecar", Visibility.PUBLIC, false, "", Extensions.NONE),
        snapshot().elements().get(nested));
    var artifact = create(ElementKind.ARTIFACT, DEPLOYMENT, Map.of("name", "app.war"));
    assertEquals(
        new UmlArtifact(
            artifact, DEPLOYMENT, "app.war", Visibility.PUBLIC, "", "", Extensions.NONE),
        snapshot().elements().get(artifact));

    // Artifacts are packaged, not nested in nodes (deploying them is a relationship); nodes are
    // not owned by classes or components.
    assertEquals(
        "INVALID_OWNER_KIND",
        rejection(creation(ElementKind.ARTIFACT, server, Map.of("name", "x.jar"))));
    assertEquals(
        "INVALID_OWNER_KIND", rejection(creation(ElementKind.NODE, SHOP, Map.of("name", "N"))));
    // A file name is a name or empty: no line breaks.
    assertEquals("INVALID_VALUE", rejection(new SetProperty(artifact, "fileName", "app\nwar")));
    editor.execute(new SetProperty(SHOP_JAR, "fileName", "shop-2.0.jar"));
    assertEquals("shop-2.0.jar", ((UmlArtifact) snapshot().elements().get(SHOP_JAR)).fileName());
    assertEquals(List.of(), editor.state().structuralDiagnostics());
  }

  @Test
  void relationshipsConnectArtifactsNodesAndTheElementsTheyManifest() {
    var deployment =
        create(ElementKind.DEPLOYMENT, SHOP_JAR, Map.of("locationId", DATABASE_SERVER));
    assertEquals(
        new Deployment(deployment, SHOP_JAR, DATABASE_SERVER, "", Extensions.NONE),
        snapshot().elements().get(deployment));
    var manifestation =
        create(ElementKind.MANIFESTATION, SHOP_JAR, Map.of("utilizedElementId", ORDER));
    assertEquals(
        new Manifestation(manifestation, SHOP_JAR, ORDER, "", Extensions.NONE),
        snapshot().elements().get(manifestation));
    var path = create(ElementKind.COMMUNICATION_PATH, JVM, Map.of("targetId", DATABASE_SERVER));
    assertEquals("Communication path", snapshot().elements().get(path).label());
    assertEquals(JVM, snapshot().elements().get(path).ownerId());

    // Only artifacts are deployed, which own the deployment (its source), only to deployment
    // targets.
    assertEquals(
        "INVALID_REFERENCE_KIND",
        rejection(creation(ElementKind.DEPLOYMENT, SHOP_JAR, Map.of("locationId", SHOP))));
    assertEquals(
        "INVALID_OWNER_KIND",
        rejection(creation(ElementKind.DEPLOYMENT, JVM, Map.of("locationId", DATABASE_SERVER))));
    assertEquals(
        "INVALID_REFERENCE_KIND",
        rejection(
            creation(ElementKind.MANIFESTATION, SHOP_JAR, Map.of("utilizedElementId", CUSTOMER))));
    assertEquals(
        "INVALID_OWNER_KIND",
        rejection(creation(ElementKind.MANIFESTATION, SHOP, Map.of("utilizedElementId", ORDER))));
    assertEquals(
        "INVALID_REFERENCE_KIND",
        rejection(creation(ElementKind.COMMUNICATION_PATH, JVM, Map.of("targetId", SHOP_JAR))));
    assertEquals(
        "INVALID_OWNER_KIND",
        rejection(
            creation(
                ElementKind.COMMUNICATION_PATH, DEPLOYMENT, Map.of("targetId", DATABASE_SERVER))));
    assertEquals(
        "MISSING_PROPERTY", rejection(creation(ElementKind.DEPLOYMENT, SHOP_JAR, Map.of())));
    // Deployments and manifestations have no name; communication paths may.
    assertEquals(
        "UNKNOWN_PROPERTY",
        rejection(
            creation(ElementKind.DEPLOYMENT, SHOP_JAR, Map.of("locationId", JVM, "name", "x"))));
    assertEquals(List.of(), editor.state().structuralDiagnostics());
  }

  @Test
  void changingTheSourceMovesTheDeploymentAndChangingTheTargetRetargetsIt() {
    var artifact = create(ElementKind.ARTIFACT, DEPLOYMENT, Map.of("name", "schema.sql"));
    editor.execute(new ChangeEnd(SHOP_JAR_ON_JVM, ChangeEnd.End.TARGET, DATABASE_SERVER));
    assertEquals(
        DATABASE_SERVER, ((Deployment) snapshot().elements().get(SHOP_JAR_ON_JVM)).locationId());
    assertTrue(
        snapshot().edges().values().stream().noneMatch(e -> e.elementId().equals(SHOP_JAR_ON_JVM)),
        "the edge to the JVM no longer shows the deployment");
    editor.execute(new ChangeEnd(SHOP_JAR_ON_JVM, ChangeEnd.End.SOURCE, artifact));
    assertEquals(artifact, snapshot().elements().get(SHOP_JAR_ON_JVM).ownerId());
    assertEquals(
        "INVALID_REFERENCE_KIND",
        rejection(new ChangeEnd(SHOP_JAR_ON_JVM, ChangeEnd.End.TARGET, SHOP_JAR)));
    assertEquals(
        "INVALID_OWNER_KIND", rejection(new ChangeEnd(SHOP_JAR_ON_JVM, ChangeEnd.End.SOURCE, JVM)));

    // Manifestations and paths move with their source too (ADR 0009).
    editor.execute(new ChangeEnd(SHOP_JAR_MANIFESTS_SHOP, ChangeEnd.End.SOURCE, artifact));
    assertEquals(artifact, snapshot().elements().get(SHOP_JAR_MANIFESTS_SHOP).ownerId());
    editor.execute(new ChangeEnd(JDBC, ChangeEnd.End.SOURCE, JVM));
    assertEquals(JVM, snapshot().elements().get(JDBC).ownerId());
    assertEquals(List.of(), editor.state().structuralDiagnostics());
  }

  @Test
  void deletingANodeDeletesNestedNodesTheirDeploymentsAndPaths() {
    var impact = editor.previewDelete(List.of(APP_SERVER));
    assertTrue(impact.elements().containsAll(Set.of(JVM, SHOP_JAR_ON_JVM, JDBC)));
    assertFalse(impact.elements().contains(SHOP_JAR), "the deployed artifact survives");
    assertFalse(impact.elements().contains(DATABASE_SERVER));
    editor.execute(Delete.of(APP_SERVER));
    assertTrue(snapshot().elements().containsKey(SHOP_JAR_MANIFESTS_SHOP));
    assertEquals(List.of(), editor.state().structuralDiagnostics());
    editor.undo();

    // Deleting the artifact deletes its deployments and the manifestations it owns; deleting a
    // manifested element deletes its manifestations.
    editor.execute(Delete.of(SHOP_JAR));
    assertFalse(snapshot().elements().containsKey(SHOP_JAR_ON_JVM));
    assertFalse(snapshot().elements().containsKey(SHOP_JAR_MANIFESTS_SHOP));
    assertTrue(snapshot().elements().containsKey(JVM));
    editor.undo();
    editor.execute(Delete.of(SHOP));
    assertFalse(snapshot().elements().containsKey(SHOP_JAR_MANIFESTS_SHOP));
    assertTrue(snapshot().elements().containsKey(SHOP_JAR_ON_JVM));
    assertEquals(List.of(), editor.state().structuralDiagnostics());
  }

  @Test
  void duplicatingADeviceCopiesNestedNodesAndOutgoingPathsButNotDeploymentsToIt() {
    var copyId = UUID.randomUUID();
    editor.execute(new Duplicate(APP_SERVER, DEPLOYMENT, copyId));
    var copiedJvm =
        snapshot().elements().values().stream()
            .filter(e -> e instanceof UmlExecutionEnvironment && e.ownerId().equals(copyId))
            .findFirst()
            .orElseThrow();
    assertTrue(
        snapshot().elements().values().stream()
            .noneMatch(e -> e instanceof Deployment d && d.locationId().equals(copiedJvm.id())),
        "a deployment is owned by its artifact, outside the copy");
    var copiedPaths =
        snapshot().elements().values().stream()
            .filter(e -> e instanceof CommunicationPath && e.ownerId().equals(copyId))
            .map(CommunicationPath.class::cast)
            .toList();
    assertEquals(1, copiedPaths.size());
    assertEquals(
        DATABASE_SERVER, copiedPaths.getFirst().targetId(), "the target is outside the copy");
    assertEquals(List.of(), editor.state().structuralDiagnostics());
  }

  @Test
  void aDeploymentSavesAsOneFileAndReloadsUnchanged() throws Exception {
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
                      ElementKind.DEPLOYMENT,
                      SHOP_JAR,
                      Map.of("locationId", DATABASE_SERVER),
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
        new Deployment(created, SHOP_JAR, DATABASE_SERVER, "", Extensions.NONE),
        reloaded.snapshot().elements().get(created));
  }
}
