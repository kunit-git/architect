package dev.architect.profile.uml;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.application.ProfilePreview;
import dev.architect.testkit.Ids;
import org.junit.jupiter.api.Test;

/** Every palette tool of every UML diagram type runs through the shared recipe edit. */
class UmlPreviewTest {
  @Test
  void everyPaletteToolRunsAndEveryDiagramIsDrawn() {
    var env = UmlEnvironments.uml();
    var result =
        ProfilePreview.run(
            env,
            Ids.seeded(41),
            dev.architect.diagrams.profile.Layouts.of(
                dev.architect.profile.uml.UmlProfile.install(
                    dev.architect.profiles.Capabilities.none())));
    var notRun =
        result.steps().stream()
            .filter(s -> s.outcome() != ProfilePreview.Outcome.RAN)
            .map(Object::toString)
            .toList();
    assertEquals(java.util.List.of(), notRun);
    result.sceneProblems().values().forEach(p -> assertEquals(java.util.List.of(), p));
    assertEquals(11, result.diagrams().size());
    var blocking = result.findings().stream().filter(f -> f.blocking()).toList();
    assertEquals(java.util.List.of(), blocking);
  }
}
