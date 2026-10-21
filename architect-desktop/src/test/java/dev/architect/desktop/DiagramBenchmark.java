package dev.architect.desktop;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.*;
import dev.architect.diagrams.*;
import dev.architect.model.*;
import java.awt.Font;
import java.awt.image.BufferedImage;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

/**
 * Opt-in diagram interaction benchmark (docs/diagram-benchmark.md) for the performance target "pan
 * and drag a 200-node representative diagram smoothly, targeting 60 frames per second". Run with:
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
  @TempDir Path temp;

  @Test
  void dragFramesAndCommits() throws Exception {
    var workspace = new Workspace(-1);
    var dialogs = new ScriptedDialogs();
    var panel =
        Edt.call(
            () -> new ArchitectPanel(workspace, UserSettings.load(temp.resolve("c")), dialogs));
    var diagramId = UUID.randomUUID();
    Edt.run(
        () -> {
          workspace.create(temp.resolve("m"), "Benchmark");
          var model = workspace.state().snapshot().modelId();
          var commands = new ArrayList<Command>();
          var pkg = UUID.randomUUID();
          commands.add(
              new CreateElement(pkg, ElementKind.PACKAGE, model, Map.of("name", "P"), null));
          commands.add(new CreateDiagram(diagramId, pkg, DiagramKind.CLASS_DIAGRAM, "Big"));
          var classes = new ArrayList<UUID>();
          var nodes = new ArrayList<UUID>();
          for (int i = 0; i < NODES; i++) {
            var c = UUID.randomUUID();
            classes.add(c);
            commands.add(
                new CreateElement(c, ElementKind.CLASS, pkg, Map.of("name", "Class" + i), null));
            for (int a = 0; a < 3; a++)
              commands.add(
                  new CreateElement(
                      null, ElementKind.ATTRIBUTE, c, Map.of("name", "attribute" + a), null));
            for (int o = 0; o < 2; o++)
              commands.add(
                  new CreateElement(
                      null, ElementKind.OPERATION, c, Map.of("name", "operation" + o), null));
            var n = UUID.randomUUID();
            nodes.add(n);
            commands.add(
                AddNode.defaultSize(n, diagramId, c, Point.of((i % 20) * 180, (i / 20) * 160)));
          }
          // Connectors join neighbouring shapes, as in a laid-out class diagram: 190 to the
          // right-hand neighbour and 110 to the shape below.
          var pairs = new ArrayList<int[]>();
          for (int i = 0; i < NODES; i++) if (i % 20 != 19) pairs.add(new int[] {i, i + 1});
          for (int i = 0; pairs.size() < NODES * 3 / 2; i++) pairs.add(new int[] {i, i + 20});
          for (var pair : pairs) {
            var r = UUID.randomUUID();
            commands.add(
                new CreateElement(
                    r,
                    ElementKind.ASSOCIATION,
                    pkg,
                    Map.of(
                        "ends[0].typeId", classes.get(pair[0]),
                        "ends[1].typeId", classes.get(pair[1])),
                    null));
            commands.add(
                new AddEdge(null, diagramId, r, nodes.get(pair[0]), nodes.get(pair[1]), List.of()));
          }
          workspace.execute("Setup", commands);
          panel.openDiagram(diagramId);
        });
    var canvas = Edt.call(() -> panel.activeCanvas().orElseThrow());
    var scene = canvas.scene();
    assertEquals(NODES, scene.nodes().size());
    var state = workspace.state();
    var font = new Font(Font.SANS_SERIF, Font.PLAIN, 12);
    var image = new BufferedImage(1280, 800, BufferedImage.TYPE_INT_RGB);
    var five = scene.nodes().stream().limit(5).map(DiagramScene.NodeShape::id).toList();
    var all = scene.nodes().stream().map(DiagramScene.NodeShape::id).toList();

    var derive = measure(() -> DiagramScene.of(state.snapshot(), state.index(), diagramId));
    var paint = measure(() -> paint(image, scene, font));
    var dragFive = measure(() -> paint(image, scene.translated(five, 13, 7), font));
    var dragAll = measure(() -> paint(image, scene.translated(all, 13, 7), font));
    var commit = measure(() -> Edt.run(() -> assertTrue(panel.diagramActions().move(five, 1, 0))));

    var report =
        String.format(
            Locale.ROOT,
            "# Diagram benchmark results%n%nJava %s, %s %s, %d CPUs. %d nodes (3 attributes, 2"
                + " operations each), %d association edges between neighbouring shapes; 1280×800 off-screen image showing the diagram's top-left area."
                + " Milliseconds as median / p95 / max over %d iterations after %d warmups.%n%n"
                + "| Measurement | ms |%n| --- | ---: |%n"
                + "| Derive scene from model state | %s |%n"
                + "| Paint scene | %s |%n"
                + "| Drag frame, 5 shapes (preview scene + paint) | %s |%n"
                + "| Drag frame, all %d shapes (preview scene + paint) | %s |%n"
                + "| Commit a drag (MoveViews + every UI refresh) | %s |%n",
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
    Edt.run(workspace::close);
  }

  private static void paint(BufferedImage image, DiagramScene scene, Font font) {
    var g = image.createGraphics();
    try {
      g.setColor(java.awt.Color.WHITE);
      g.fillRect(0, 0, image.getWidth(), image.getHeight());
      // As on the canvas: the visible area is the clip; the top-left of the diagram is shown.
      g.clipRect(0, 0, image.getWidth(), image.getHeight());
      DiagramPainter.paint(g, scene, Set.of(), font);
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
