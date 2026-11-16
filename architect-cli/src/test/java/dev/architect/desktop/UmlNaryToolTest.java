package dev.architect.desktop;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.application.ApplicationRuntime;
import dev.architect.commands.generic.*;
import dev.architect.diagrams.Pt;
import dev.architect.diagrams.profile.Layouts;
import dev.architect.model.Bounds;
import dev.architect.model.generic.*;
import dev.architect.model.generic.Value.*;
import dev.architect.profile.uml.UmlProfile;
import dev.architect.profiles.*;
import dev.architect.profiles.model.Snapshot;
import dev.architect.storage.GenericStore;
import java.nio.file.Path;
import java.util.*;
import java.util.function.Consumer;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Tests palette tools with a repeating input, and tools run from the selection, on the canvas. */
class UmlNaryToolTest {
  @TempDir Path temp;

  private static StereotypeId kind(String name) {
    return new StereotypeId("org.architect.uml", name);
  }

  /** A class diagram showing classes A, B, C and D and the package Sales. */
  private record Fixture(
      ProfileModelWorkspace workspace,
      ProfileModelCanvas canvas,
      List<String> status,
      List<Exception> failures,
      List<UUID> classes,
      UUID sales) {
    Pt centre(UUID item) {
      return canvas
          .scene()
          .node(canvas.scene().viewsOf(item).getFirst())
          .orElseThrow()
          .bounds()
          .center();
    }

    String last() {
      return status.getLast();
    }

    void tool(String id) {
      canvas.useTool(palette(id));
    }

    DiagramType.Tool palette(String id) {
      return canvas.scene().type().palette().stream()
          .flatMap(g -> g.tools().stream())
          .filter(t -> t.id().equals(id))
          .findFirst()
          .orElseThrow();
    }

    void select(UUID... items) {
      var views = new ArrayList<UUID>();
      for (var i : items) views.add(canvas.scene().viewsOf(i).getFirst());
      canvas.select(views);
    }

    List<Item> associations() {
      return workspace.state().snapshot().items().stream()
          .filter(i -> i.stereotype().equals(kind("Association")))
          .toList();
    }

    /** The classes an association's ends are typed by; the first end is its owner. */
    List<UUID> ends(Item association) {
      return ((Many) association.get("ends").orElseThrow())
          .values().stream()
              .map(e -> ((Struct) e).fields().get("type"))
              .map(t -> t == null ? association.ownerId() : ((Ref) t).target())
              .toList();
    }
  }

  private void withDiagram(Consumer<Fixture> test) throws Exception {
    var capabilities = UmlProfile.install(Capabilities.none());
    var env =
        Profiles.compile(UmlProfile.bundledPackage(), Repository.empty(), capabilities)
            .environment();
    var editor = new Editor(Snapshot.create(UUID.randomUUID(), "Model", env));
    var root = editor.state().snapshot().modelId();
    var diagram =
        editor
            .execute(
                new CreateDiagram(
                    new DiagramTypeId("org.architect.uml", "ClassDiagram"), root, "D"))
            .created()
            .getFirst();
    var classes = new ArrayList<UUID>();
    int x = 0;
    for (var name : List.of("A", "B", "C", "D")) {
      var item =
          editor
              .execute(new CreateItem(kind("Class"), root, Map.of("name", new Text(name))))
              .created()
              .getFirst();
      editor.execute(new AddNode(diagram, item, Bounds.of(x, (x / 200 % 2) * 200, 120, 60)));
      classes.add(item);
      x += 200;
    }
    var sales =
        editor
            .execute(new CreateItem(kind("Package"), root, Map.of("name", new Text("Sales"))))
            .created()
            .getFirst();
    editor.execute(new AddNode(diagram, sales, Bounds.of(x, 0, 160, 100)));
    try (var store = GenericStore.create(temp.resolve("model"), editor.state().snapshot())) {}
    var runtime = new ApplicationRuntime(capabilities, UmlProfile.install(Layouts.standard()));
    SwingUtilities.invokeAndWait(
        () -> {
          try (var workspace = new ProfileModelWorkspace(runtime)) {
            workspace.open(temp.resolve("model"));
            var failures = new ArrayList<Exception>();
            var canvas = new ProfileModelCanvas(workspace, diagram, failures::add, null);
            var status = new ArrayList<String>();
            canvas.addListener(
                new ProfileModelCanvas.Listener() {
                  @Override
                  public void status(String text) {
                    status.add(text);
                  }
                });
            test.accept(new Fixture(workspace, canvas, status, failures, classes, sales));
            assertEquals(List.of(), failures);
          } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
          }
        });
  }

  @Test
  void anNaryAssociationTakesEndsUntilFinishedAndShowsItselfMeanwhile() throws Exception {
    withDiagram(
        f -> {
          var c = f.classes();
          f.tool("naryAssociation");
          assertTrue(f.last().endsWith("click the first end"), f.last());
          f.canvas().toolClick(f.centre(c.get(0)));
          assertTrue(f.last().contains("click another end (2 more needed)"), f.last());
          f.canvas().toolClick(f.centre(c.get(0)));
          assertTrue(f.last().contains("not accepted"), "an end is taken once: " + f.last());
          f.canvas().toolClick(f.centre(c.get(1)));
          f.canvas().finishTool();
          assertTrue(f.last().contains("not enough yet"), f.last());
          assertEquals(Set.of(), f.canvas().previewed(), "no preview before it could run");

          f.canvas().toolClick(f.centre(c.get(2)));
          assertTrue(f.last().contains("Enter to finish"), f.last());
          assertEquals(List.of(), f.associations(), "nothing is created before finishing");
          assertEquals(3, spokes(f), "the preview joins the three ends");
          f.canvas().toolClick(f.centre(c.get(3)));
          assertEquals(4, spokes(f));
          f.canvas().backTool();
          assertEquals(3, spokes(f), "Backspace takes the last end back");
          f.canvas().toolClick(f.centre(c.get(3)));

          f.canvas().finishTool();
          assertNull(f.canvas().tool(), "finishing disarms the tool");
          assertEquals(Set.of(), f.canvas().previewed());
          var created = f.associations();
          assertEquals(1, created.size());
          assertEquals(c, f.ends(created.getFirst()));
          assertTrue(f.last().endsWith("created"), f.last());
          f.workspace().undo();
          assertEquals(List.of(), f.associations(), "one undoable step");

          f.tool("naryAssociation");
          for (var item : c.subList(0, 3)) f.canvas().toolClick(f.centre(item));
          f.canvas().cancelTool();
          assertEquals(List.of(), f.associations(), "Escape creates nothing");
        });
  }

  /** The spokes of the association the armed tool's preview draws. */
  private static int spokes(Fixture f) {
    var previewed = f.canvas().previewed();
    assertFalse(previewed.isEmpty(), f.last());
    assertTrue(
        f.canvas().scene().edges().stream().noneMatch(e -> previewed.contains(e.id())),
        "the preview is never committed");
    return f.canvas().previewScene().edges().stream()
        .filter(e -> previewed.contains(e.id()))
        .findFirst()
        .orElseThrow()
        .spokes()
        .size();
  }

  @Test
  void aRelationshipToolRunsOnTheShapesSelectedFirst() throws Exception {
    withDiagram(
        f -> {
          var c = f.classes();
          f.select(c.get(2), c.get(0), c.get(1), c.get(3));
          f.canvas().paletteTool(f.palette("naryAssociation"));
          var created = f.associations();
          assertEquals(1, created.size());
          assertEquals(
              List.of(c.get(2), c.get(0), c.get(1), c.get(3)),
              f.ends(created.getFirst()),
              "ends in selection order");
          assertNull(f.canvas().tool());

          f.select(c.get(0), c.get(1));
          f.canvas().paletteTool(f.palette("association"));
          assertEquals(2, f.associations().size(), "a binary association too");

          f.select(c.get(0), c.get(1), f.sales());
          f.canvas().paletteTool(f.palette("naryAssociation"));
          assertEquals(2, f.associations().size());
          assertTrue(f.last().contains("Sales is a Package, which it cannot use"), f.last());
          assertTrue(f.last().endsWith("click the first end"), "armed instead: " + f.last());
          f.canvas().cancelTool();

          f.select(c.get(0), c.get(1), c.get(2));
          f.canvas().paletteTool(f.palette("association"));
          assertEquals(2, f.associations().size());
          assertTrue(f.last().contains("C is one more than it takes"), f.last());
          f.canvas().cancelTool();

          f.select(c.get(0), c.get(1));
          f.canvas().paletteTool(f.palette("naryAssociation"));
          assertEquals(2, f.associations().size());
          assertTrue(f.last().contains("select 1 more (another end takes 2..*)"), f.last());
          f.canvas().cancelTool();

          f.select(c.get(0));
          f.canvas().paletteTool(f.palette("class"));
          assertNotNull(f.canvas().tool(), "a shape tool is armed whatever is selected");
        });
  }
}
