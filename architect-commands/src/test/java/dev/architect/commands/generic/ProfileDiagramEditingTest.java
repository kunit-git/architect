package dev.architect.commands.generic;

import static dev.architect.testkit.ServicesModel.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.CommandException;
import dev.architect.diagrams.profile.Layouts;
import dev.architect.model.Bounds;
import dev.architect.model.Point;
import dev.architect.profiles.*;
import dev.architect.profiles.model.*;
import dev.architect.testkit.Ids;
import dev.architect.testkit.ServicesModel;
import dev.architect.testkit.TestProfiles;
import dev.architect.validation.SnapshotValidator;
import java.util.*;
import org.junit.jupiter.api.Test;

/**
 * Diagram editing of a file-defined profile as the desktop and MCP do it (docs/architecture.md
 * milestone 3): drops follow the diagram type's nesting rules, a nesting that owns its child moves
 * the item in the same transaction, palette tools place their shapes inside the shape they were
 * used on, and a draft profile's palette builds a sample model.
 */
class ProfileDiagramEditingTest {
  final Editor editor = new Editor(ServicesModel.build(), Ids.seeded(11), 100, Map.of());

  Snapshot snapshot() {
    return editor.state().snapshot();
  }

  @Test
  void droppingAServiceIntoAnotherTeamMovesItThereAsTheNestingDeclares() {
    var platform =
        editor
            .execute(new AddNode(null, MAP, PLATFORM, null, null, Bounds.of(500, 300, 360, 240)))
            .created()
            .getFirst();
    editor.execute(new PlaceNode(LEDGER_NODE, platform, Bounds.of(20, 40, 160, 90)));
    assertEquals(PLATFORM, snapshot().item(LEDGER).orElseThrow().ownerId());
    assertEquals(platform, snapshot().nodes().get(LEDGER_NODE).parentId());
    assertEquals(1, editor.history().size() - 1, "one undoable step after adding the frame");

    editor.undo();
    assertEquals(PAYMENTS, snapshot().item(LEDGER).orElseThrow().ownerId());
    assertEquals(PAYMENTS_NODE, snapshot().nodes().get(LEDGER_NODE).parentId());
  }

  @Test
  void droppingOutOfAFrameIsPresentationOnly() {
    editor.execute(new PlaceNode(BILLING_NODE, null, Bounds.of(700, 400, 160, 90)));
    assertNull(snapshot().nodes().get(BILLING_NODE).parentId());
    assertEquals(PAYMENTS, snapshot().item(BILLING).orElseThrow().ownerId(), "still the owner");
  }

  @Test
  void aNestingTheDiagramTypeDoesNotDeclareIsRefusedAndReportedOnModels() {
    var e =
        assertThrows(
            CommandException.class,
            () ->
                editor.execute(new PlaceNode(GATEWAY_NODE, BILLING_NODE, Bounds.of(0, 0, 10, 10))));
    assertEquals("NESTING_NOT_ALLOWED", e.code());
    var nested =
        snapshot()
            .edit()
            .put(
                snapshot()
                    .nodes()
                    .get(GATEWAY_NODE)
                    .withParent(BILLING_NODE, Bounds.of(0, 0, 1, 1)))
            .build();
    assertTrue(
        new SnapshotValidator()
            .structural(nested).stream().anyMatch(f -> f.code().equals("NESTING_NOT_ALLOWED")),
        "nothing is declared inside a service");
  }

  @Test
  void aPaletteToolUsedOnAFramePlacesItsShapeInsideIt() {
    var result =
        editor.execute(
            new RunRecipe(
                MAP, "newService", Map.of("owner", PAYMENTS), Point.of(20, 140), PAYMENTS_NODE));
    var s = result.state().snapshot();
    var service =
        result.created().stream().filter(id -> s.item(id).isPresent()).findFirst().orElseThrow();
    assertEquals(PAYMENTS, s.item(service).orElseThrow().ownerId());
    var node = s.nodes().values().stream().filter(n -> n.itemId().equals(service)).findFirst();
    assertEquals(PAYMENTS_NODE, node.orElseThrow().parentId());
    assertEquals(Bounds.of(20, 140, 160, 90), node.get().bounds(), "relative to the frame");

    var topic =
        editor.execute(
            new RunRecipe(
                MAP, "newTopic", Map.of("owner", MODEL), Point.of(10, 10), PAYMENTS_NODE));
    var placed =
        topic.state().snapshot().nodes().values().stream()
            .filter(n -> topic.created().contains(n.id()))
            .findFirst()
            .orElseThrow();
    assertNull(placed.parentId(), "a topic is not drawn inside a team");
    assertEquals(Bounds.of(30, 30, 100, 60), placed.bounds(), "at the same spot, made absolute");
  }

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

  @Test
  void theConnectorStyleIsADiagramSettingThatCanBeUndoneAndKeepsTheBends() {
    var bends = snapshot().edges().get(DEPENDENCY_EDGE).points();
    assertFalse(snapshot().diagrams().get(MAP).orthogonal(), "straight lines by default");
    int steps = editor.history().size();
    editor.execute(new SetConnectorStyle(MAP, true));
    assertTrue(snapshot().diagrams().get(MAP).orthogonal());
    assertEquals(bends, snapshot().edges().get(DEPENDENCY_EDGE).points(), "the bends are kept");
    assertEquals(List.of(), new SnapshotValidator().structural(snapshot()));
    assertEquals(steps + 1, editor.history().size());

    editor.execute(new SetConnectorStyle(MAP, true));
    assertEquals(steps + 1, editor.history().size(), "setting the same style changes nothing");

    editor.undo();
    assertFalse(snapshot().diagrams().get(MAP).orthogonal());
    assertEquals(
        ServicesModel.build().diagrams().get(MAP), snapshot().diagrams().get(MAP), "as stored");
  }

  @Test
  void theColorModeIsADiagramSettingThatCanBeUndone() {
    assertFalse(snapshot().diagrams().get(MAP).monochrome(), "in colour by default");
    int steps = editor.history().size();
    editor.execute(new SetColorMode(MAP, true));
    assertTrue(snapshot().diagrams().get(MAP).monochrome());
    assertEquals(List.of(), new SnapshotValidator().structural(snapshot()));
    assertEquals(steps + 1, editor.history().size());

    editor.execute(new SetColorMode(MAP, true));
    assertEquals(steps + 1, editor.history().size(), "setting the same mode changes nothing");

    editor.undo();
    assertFalse(snapshot().diagrams().get(MAP).monochrome());
    assertEquals(
        ServicesModel.build().diagrams().get(MAP), snapshot().diagrams().get(MAP), "as stored");
  }
}
