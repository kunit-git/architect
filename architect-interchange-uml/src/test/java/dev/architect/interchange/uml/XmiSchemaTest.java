package dev.architect.interchange.uml;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import dev.architect.profile.uml.UmlGallery;
import dev.architect.profile.uml.UmlSamples;
import java.util.*;
import org.junit.jupiter.api.Test;

/**
 * Exports validated against the official UML 2.5.1, UMLDI and DD metamodels ({@link XmiSchema}),
 * which replaces checking identifiers against a schema of our own. The pinned metamodels are
 * fetched by {@code scripts/standards.py fetch --standard UML --metamodels-only}, as CI does before
 * the build.
 */
class XmiSchemaTest {
  static XmiSchema schema() throws Exception {
    if (Boolean.getBoolean("architect.xmi.required"))
      assertTrue(
          XmiSchema.available(),
          "run scripts/standards.py fetch --standard UML --metamodels-only first");
    assumeTrue(
        XmiSchema.available(),
        "run scripts/standards.py fetch --standard UML --metamodels-only first");
    return XmiSchema.load();
  }

  static void assertComplete(String name, String xmi) throws Exception {
    assertValid(name, xmi);
    assertEquals(List.of(), schema().validate(xmi).incomplete(), name);
  }

  static void assertValid(String name, String xmi) throws Exception {
    var result = schema().validate(xmi);
    // One line per kind of problem, with how often it occurs, so a failure reads as a list.
    var kinds = new TreeMap<String, Integer>();
    for (var p : result.problems())
      kinds.merge(
          p.replaceAll("\\[[^\\]]*\\]", "").replaceAll("_[0-9a-f-]{36}\\S*", "_"), 1, Integer::sum);
    assertEquals(Map.of(), kinds, name);
  }

  @Test
  void theMetamodelsAreRead() throws Exception {
    var schema = schema();
    assertEquals(193, schema.umlMetaclasses().size(), "UML 2.5.1's concrete metaclasses");
    assertNotNull(schema.type("http://www.omg.org/spec/UML/20161101/UMLDI", "UMLClassDiagram"));
    assertNotNull(schema.type("http://www.omg.org/spec/DD/20131001/DC", "Bounds"));
  }

  @Test
  void theShopExportIsValid() throws Exception {
    assertValid("shop", UmlXmi.INSTANCE.export(UmlSamples.shop()).text());
  }

  @Test
  void theGalleryExportIsValid() throws Exception {
    assertValid("gallery", UmlXmi.INSTANCE.export(UmlGallery.build()).text());
  }

  @Test
  void theCoverageModelExportIsValid() throws Exception {
    assertValid("coverage", UmlXmi.INSTANCE.export(XmiCoverageTest.model()).text());
  }
}
