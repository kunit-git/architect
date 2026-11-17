package dev.architect.profile.sysml1;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.diagrams.profile.ProfileScene;
import dev.architect.diagrams.profile.ProfileSvg;
import dev.architect.profiles.Finding;
import dev.architect.validation.SnapshotValidator;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;

/**
 * The vehicle model, drawn with the palette tools, is valid, shows every SysML diagram, and each
 * diagram's SVG export equals its committed baseline under {@code src/test/resources/visual}, so a
 * change to any notation shows up as a reviewed diff. Run with {@code
 * -Darchitect.updateBaselines=true} to rewrite the baselines; review the diff.
 */
class Sysml1VehicleTest {
  private static final Path DIR = Path.of("src", "test", "resources", "visual", "vehicle");

  @Test
  void theVehicleModelHasNoFindingsAndShowsEveryView() {
    var snapshot = Sysml1Vehicle.build().snapshot();
    assertEquals(
        List.of(), new SnapshotValidator().all(snapshot).stream().map(Finding::toString).toList());
    var shown = new TreeSet<String>();
    for (var d : snapshot.diagrams().values()) shown.add(d.type().toString());
    var offered = new TreeSet<String>();
    for (var t : Sysml1Environments.sysml().entryDiagrams()) offered.add(t.toString());
    assertEquals(offered, shown);
  }

  @Test
  void everyDiagramMatchesItsBaseline() throws Exception {
    boolean update = Boolean.getBoolean("architect.updateBaselines");
    var snapshot = Sysml1Vehicle.build().snapshot();
    var expected = new TreeSet<Path>();
    var mismatched = new ArrayList<String>();
    for (var d : snapshot.diagrams().values()) {
      var scene =
          ProfileScene.of(
              snapshot,
              d.id(),
              dev.architect.diagrams.profile.Layouts.of(
                  dev.architect.profile.uml.UmlProfile.install(
                      dev.architect.profiles.Capabilities.none())));
      assertEquals(List.of(), scene.problems(), d.name());
      var file = DIR.resolve(d.name().toLowerCase(Locale.ROOT).replace(' ', '-') + ".svg");
      assertTrue(expected.add(file), "two diagrams named " + d.name());
      var svg = ProfileSvg.write(scene);
      if (update) {
        Files.createDirectories(DIR);
        Files.writeString(file, svg, StandardCharsets.UTF_8);
      } else if (!Files.exists(file) || !Files.readString(file, StandardCharsets.UTF_8).equals(svg))
        mismatched.add(file.toString());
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
}
