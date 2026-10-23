package dev.architect.diagrams;

import static dev.architect.testkit.ShopModel.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.diagrams.EdgeNotation.Decoration;
import dev.architect.model.*;
import dev.architect.testkit.*;
import java.util.*;
import org.junit.jupiter.api.Test;

/** Package diagram notation: «import», «access» and «merge» (ADR 0008 §7). */
class PackageNotationTest {
  final ModelSnapshot snapshot = ShopModel.snapshot();
  final ModelIndex index = ModelIndex.of(snapshot);

  @Test
  void importsAccessesAndMergesAreDashedArrowsToTheTargetPackage() {
    var lookup = Notation.lookup(snapshot, index);
    var imports =
        Notation.edge(lookup, snapshot.elements().get(COMPONENTS_IMPORT_INTERFACES), false);
    assertTrue(imports.dashed());
    assertEquals(Decoration.NONE, imports.source());
    assertEquals(
        Decoration.OPEN_ARROW, imports.target(), "the arrow points at the imported package");
    assertEquals("«import»", imports.label());
    assertEquals(
        "«access»",
        Notation.edge(snapshot.elements().get(COMPONENTS_ACCESS_DOMAIN), false).label(),
        "a private import");
    var merge = new PackageMerge(UUID.randomUUID(), REQUIREMENTS, DOMAIN, "", Extensions.NONE);
    var notation = Notation.edge(lookup, merge, false);
    assertTrue(notation.dashed());
    assertEquals(Decoration.OPEN_ARROW, notation.target());
    assertEquals("«merge»", notation.label());
  }

  @Test
  void thePackageDiagramShowsPackagesAndImportsAndExportsToSvg() {
    var scene = DiagramScene.of(snapshot, index, PACKAGE_DIAGRAM);
    assertEquals(3, scene.nodes().size());
    assertTrue(scene.nodes().stream().allMatch(n -> n.kind() == ElementKind.PACKAGE));
    assertEquals(
        List.of("«access»", "«import»", "«import»"),
        scene.edges().stream().map(e -> e.notation().label()).sorted().toList());
    var svg = SvgExport.write(scene);
    assertTrue(svg.contains("«import»"));
    assertTrue(svg.contains("«access»"));
    assertEquals(svg, SvgExport.write(DiagramScene.of(snapshot, index, PACKAGE_DIAGRAM)));
  }
}
