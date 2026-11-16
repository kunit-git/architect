package dev.architect.application;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.diagrams.profile.Layouts;
import dev.architect.profiles.Capabilities;
import dev.architect.testkit.Ids;
import dev.architect.testkit.TestProfiles;
import dev.architect.validation.SnapshotValidator;
import java.util.*;
import org.junit.jupiter.api.Test;

/**
 * A draft profile's palette builds a sample model (docs/profile-definition.md): every tool runs
 * through the same recipes as the desktop and MCP, and a tool that cannot run is reported.
 */
class ProfilePreviewTest {
  @Test
  void theDraftPreviewRunsEveryPaletteToolOfTheServicesProfile() {
    var result = ProfilePreview.run(TestProfiles.services(), Ids.seeded(3), Layouts.standard());
    assertTrue(result.complete(), result.steps() + " " + result.sceneProblems());
    assertEquals(1, result.diagrams().size());
    assertEquals(
        List.of("team", "service", "external", "topic", "dependsOn", "bus"),
        result.steps().stream().map(ProfilePreview.Step::tool).toList());
    var s = result.snapshot();
    var counts = new TreeMap<String, Integer>();
    for (var i : s.items()) counts.merge(i.stereotype().name(), 1, Integer::sum);
    assertEquals(
        Map.of(
            "Landscape",
            1,
            "Team",
            2,
            "Service",
            2,
            "ExternalService",
            2,
            "Topic",
            2,
            "DependsOn",
            1,
            "Bus",
            1),
        counts);
    assertEquals(
        List.of(), new SnapshotValidator().structural(s), "the sample has no structural problems");
    var again = ProfilePreview.run(TestProfiles.services(), Ids.seeded(3), Layouts.standard());
    assertEquals(s.itemMap(), again.snapshot().itemMap(), "deterministic for the same IDs");
  }

  @Test
  void aToolThatCannotBeBoundIsReportedNotForced() {
    var env =
        TestProfiles.services(
            files -> {
              var map = files.get("diagrams/service-map.json");
              // Without the team tool nothing can own a service.
              files.put(
                  "diagrams/service-map.json",
                  map.replace(
                      "{\n          \"id\": \"team\",\n          \"label\": \"Team\",\n          \"recipe\": \"newTeam\"\n        },\n",
                      ""));
              return files;
            },
            Capabilities.none());
    var result = ProfilePreview.run(env, Ids.seeded(3), Layouts.standard());
    assertFalse(result.complete());
    var service =
        result.steps().stream().filter(s -> s.tool().equals("service")).findFirst().orElseThrow();
    assertEquals(ProfilePreview.Outcome.SKIPPED, service.outcome());
    assertTrue(service.detail().contains("owner"), service.detail());
  }
}
