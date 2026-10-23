package dev.architect.diagrams;

import static dev.architect.testkit.ShopModel.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.diagrams.EdgeNotation.Decoration;
import dev.architect.diagrams.NodeContent.Shape;
import dev.architect.model.*;
import dev.architect.testkit.*;
import java.util.*;
import org.junit.jupiter.api.Test;

/** Deployment diagram notation (ADR 0008 §8). */
class DeploymentNotationTest {
  final ModelSnapshot snapshot = ShopModel.snapshot();
  final ModelIndex index = ModelIndex.of(snapshot);

  @Test
  void nodesAreBoxesWithKeywordsAndArtifactsAreClassifiers() {
    var server = Notation.node(snapshot, index, snapshot.elements().get(APP_SERVER));
    assertEquals(Shape.NODE, server.shape());
    assertEquals(List.of("«device»"), server.keywords());
    assertEquals(
        List.of("«executionEnvironment»"),
        Notation.node(snapshot, index, snapshot.elements().get(JVM)).keywords());
    assertEquals(
        List.of(),
        Notation.node(snapshot, index, snapshot.elements().get(DATABASE_SERVER)).keywords());
    var jar = Notation.node(snapshot, index, snapshot.elements().get(SHOP_JAR));
    assertEquals(Shape.CLASSIFIER, jar.shape());
    assertEquals(List.of("«artifact»"), jar.keywords());

    // The default size leaves room for the box's depth; the front face holds the texts.
    var size = Notation.defaultSize(server);
    assertTrue(size.width() >= Notation.MIN_NODE_WIDTH);
    var bounds = new Rect(0, 0, size.width(), size.height());
    var layout = NodeLayout.of(bounds, server);
    assertEquals(NodeLayout.nodeFront(bounds), layout.body());
    var depth = NodeLayout.nodeDepth(bounds);
    assertTrue(depth > 0 && depth <= Notation.NODE_DEPTH);
    assertTrue(layout.texts().stream().allMatch(t -> t.x() < bounds.maxX() - depth));
    assertArrayEquals(
        new double[] {0, bounds.maxX() - depth}, NodeLayout.separatorSpan(bounds, Shape.NODE, 30));
  }

  @Test
  void deploymentsManifestationsAndPathsHaveTheirNotation() {
    var lookup = Notation.lookup(snapshot, index);
    var deploy = Notation.edge(lookup, snapshot.elements().get(SHOP_JAR_ON_JVM), false);
    assertTrue(deploy.dashed());
    assertEquals(Decoration.OPEN_ARROW, deploy.target(), "the arrow points at the target node");
    assertEquals("«deploy»", deploy.label());
    var manifest = Notation.edge(lookup, snapshot.elements().get(SHOP_JAR_MANIFESTS_SHOP), false);
    assertTrue(manifest.dashed());
    assertEquals("«manifest»", manifest.label());
    var path = Notation.edge(lookup, snapshot.elements().get(JDBC), false);
    assertFalse(path.dashed());
    assertEquals(Decoration.NONE, path.source());
    assertEquals(Decoration.NONE, path.target());
    assertEquals("JDBC", path.label());
    var unnamed =
        new CommunicationPath(
            UUID.randomUUID(), DEPLOYMENT, "", JVM, DATABASE_SERVER, "", Extensions.NONE);
    assertEquals("", Notation.edge(lookup, unnamed, false).label());
  }

  @Test
  void theDeploymentDiagramDrawsBoxFacesAndTheArtifactIconAndExportsToSvg() {
    var scene = DiagramScene.of(snapshot, index, DEPLOYMENT_DIAGRAM);
    assertEquals(5, scene.nodes().size());
    var server =
        scene.nodes().stream().filter(n -> n.elementId().equals(APP_SERVER)).findFirst().get();
    var faces = scene.glyphs(server.id());
    assertEquals(2, faces.stream().filter(Glyph.Polygon.class::isInstance).count());
    assertTrue(
        faces.stream().allMatch(g -> server.bounds().contains(Glyph.extent(g))),
        "the faces stay inside the node's bounds");
    var jar = scene.nodes().stream().filter(n -> n.elementId().equals(SHOP_JAR)).findFirst().get();
    assertTrue(scene.glyphs(jar.id()).stream().anyMatch(Glyph.Polygon.class::isInstance));
    assertEquals(
        List.of("JDBC", "«deploy»", "«manifest»"),
        scene.edges().stream().map(e -> e.notation().label()).sorted().toList());
    var svg = SvgExport.write(scene);
    assertTrue(svg.contains("<polygon"));
    assertTrue(svg.contains("«device»"));
    assertTrue(svg.contains("«deploy»"));
    assertEquals(svg, SvgExport.write(DiagramScene.of(snapshot, index, DEPLOYMENT_DIAGRAM)));
  }
}
