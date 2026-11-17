package dev.architect.profile.sysml1;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.application.ProfilePreview;
import dev.architect.profiles.*;
import dev.architect.testkit.Ids;
import java.util.List;
import org.junit.jupiter.api.Test;

class Sysml1ProfileTest {
  @Test
  void theBundledPackageCompilesWithoutProblemsOnTopOfUml() {
    var loaded =
        Profiles.compile(
            Sysml1Profile.bundledPackage(), Repository.empty(), Sysml1Environments.capabilities());
    assertEquals(List.of(), loaded.problems());
    assertTrue(loaded.ok());
  }

  @Test
  void itOffersTheNineSysmlDiagrams() {
    var names = Sysml1Environments.sysml().entryDiagrams().stream().map(Object::toString).toList();
    assertEquals(
        List.of(
            "org.architect.sysml1:BlockDefinitionDiagram",
            "org.architect.sysml1:InternalBlockDiagram",
            "org.architect.sysml1:ParametricDiagram",
            "org.architect.sysml1:RequirementsDiagram",
            "org.architect.uml:PackageDiagram",
            "org.architect.uml:UseCaseDiagram",
            "org.architect.uml:ActivityDiagram",
            "org.architect.uml:SequenceDiagram",
            "org.architect.uml:StateMachineDiagram"),
        names);
  }

  @Test
  void everyPaletteToolRunsAndEveryDiagramIsDrawn() {
    var result =
        ProfilePreview.run(
            Sysml1Environments.sysml(),
            Ids.seeded(41),
            dev.architect.diagrams.profile.Layouts.of(
                dev.architect.profile.uml.UmlProfile.install(
                    dev.architect.profiles.Capabilities.none())));
    var notRun =
        result.steps().stream()
            .filter(s -> s.outcome() != ProfilePreview.Outcome.RAN)
            .map(Object::toString)
            .toList();
    assertEquals(List.of(), notRun);
    result.sceneProblems().values().forEach(p -> assertEquals(List.of(), p));
    assertEquals(9, result.diagrams().size());
    var blocking = result.findings().stream().filter(f -> f.blocking()).toList();
    assertEquals(List.of(), blocking);
  }
}
