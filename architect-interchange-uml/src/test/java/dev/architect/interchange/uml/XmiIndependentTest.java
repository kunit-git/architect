package dev.architect.interchange.uml;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.testkit.Ids;
import java.util.*;
import org.junit.jupiter.api.Test;

/**
 * Files exported by another modeling tool (Sparx Enterprise Architect, fixtures/independent): the
 * model and its UMLDI class diagram import without blocking problems, and everything not imported
 * is reported. Enterprise Architect's departures from the standard are read: model elements
 * repeated in its extension, primitive types declared there ({@code String [0..1]}), line ends
 * naming model elements instead of shapes, and the standard profile named by its document.
 */
class XmiIndependentTest {
  record Expected(String file, int diagrams, int nodes, int edges, Set<String> codes) {}

  @Test
  void enterpriseArchitectExportsImportWithTheirDiagrams() throws Exception {
    for (var e :
        List.of(
            new Expected(
                "req-ea-xmi-2.5.1.xmi",
                1,
                11,
                8,
                Set.of(
                    "COMMENT_NOT_IMPORTED",
                    "REFERENCE_NOT_IMPORTED",
                    "TOOL_EXTENSION_NOT_IMPORTED",
                    "UNSUPPORTED_PROFILE",
                    "UNTESTED_DIALECT",
                    "VIEW_NOT_IMPORTED")),
            new Expected(
                "ogc-modspec-xmi-251.xmi",
                1,
                14,
                16,
                Set.of(
                    "LABEL_POSITIONS_NOT_IMPORTED",
                    "REFERENCE_NOT_IMPORTED",
                    "TOOL_EXTENSION_NOT_IMPORTED",
                    "UNSUPPORTED_PROFILE",
                    "UNTESTED_DIALECT")))) {
      var model = XmiFixtureTest.empty(Ids.of("ea"), "EA");
      var plan =
          XmiFixtureTest.plan(
              model, model.modelId(), XmiFixtureTest.fixture("independent/" + e.file()), 1);
      var codes = new TreeSet<String>();
      plan.report().forEach(l -> codes.add(l.code()));
      assertTrue(e.codes().containsAll(codes), e.file() + ": " + codes);
      assertFalse(codes.contains("DUPLICATE_XMI_ID"), "repeats in the tool's extension");
      assertEquals(e.diagrams(), plan.diagrams().size(), e.file());
      assertEquals(e.nodes(), plan.nodes().size(), e.file());
      assertEquals(e.edges(), plan.edges().size(), e.file());
      assertEquals(List.of(), plan.findings().stream().filter(f -> f.blocking()).toList());
      var imported = XmiFixtureTest.apply(model, plan);
      assertEquals(e.nodes(), imported.nodes().size(), e.file());
    }
  }
}
