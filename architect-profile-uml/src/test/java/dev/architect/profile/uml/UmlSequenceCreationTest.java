package dev.architect.profile.uml;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.CommandException;
import dev.architect.commands.generic.*;
import dev.architect.diagrams.profile.ProfileScene;
import dev.architect.model.Bounds;
import dev.architect.model.Point;
import dev.architect.model.generic.*;
import dev.architect.profiles.Notation;
import dev.architect.profiles.model.Delta;
import dev.architect.profiles.model.Snapshot;
import dev.architect.validation.SnapshotValidator;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class UmlSequenceCreationTest {
  private static final DiagramTypeId TYPE =
      new DiagramTypeId("org.architect.uml", "SequenceDiagram");
  private final Editor editor =
      new Editor(Snapshot.create(UUID.randomUUID(), "Model", UmlEnvironments.uml()));
  private final UUID root = editor.state().snapshot().modelId();

  private UUID item(String kind, UUID owner, String name) {
    return editor
        .execute(new CreateItem(Uml.id(kind), owner, Map.of("name", new Value.Text(name))))
        .created()
        .getFirst();
  }

  private UUID diagram(UUID owner) {
    return editor.execute(new CreateDiagram(TYPE, owner, "Checkout")).created().getFirst();
  }

  private NodeView frame(UUID diagram) {
    var s = editor.state().snapshot();
    var frames =
        s.nodes().values().stream()
            .filter(
                n ->
                    n.diagramId().equals(diagram)
                        && n.itemId().equals(s.diagrams().get(diagram).ownerId()))
            .toList();
    assertEquals(1, frames.size());
    return frames.getFirst();
  }

  @ParameterizedTest
  @ValueSource(
      strings = {"Model", "Package", "Class", "Component", "UseCase", "Activity", "StateMachine"})
  void createsTheInteractionAndVisibleFrameAsOneUndoStep(String ownerKind) {
    var owner = ownerKind.equals("Model") ? root : item(ownerKind, root, "Owner");
    var before = editor.state().snapshot();
    var diagram = diagram(owner);
    var after = editor.state().snapshot();
    var interaction = after.item(after.diagrams().get(diagram).ownerId()).orElseThrow();
    assertEquals(Uml.id("Interaction"), interaction.stereotype());
    assertEquals(owner, interaction.ownerId());
    assertEquals(new Value.Text("Checkout"), interaction.values().get("name"));
    var frame = frame(diagram);
    assertNull(frame.parentId());
    var scene =
        ProfileScene.of(
            after,
            diagram,
            dev.architect.diagrams.profile.Layouts.of(
                dev.architect.profile.uml.UmlProfile.install(
                    dev.architect.profiles.Capabilities.none())));
    assertTrue(scene.problems().isEmpty(), scene.problems().toString());
    var shape = scene.node(frame.id()).orElseThrow();
    assertEquals(Notation.Shape.FRAME, shape.shape());
    assertTrue(shape.bounds().width() > 0 && shape.bounds().height() > 0);
    editor.undo();
    assertTrue(Delta.between(before, editor.state().snapshot()).isEmpty());
    editor.redo();
    assertTrue(Delta.between(after, editor.state().snapshot()).isEmpty());
  }

  @Test
  void reusesAnExistingInteractionAndAllowsMultipleViewsOfIt() {
    var interaction = item("Interaction", root, "Existing interaction");
    var first = diagram(interaction);
    var second = diagram(interaction);
    assertEquals(interaction, frame(first).itemId());
    assertEquals(interaction, frame(second).itemId());
    var s = editor.state().snapshot();
    assertEquals(
        1, s.items().stream().filter(i -> i.stereotype().equals(Uml.id("Interaction"))).count());
    assertEquals(
        new Value.Text("Existing interaction"),
        s.item(interaction).orElseThrow().values().get("name"));
    assertTrue(s.environment().diagramType(TYPE).orElseThrow().recipe("interaction").isEmpty());
  }

  @Test
  void rejectsAnotherInteractionItsContentDuplicateFramesAndFrameRemoval() {
    var diagram = diagram(root);
    var frame = frame(diagram);
    var other = item("Interaction", root, "Other");
    var foreignLifeline = item("Lifeline", other, "other");
    var before = editor.state().snapshot();
    for (var target : List.of(other, foreignLifeline, frame.itemId())) {
      assertThrows(
          CommandException.class,
          () -> editor.execute(new AddNode(diagram, target, Bounds.of(0, 0, 400, 300))));
      assertTrue(Delta.between(before, editor.state().snapshot()).isEmpty());
    }
    assertThrows(CommandException.class, () -> editor.execute(new RemoveViews(Set.of(frame.id()))));
    assertTrue(Delta.between(before, editor.state().snapshot()).isEmpty());
    // Raw imports receive the same validation as interactive edits.
    var forged =
        new NodeView(
            UUID.randomUUID(),
            diagram,
            other,
            "org.architect.uml:Interaction.frame",
            null,
            Bounds.of(0, 0, 400, 300),
            null,
            null);
    assertTrue(
        new SnapshotValidator()
            .structural(editor.state().snapshot().edit().put(forged).build()).stream()
                .anyMatch(f -> f.code().equals("VIEW_OUTSIDE_SUBJECT")));
    editor.execute(new RemoveViews(Set.of(diagram)));
    assertFalse(editor.state().snapshot().diagrams().containsKey(diagram));
    assertTrue(editor.state().snapshot().item(frame.itemId()).isPresent());
  }

  @Test
  void lifelinesFragmentsAndReferencesWorkImmediatelyInTheNewDiagram() {
    var diagram = diagram(root);
    var interaction = frame(diagram).itemId();
    var other = item("Interaction", root, "Login");
    editor.execute(
        new RunRecipe(diagram, "lifeline", Map.of("owner", interaction), Point.of(40, 40), null));
    editor.execute(
        new RunRecipe(
            diagram, "altFragment", Map.of("owner", interaction), Point.of(0, 100), null));
    var use =
        editor
            .execute(
                new RunRecipe(
                    diagram,
                    "interactionUse",
                    Map.of("enclosing", interaction),
                    Point.of(0, 160),
                    null))
            .created()
            .getFirst();
    editor.execute(SetValue.of(use, "refersTo", new Value.Ref(other)));
    assertEquals(interaction, frame(diagram).itemId());
    assertTrue(new SnapshotValidator().structural(editor.state().snapshot()).isEmpty());
  }
}
