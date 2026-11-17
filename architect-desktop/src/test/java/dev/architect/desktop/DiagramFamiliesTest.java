package dev.architect.desktop;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.diagrams.Pt;
import dev.architect.diagrams.profile.Layouts;
import dev.architect.diagrams.profile.Mark;
import dev.architect.diagrams.profile.ProfileScene;
import dev.architect.profile.uml.UmlGallery;
import dev.architect.profile.uml.UmlSamples;
import dev.architect.profiles.Notation.Shape;
import dev.architect.profiles.model.Snapshot;
import java.awt.Font;
import java.awt.image.BufferedImage;
import java.nio.file.Path;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 * Milestone 4d's exit (docs/architecture.md): every UML diagram family is usable from the desktop,
 * and the PNG export paints what the scene, the SVG export and the screen show. The models are the
 * shop sample and {@code UmlGallery}, whose diagrams are the visual baselines.
 */
class DiagramFamiliesTest {
  private static final Layouts LAYOUTS =
      dev.architect.diagrams.profile.Layouts.of(
          dev.architect.profile.uml.UmlProfile.install(dev.architect.profiles.Capabilities.none()));
  private static final Set<Shape> TOP_ON_OUTLINE =
      EnumSet.of(
          Shape.RECTANGLE,
          Shape.ROUNDED_RECTANGLE,
          Shape.ELLIPSE,
          Shape.DIAMOND,
          Shape.HEXAGON,
          Shape.FRAME,
          Shape.PENTAGON,
          Shape.NOTCHED,
          Shape.SEGMENTED,
          Shape.CYLINDER,
          Shape.LIFELINE,
          Shape.HOURGLASS);

  @TempDir Path temp;

  /**
   * The PNG is the export area at 100%, and it is painted where the scene puts things: the top of
   * every outlined shape and the first segment of every line and spoke are inked.
   */
  @Test
  void thePngExportPaintsEveryShapeAndLineWhereTheSceneDrawsThem() {
    var font = new Font(Font.SANS_SERIF, Font.PLAIN, 12);
    for (var model : List.of(UmlSamples.shop(), UmlGallery.build()))
      for (var d : model.diagrams().values()) {
        var scene = ProfileScene.of(model, d.id(), LAYOUTS);
        var image = ProfileModelPainter.png(scene, font);
        var e = scene.exportBounds();
        assertEquals((int) Math.ceil(e.width()), image.getWidth(), d.name());
        assertEquals((int) Math.ceil(e.height()), image.getHeight(), d.name());
        var blank = new ArrayList<String>();
        for (var node : scene.nodes()) {
          if (!node.known()
              || !TOP_ON_OUTLINE.contains(node.shape())
              || !(node.marks().getFirst() instanceof Mark.Outline o)
              || o.stroke() == null) continue;
          var b = node.bounds();
          if (!inked(image, e.x(), e.y(), new Pt(b.center().x(), b.y())))
            blank.add(node.accessibility());
        }
        for (var edge : scene.edges()) {
          var segments = edge.hub() != null ? edge.spokes() : List.of(edge.path().subList(0, 2));
          for (var s : segments) {
            var a = s.get(0);
            var b = s.get(1);
            if (a.distance(b) < 4) continue;
            // A dashed line may have a gap at any one point: one of a few along it is inked.
            boolean any = false;
            for (double t : new double[] {0.5, 0.4, 0.6, 0.3, 0.7})
              any |=
                  inked(
                      image,
                      e.x(),
                      e.y(),
                      new Pt(a.x() + (b.x() - a.x()) * t, a.y() + (b.y() - a.y()) * t));
            if (!any) blank.add(edge.accessibility());
          }
        }
        assertEquals(List.of(), blank, d.name() + ": painted where the scene draws");
      }
  }

  /** True if a pixel within one unit of {@code p} is not white. */
  private static boolean inked(BufferedImage image, double ox, double oy, Pt p) {
    int cx = (int) Math.round(p.x() - ox), cy = (int) Math.round(p.y() - oy);
    for (int x = cx - 1; x <= cx + 1; x++)
      for (int y = cy - 1; y <= cy + 1; y++)
        if (x >= 0
            && y >= 0
            && x < image.getWidth()
            && y < image.getHeight()
            && (image.getRGB(x, y) & 0xffffff) != 0xffffff) return true;
    return false;
  }

  /**
   * Every diagram type, tables and matrices included, is offered on an item it may be owned by, is
   * created from the window and opens; every diagram of the gallery opens and draws without
   * problems.
   */
  @Test
  void everyFamilyIsCreatedAndOpenedFromTheWindow() throws Exception {
    var gallery = UmlSamples.write(temp.resolve("gallery"), UmlGallery.build());
    var dialogs = new ScriptedDialogs();
    Edt.run(
        () -> {
          var panel = UmlWindows.panel(dialogs);
          try {
            assertTrue(panel.open(gallery));
            Snapshot snapshot = panel.workspace().state().snapshot();
            for (var d : snapshot.diagrams().values()) {
              var canvas = panel.openDiagram(d.id());
              assertEquals(List.of(), canvas.scene().problems(), d.name());
              assertFalse(canvas.scene().nodes().isEmpty(), d.name());
            }
            var env = snapshot.environment();
            var created = new TreeSet<String>();
            for (var type : env.diagramTypes()) {
              var owner =
                  snapshot.items().stream()
                      .filter(i -> env.isAnyOf(i.stereotype(), type.owners()))
                      .filter(i -> panel.diagramTypes(i.id()).contains(type))
                      .min(Comparator.comparing(dev.architect.model.generic.Item::id))
                      .orElseThrow(() -> new AssertionError("no owner for " + type.id()));
              dialogs.then("New " + type.label());
              var id = panel.createDiagram(owner.id(), type);
              assertNotNull(id, type.label());
              assertEquals(
                  type.id(), panel.workspace().state().snapshot().diagrams().get(id).type());
              if (!type.graphical())
                assertEquals(
                    id,
                    panel.activeView().orElseThrow().diagramId(),
                    type.label() + " opens in a table or matrix editor");
              created.add(type.id().name());
            }
            assertEquals(14 + 3, created.size(), "drawn families and UML's tables and matrices");
          } finally {
            panel.workspace().close();
          }
        });
  }
}
