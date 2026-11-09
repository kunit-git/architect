package dev.architect.profile.sysml1;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.CommandException;
import dev.architect.commands.generic.*;
import dev.architect.model.Point;
import dev.architect.model.generic.DiagramTypeId;
import dev.architect.model.generic.StereotypeId;
import dev.architect.model.generic.Value.Text;
import dev.architect.profiles.Validation;
import dev.architect.profiles.model.Snapshot;
import dev.architect.testkit.Ids;
import java.util.*;
import org.junit.jupiter.api.Test;

/** Requirement IDs are assigned in sequence and never shared by two requirements. */
class Sysml1RequirementIdTest {
  private static final StereotypeId REQUIREMENT = new StereotypeId(Sysml1Profile.NS, "Requirement");

  private final Editor editor;
  private final UUID root;
  private final UUID diagram;

  Sysml1RequirementIdTest() {
    var ids = Ids.seeded(42);
    editor =
        new Editor(
            Snapshot.create(ids.get(), "Requirements", Sysml1Environments.sysml()),
            ids,
            1000,
            Map.of());
    root = editor.state().snapshot().modelId();
    diagram =
        editor
            .execute(
                new CreateDiagram(
                    new DiagramTypeId(Sysml1Profile.NS, "RequirementsDiagram"), root, "R"))
            .created()
            .getFirst();
  }

  private UUID drawRequirement() {
    var result =
        editor.execute(
            new RunRecipe(diagram, "requirement", Map.of("owner", root), Point.of(0, 0), null));
    var snapshot = result.state().snapshot();
    return result.created().stream()
        .filter(id -> snapshot.item(id).isPresent())
        .findFirst()
        .orElseThrow();
  }

  private String idOf(UUID requirement) {
    return ((Text)
            editor.state().snapshot().item(requirement).orElseThrow().values().get("requirementId"))
        .value();
  }

  @Test
  void drawnRequirementsAreNumberedInSequence() {
    assertEquals("1", idOf(drawRequirement()));
    assertEquals("2", idOf(drawRequirement()));
    var created =
        editor
            .execute(new CreateItem(REQUIREMENT, root, Map.of("name", new Text("Range"))))
            .created()
            .getFirst();
    assertEquals("3", idOf(created));
  }

  @Test
  void numberingContinuesAfterTheHighestNumberInUse() {
    var first = drawRequirement();
    editor.execute(SetValue.of(first, "requirementId", new Text("41")));
    var nested =
        editor
            .execute(
                new CreateItem(
                    REQUIREMENT,
                    first,
                    Map.of("name", new Text("Axle"), "requirementId", new Text("41.1"))))
            .created()
            .getFirst();
    assertEquals("41.1", idOf(nested), "an ID outside the format is kept");
    assertEquals("42", idOf(drawRequirement()));
  }

  @Test
  void reusingAnIdIsRejected() {
    var first = drawRequirement();
    var second = drawRequirement();
    var e =
        assertThrows(
            CommandException.class,
            () -> editor.execute(SetValue.of(second, "requirementId", new Text(idOf(first)))));
    assertTrue(e.getMessage().contains("DUPLICATE_VALUE"), e.getMessage());
    var reused =
        assertThrows(
            CommandException.class,
            () ->
                editor.execute(
                    new CreateItem(
                        REQUIREMENT,
                        root,
                        Map.of("name", new Text("Range"), "requirementId", new Text("1")))));
    assertTrue(reused.getMessage().contains("DUPLICATE_VALUE"), reused.getMessage());
    assertEquals("2", idOf(second));
  }

  @Test
  void aCopiedRequirementGetsTheNextId() {
    var first = drawRequirement();
    var copy = editor.execute(new DuplicateItems(Set.of(first), null)).created().getFirst();
    assertEquals("2", idOf(copy));
  }

  @Test
  void requirementsSharingAnIdAreReportedAndCanBeRepaired() {
    var first = drawRequirement();
    var second = drawRequirement();
    var snapshot = editor.state().snapshot();
    var clash =
        snapshot.with(
            List.of(snapshot.item(second).orElseThrow().with("requirementId", new Text("1"))));
    var findings =
        new Validation(Sysml1Environments.sysml())
            .check(clash).stream()
                .filter(f -> f.code().equals("DUPLICATE_VALUE"))
                .flatMap(f -> f.diagnostic().ids().stream())
                .sorted()
                .toList();
    assertEquals(new TreeSet<>(List.of(first, second)).stream().toList(), findings);
  }
}
