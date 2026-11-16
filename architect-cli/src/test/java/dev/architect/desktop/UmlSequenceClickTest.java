package dev.architect.desktop;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.application.ApplicationRuntime;
import dev.architect.commands.generic.*;
import dev.architect.diagrams.Pt;
import dev.architect.diagrams.profile.Layouts;
import dev.architect.model.Bounds;
import dev.architect.model.Point;
import dev.architect.model.generic.*;
import dev.architect.model.generic.Value.*;
import dev.architect.profile.uml.UmlProfile;
import dev.architect.profiles.*;
import dev.architect.profiles.model.Snapshot;
import dev.architect.storage.GenericStore;
import java.nio.file.Path;
import java.util.*;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Tests the desktop with the bundled language at the composition root. */
class UmlSequenceClickTest {
  @TempDir Path temp;

  private static StereotypeId kind(String name) {
    return new StereotypeId("org.architect.uml", name);
  }

  private static UUID create(Editor editor, String kind, UUID owner, Map<String, Value> values) {
    return editor.execute(new CreateItem(kind(kind), owner, values)).created().getFirst();
  }

  @Test
  void aNewSequenceDiagramHasAFrameAndAcceptsTheFirstLifelineClick() throws Exception {
    var capabilities = UmlProfile.install(Capabilities.none());
    var env =
        Profiles.compile(UmlProfile.bundledPackage(), Repository.empty(), capabilities)
            .environment();
    var initial = Snapshot.create(UUID.randomUUID(), "Model", env);
    try (var store = GenericStore.create(temp.resolve("new-sequence"), initial)) {}
    var runtime = new ApplicationRuntime(capabilities, UmlProfile.install(Layouts.standard()));
    SwingUtilities.invokeAndWait(
        () -> {
          try (var workspace = new ProfileModelWorkspace(runtime)) {
            workspace.open(temp.resolve("new-sequence"));
            var diagram =
                workspace
                    .execute(
                        new CreateDiagram(
                            new DiagramTypeId("org.architect.uml", "SequenceDiagram"),
                            initial.modelId(),
                            "Checkout"))
                    .created()
                    .getFirst();
            var interaction = workspace.state().snapshot().diagrams().get(diagram).ownerId();
            var failures = new ArrayList<Exception>();
            var canvas = new ProfileModelCanvas(workspace, diagram, failures::add, null);
            var frame =
                canvas.scene().node(canvas.scene().viewsOf(interaction).getFirst()).orElseThrow();
            assertEquals(dev.architect.profiles.Notation.Shape.FRAME, frame.shape());
            var tools =
                canvas.scene().type().palette().stream().flatMap(g -> g.tools().stream()).toList();
            assertTrue(tools.stream().noneMatch(t -> t.id().equals("interaction")));
            canvas.useTool(
                tools.stream().filter(t -> t.id().equals("lifeline")).findFirst().orElseThrow());
            canvas.toolClick(new Pt(frame.bounds().x() + 60, frame.bounds().y() + 60));
            assertEquals(List.of(), failures);
            assertEquals(
                1,
                workspace.state().snapshot().children(interaction).stream()
                    .filter(i -> i.stereotype().equals(kind("Lifeline")))
                    .count());
            workspace.save();
          } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
          }
        });
  }

  @Test
  void clicksBindMessagesToUnviewedOperandsIncludingNestedOnes() throws Exception {
    var capabilities = UmlProfile.install(Capabilities.none());
    var env =
        Profiles.compile(UmlProfile.bundledPackage(), Repository.empty(), capabilities)
            .environment();
    var editor = new Editor(Snapshot.create(UUID.randomUUID(), "Model", env));
    var interaction =
        create(
            editor,
            "Interaction",
            editor.state().snapshot().modelId(),
            Map.of("name", new Text("I")));
    var a = create(editor, "Lifeline", interaction, Map.of("name", new Text("a")));
    var b = create(editor, "Lifeline", interaction, Map.of("name", new Text("b")));
    var diagram =
        editor
            .execute(
                new CreateDiagram(
                    new DiagramTypeId("org.architect.uml", "SequenceDiagram"), interaction, "I"))
            .created()
            .getFirst();
    editor.execute(new AddNode(diagram, a, Bounds.of(0, 0, 100, 40)));
    editor.execute(new AddNode(diagram, b, Bounds.of(200, 0, 100, 40)));
    var outer = fragment(editor, diagram, interaction);
    var outerOperands = operands(editor, outer);
    var inner = fragment(editor, diagram, outerOperands.getFirst().id());
    var innerOperand = operands(editor, inner).getFirst().id();
    var snapshot = editor.state().snapshot();
    assertTrue(
        snapshot.nodes().values().stream()
            .noneMatch(
                n ->
                    snapshot
                        .item(n.itemId())
                        .orElseThrow()
                        .stereotype()
                        .equals(kind("InteractionOperand"))));
    try (var store = GenericStore.create(temp.resolve("model"), snapshot)) {}
    var runtime = new ApplicationRuntime(capabilities, UmlProfile.install(Layouts.standard()));
    SwingUtilities.invokeAndWait(
        () -> {
          try (var workspace = new ProfileModelWorkspace(runtime)) {
            workspace.open(temp.resolve("model"));
            var failures = new ArrayList<Exception>();
            var canvas = new ProfileModelCanvas(workspace, diagram, failures::add, null);
            var innerBounds =
                canvas
                    .scene()
                    .node(canvas.scene().viewsOf(inner).getFirst())
                    .orElseThrow()
                    .bounds();
            clickMessage(canvas, innerBounds.y() + 30);
            assertMessage(workspace, innerOperand, a, b);
            var outerBounds =
                canvas
                    .scene()
                    .node(canvas.scene().viewsOf(outer).getFirst())
                    .orElseThrow()
                    .bounds();
            clickMessage(canvas, outerBounds.maxY() - 12);
            assertMessage(workspace, outerOperands.getLast().id(), a, b);
            outerBounds =
                canvas
                    .scene()
                    .node(canvas.scene().viewsOf(outer).getFirst())
                    .orElseThrow()
                    .bounds();
            clickMessage(canvas, outerBounds.maxY() + 10);
            assertMessage(workspace, interaction, a, b);
            assertEquals(List.of(), failures);
          } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
          }
        });
  }

  private static UUID fragment(Editor editor, UUID diagram, UUID owner) {
    var result =
        editor.execute(
            new RunRecipe(diagram, "altFragment", Map.of("owner", owner), Point.of(0, 100), null));
    return result.created().stream()
        .map(result.state().snapshot()::item)
        .flatMap(Optional::stream)
        .filter(i -> i.stereotype().equals(kind("CombinedFragment")))
        .findFirst()
        .orElseThrow()
        .id();
  }

  private static List<Item> operands(Editor editor, UUID fragment) {
    return editor.state().snapshot().children(fragment).stream().sorted(Ordering.ORDER).toList();
  }

  private static void clickMessage(ProfileModelCanvas canvas, double y) {
    canvas.useTool(
        canvas.scene().type().palette().stream()
            .flatMap(g -> g.tools().stream())
            .filter(t -> t.id().equals("synchMessage"))
            .findFirst()
            .orElseThrow());
    canvas.toolClick(new Pt(50, y));
    canvas.toolClick(new Pt(250, y));
  }

  private static void assertMessage(
      ProfileModelWorkspace workspace, UUID enclosing, UUID sender, UUID receiver) {
    var messages =
        workspace.state().snapshot().items().stream()
            .filter(
                i ->
                    i.stereotype().equals(kind("Message"))
                        && i.get("enclosing").equals(Optional.of(new Ref(enclosing))))
            .toList();
    assertEquals(1, messages.size());
    assertEquals(sender, messages.getFirst().ownerId());
    assertEquals(Optional.of(new Ref(receiver)), messages.getFirst().get("receiver"));
  }

  @Test
  void theTreeShowsAnInteractionWithOneSequenceDiagramAsTheDiagram() throws Exception {
    var capabilities = UmlProfile.install(Capabilities.none());
    var env =
        Profiles.compile(UmlProfile.bundledPackage(), Repository.empty(), capabilities)
            .environment();
    var initial = Snapshot.create(UUID.randomUUID(), "Model", env);
    try (var store = GenericStore.create(temp.resolve("tree"), initial)) {}
    var runtime = new ApplicationRuntime(capabilities, UmlProfile.install(Layouts.standard()));
    SwingUtilities.invokeAndWait(
        () -> {
          try (var workspace = new ProfileModelWorkspace(runtime)) {
            workspace.open(temp.resolve("tree"));
            var sequence = new DiagramTypeId("org.architect.uml", "SequenceDiagram");
            var diagram =
                workspace
                    .execute(new CreateDiagram(sequence, initial.modelId(), "Checkout"))
                    .created()
                    .getFirst();
            var interaction = workspace.state().snapshot().diagrams().get(diagram).ownerId();
            workspace.execute(
                new CreateItem(kind("Lifeline"), interaction, Map.of("name", new Text("cart"))));
            var tree = new ProfileModelTree();
            tree.rebuild(workspace.state().snapshot(), workspace.state().index());
            // One row for the interaction and its diagram, the lifeline under it.
            assertEquals(List.of("Model", "Checkout", "cart"), tree.labels());
            assertTrue(tree.select(interaction));
            var row = tree.selectedRow();
            assertEquals(diagram, row.id());
            assertTrue(row.diagram());
            assertEquals(interaction, row.item());

            // A second diagram of the interaction shows the interaction again.
            workspace.execute(
                new CreateDiagram(
                    new DiagramTypeId("org.architect.uml", "TimingDiagram"),
                    interaction,
                    "Timing"));
            tree.rebuild(workspace.state().snapshot(), workspace.state().index());
            assertEquals(List.of("Model", "Checkout", "Checkout", "Timing", "cart"), tree.labels());
            assertTrue(tree.select(interaction));
            assertFalse(tree.selectedRow().diagram());
          } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
          }
        });
  }
}
