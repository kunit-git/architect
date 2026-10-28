package dev.architect.desktop;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.diagrams.Pt;
import dev.architect.diagrams.profile.ProfileScene;
import dev.architect.model.Bounds;
import dev.architect.model.OrderKey;
import dev.architect.model.generic.*;
import dev.architect.profile.uml.UmlModels;
import dev.architect.profile.uml.UmlSamples;
import dev.architect.profiles.model.Snapshot;
import java.awt.Font;
import java.awt.image.BufferedImage;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

/**
 * Opt-in diagram interaction benchmark (docs/diagram-benchmark.md) for the performance target "pan
 * and drag a 200-node representative diagram smoothly, targeting 60 frames per second", ported to
 * the profile canvas and a UML class diagram. Run with:
 *
 * <pre>
 * ./mvnw -pl architect-desktop -am test -Djacoco.skip=true -Dtest=DiagramBenchmark \
 *   -Dsurefire.failIfNoSpecifiedTests=false -Darchitect.benchmark=true
 * </pre>
 *
 * Writes {@code architect-desktop/target/diagram-benchmark.md}. Painting goes to an off-screen
 * 1280×800 image, so the numbers exclude the display pipeline.
 */
@EnabledIfSystemProperty(named = "architect.benchmark", matches = "true")
class DiagramBenchmark {
  static final int NODES = 200;
  static final int WARMUPS = 20;
  static final int ITERATIONS = 100;
  static final String NS = "org.architect.uml";
  @TempDir Path temp;

  /** 200 classes (3 attributes, 2 operations each) and associations between neighbours. */
  static Snapshot model(UUID diagramId) {
    var ids = dev.architect.testkit.Ids.seeded(7);
    var modelId = ids.get();
    var pkg = ids.get();
    var b = UmlModels.create(modelId, "Benchmark").add(pkg, modelId, "Package", "name", "P");
    b.put(new Diagram(diagramId, pkg, DiagramTypeId.parse(NS + ":ClassDiagram"), "Big", null));
    var classes = new ArrayList<UUID>();
    var nodes = new ArrayList<UUID>();
    var key = OrderKey.between(null, null);
    for (int i = 0; i < NODES; i++) {
      var c = ids.get();
      classes.add(c);
      b.add(c, pkg, "Class", "name", "Class" + i);
      var order = key;
      for (int a = 0; a < 3; a++) {
        b.add(ids.get(), c, "Property", order, "name", "attribute" + a);
        order = OrderKey.between(order, null);
      }
      for (int o = 0; o < 2; o++) {
        b.add(ids.get(), c, "Operation", order, "name", "operation" + o);
        order = OrderKey.between(order, null);
      }
      var n = ids.get();
      nodes.add(n);
      b.put(
          new NodeView(
              n,
              diagramId,
              c,
              NS + ":Class.box",
              null,
              Bounds.of((i % 20) * 180, (i / 20) * 160, 160, 130),
              null,
              null));
    }
    // Connectors join neighbouring shapes, as in a laid-out class diagram: 190 to the right-hand
    // neighbour and 110 to the shape below.
    var pairs = new ArrayList<int[]>();
    for (int i = 0; i < NODES; i++) if (i % 20 != 19) pairs.add(new int[] {i, i + 1});
    for (int i = 0; pairs.size() < NODES * 3 / 2; i++) pairs.add(new int[] {i, i + 20});
    for (var pair : pairs) {
      var association = ids.get();
      var end0 = ids.get();
      var end1 = ids.get();
      b.association(
          association,
          classes.get(pair[0]),
          null,
          UmlModels.end(end0),
          UmlModels.end(end1).type(classes.get(pair[1])));
      b.put(
          new EdgeView(
              ids.get(),
              diagramId,
              association,
              NS + ":Association.line",
              List.of(
                  new EdgeView.End(nodes.get(pair[0]), "end", end0),
                  new EdgeView.End(nodes.get(pair[1]), "end", end1)),
              List.of(),
              null,
              null,
              null));
    }
    return b.build();
  }

  @Test
  void dragFramesAndCommits() throws Exception {
    var diagramId = UUID.fromString("00000000-0000-4000-8000-0000000000d1");
    var dir = UmlSamples.write(temp.resolve("m"), model(diagramId));
    var panel = Edt.call(() -> UmlWindows.panel(new ScriptedDialogs()));
    var canvas =
        Edt.call(
            () -> {
              assertTrue(panel.open(dir));
              return panel.openDiagram(diagramId);
            });
    var scene = canvas.scene();
    assertEquals(NODES, scene.nodes().size());
    var layouts = panel.workspace().runtime().layouts();
    var font = new Font(Font.SANS_SERIF, Font.PLAIN, 12);
    var image = new BufferedImage(1280, 800, BufferedImage.TYPE_INT_RGB);
    var five = scene.nodes().stream().limit(5).map(ProfileScene.NodeShape::id).toList();
    var all = scene.nodes().stream().map(ProfileScene.NodeShape::id).toList();

    var derive =
        measure(() -> ProfileScene.of(panel.workspace().state().snapshot(), diagramId, layouts));
    var paint = measure(() -> paint(image, scene, font));
    var dragFive = measure(() -> paint(image, scene.moved(five, 13, 7), font));
    var dragAll = measure(() -> paint(image, scene.moved(all, 13, 7), font));
    var history = panel.workspace().session().editor().history().size();
    var round = new int[] {0};
    var commit =
        measure(
            () ->
                Edt.run(
                    () -> {
                      // Whole grid steps, alternately right and back, so every drag moves.
                      var dx = round[0]++ % 2 == 0 ? 40 : -40;
                      canvas.select(five);
                      // Near the corner, clear of the edges and end labels at the sides.
                      var bounds = canvas.scene().node(five.getFirst()).orElseThrow().bounds();
                      var grip = new Pt(bounds.x() + 15, bounds.y() + 15);
                      canvas.press(grip, false);
                      canvas.drag(grip.plus(dx, 0));
                      canvas.release(grip.plus(dx, 0));
                    }));
    assertEquals(
        history + WARMUPS + ITERATIONS,
        panel.workspace().session().editor().history().size(),
        "every drag commits one undoable edit");
    var report =
        String.format(
            Locale.ROOT,
            "# Diagram benchmark results%n%nJava %s, %s %s, %d CPUs. UML class diagram: %d nodes"
                + " (3 attributes, 2 operations each), %d association edges between neighbouring"
                + " shapes; 1280×800 off-screen image showing the diagram's top-left area."
                + " Milliseconds as median / p95 / max over %d iterations after %d warmups.%n%n"
                + "| Measurement | ms |%n| --- | ---: |%n"
                + "| Derive scene from model state | %s |%n"
                + "| Paint scene | %s |%n"
                + "| Drag frame, 5 shapes (preview scene + paint) | %s |%n"
                + "| Drag frame, all %d shapes (preview scene + paint) | %s |%n"
                + "| Commit a drag of 5 shapes (PlaceNode + every UI refresh) | %s |%n",
            System.getProperty("java.version"),
            System.getProperty("os.name"),
            System.getProperty("os.arch"),
            Runtime.getRuntime().availableProcessors(),
            NODES,
            scene.edges().size(),
            ITERATIONS,
            WARMUPS,
            derive,
            paint,
            dragFive,
            NODES,
            dragAll,
            commit);
    Files.createDirectories(Path.of("target"));
    Files.writeString(Path.of("target", "diagram-benchmark.md"), report);
    System.out.println(report);
    Edt.run(() -> panel.workspace().close());
  }

  private static void paint(BufferedImage image, ProfileScene scene, Font font) {
    var g = image.createGraphics();
    try {
      g.setColor(java.awt.Color.WHITE);
      g.fillRect(0, 0, image.getWidth(), image.getHeight());
      // As on the canvas: the visible area is the clip; the top-left of the diagram is shown.
      g.clipRect(0, 0, image.getWidth(), image.getHeight());
      ProfileModelPainter.paint(g, scene, Set.of(), font);
    } finally {
      g.dispose();
    }
  }

  interface Step {
    void run() throws Exception;
  }

  private static String measure(Step step) throws Exception {
    for (int i = 0; i < WARMUPS; i++) step.run();
    var times = new double[ITERATIONS];
    for (int i = 0; i < ITERATIONS; i++) {
      long start = System.nanoTime();
      step.run();
      times[i] = (System.nanoTime() - start) / 1e6;
    }
    Arrays.sort(times);
    return String.format(
        Locale.ROOT,
        "%.1f / %.1f / %.1f",
        times[ITERATIONS / 2],
        times[(int) Math.ceil(ITERATIONS * 0.95) - 1],
        times[ITERATIONS - 1]);
  }
}
