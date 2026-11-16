package dev.architect.profile.sysml2;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.generic.ProfilePreview;
import dev.architect.diagrams.profile.Layouts;
import dev.architect.testkit.Ids;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Every palette tool of every SysML view runs through the shared recipe edit. */
class Sysml2PreviewTest {
  @Test
  void everyPaletteToolRunsAndEveryViewIsDrawn() {
    var result = ProfilePreview.run(Sysml2Environments.sysml(), Ids.seeded(41), Layouts.standard());
    var notRun =
        result.steps().stream()
            .filter(s -> s.outcome() != ProfilePreview.Outcome.RAN)
            .map(Object::toString)
            .toList();
    assertEquals(List.of(), notRun);
    result.sceneProblems().values().forEach(p -> assertEquals(List.of(), p));
    // The seven SysML views and KerML's text view (ADR 0018).
    assertEquals(8, result.diagrams().size());
    var blocking = result.findings().stream().filter(f -> f.blocking()).toList();
    assertEquals(List.of(), blocking);
  }
}
