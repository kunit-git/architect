package dev.architect.profile.uml;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.diagrams.profile.Layouts;
import dev.architect.diagrams.profile.ProfileScene;
import dev.architect.diagrams.profile.ProfileSvg;
import dev.architect.profiles.model.Snapshot;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * Visual baselines of milestone 4d (docs/architecture.md, Notation): the SVG export of every
 * diagram of the shop sample and of {@link UmlGallery}, which together show all fourteen UML
 * diagram families, is compared with its committed baseline under {@code
 * src/test/resources/visual}. The scene the export writes is the one the desktop paints, so a
 * change to any notation, layout or shape shows up here as a reviewed diff. Run with {@code
 * -Darchitect.updateBaselines=true} to rewrite the baselines; review the diff.
 */
class UmlVisualBaselineTest {
  private static final Layouts LAYOUTS =
      dev.architect.diagrams.profile.Layouts.of(
          dev.architect.profile.uml.UmlProfile.install(dev.architect.profiles.Capabilities.none()));
  private static final Path DIR = Path.of("src", "test", "resources", "visual");

  private static Map<String, Snapshot> models() {
    var out = new TreeMap<String, Snapshot>();
    out.put("shop", UmlSamples.shop());
    out.put("gallery", UmlGallery.build());
    return out;
  }

  @Test
  void theBaselinesShowEveryUmlDiagramFamily() {
    var shown = new TreeSet<String>();
    for (var model : models().values())
      for (var d : model.diagrams().values()) shown.add(d.type().name());
    var families = new TreeSet<String>();
    // Tables and matrices are not drawn and have no visual baseline.
    for (var t : UmlEnvironments.uml().diagramTypes())
      if (t.graphical()) families.add(t.id().name());
    assertEquals(14, families.size());
    assertEquals(families, shown);
  }

  @Test
  void everyDiagramMatchesItsBaseline() throws Exception {
    boolean update = Boolean.getBoolean("architect.updateBaselines");
    var expected = new TreeSet<Path>();
    var mismatched = new ArrayList<String>();
    for (var model : models().entrySet()) {
      var dir = DIR.resolve(model.getKey());
      for (var d : model.getValue().diagrams().values()) {
        var scene = ProfileScene.of(model.getValue(), d.id(), LAYOUTS);
        assertEquals(List.of(), scene.problems(), model.getKey() + ": " + d.name());
        var file = dir.resolve(slug(d.name()) + ".svg");
        assertTrue(expected.add(file), "two diagrams named " + d.name());
        var svg = ProfileSvg.write(scene);
        if (update) {
          Files.createDirectories(dir);
          Files.writeString(file, svg, StandardCharsets.UTF_8);
        } else if (!Files.exists(file)
            || !Files.readString(file, StandardCharsets.UTF_8).equals(svg))
          mismatched.add(file.toString());
      }
    }
    assertEquals(
        List.of(),
        mismatched,
        "rerun with -Darchitect.updateBaselines=true if the change is intended, and review it");
    try (var files = Files.walk(DIR)) {
      var committed = new TreeSet<>(files.filter(p -> p.toString().endsWith(".svg")).toList());
      assertEquals(expected, committed, "every baseline belongs to a diagram");
    }
  }

  private static final Pattern VIEW_BOX = Pattern.compile("viewBox=\"([^\"]+)\"");
  private static final Pattern DRAWN = Pattern.compile("<(path|polyline|text|image) ");

  /**
   * The export draws exactly the scene the desktop paints: one SVG element per mark of the frame,
   * every shape (its own and its unclipped marks) and every line, over the export bounds that the
   * PNG export uses too.
   */
  @Test
  void theSvgExportDrawsEveryMarkOfTheSceneOverItsExportBounds() {
    for (var model : models().values())
      for (var d : model.diagrams().values()) {
        var scene = ProfileScene.of(model, d.id(), LAYOUTS);
        var svg = ProfileSvg.write(scene);
        int marks = scene.diagramFrame().map(f -> f.marks().size()).orElse(0);
        for (var n : scene.nodes()) marks += n.marks().size() + n.outside().size();
        for (var e : scene.edges()) marks += e.marks().size();
        assertEquals(marks, DRAWN.matcher(svg).results().count(), d.name());
        var box = VIEW_BOX.matcher(svg);
        assertTrue(box.find());
        var b = scene.exportBounds();
        var v = Arrays.stream(box.group(1).split(" ")).mapToDouble(Double::parseDouble).toArray();
        assertArrayEquals(new double[] {b.x(), b.y(), b.width(), b.height()}, v, 0.01, d.name());
        assertTrue(b.contains(scene.drawnExtent()), d.name() + " is exported whole");
      }
  }

  static String slug(String name) {
    return name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-|-$", "");
  }
}
