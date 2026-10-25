package dev.architect.diagrams;

import static dev.architect.testkit.SampleModels.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.*;
import dev.architect.testkit.*;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.jupiter.api.*;

class SvgExportTest {
  @Test
  void exportsAreWellFormedDeterministicAndShowTheNotation() throws Exception {
    var orders = SampleModels.orders();
    var svg = SvgExport.write(DiagramScene.of(orders, OVERVIEW));
    assertEquals(svg, SvgExport.write(DiagramScene.of(orders, OVERVIEW)), "same bytes every time");
    var factory = DocumentBuilderFactory.newInstance();
    factory.setNamespaceAware(true);
    var document =
        factory
            .newDocumentBuilder()
            .parse(new ByteArrayInputStream(svg.getBytes(StandardCharsets.UTF_8)));
    assertEquals("svg", document.getDocumentElement().getLocalName());
    assertEquals("Order overview", document.getElementsByTagName("title").item(0).getTextContent());
    // One group for the diagram frame, plus each node and edge view.
    assertEquals(1 + 4 + 3, document.getElementsByTagName("g").getLength());
    assertTrue(svg.contains(">- status : String = &quot;NEW&quot;</text>"));
    assertTrue(svg.contains("text-decoration=\"underline\""), "static members are underlined");
    assertTrue(svg.contains(">«interface»</text>"));
    assertTrue(svg.contains("stroke-dasharray=\"6 4\""), "the realization is dashed");
    assertTrue(svg.contains("stroke=\"#336699\""), "explicit styles are exported");
    assertTrue(svg.contains("fill=\"#fff4cc\""));
    // Negative coordinates are inside the view box.
    assertTrue(svg.contains("viewBox=\"-140.5 "));
  }

  @Test
  void textIsEscapedAndNumbersAreCanonical() {
    assertEquals("a&lt;b&gt;&amp;&quot;�", SvgExport.escape("a<b>&\"\u0001"));
    assertEquals("0", SvgExport.num(-0.0));
    assertEquals("12.5", SvgExport.num(12.5));
    assertEquals("3", SvgExport.num(3.0));
    assertEquals("0.01", SvgExport.num(0.005000001));
    var empty = SvgExport.write(DiagramScene.of(ModelSnapshot.create(MODEL, "Empty"), OVERVIEW));
    assertTrue(empty.contains("<title>Diagram</title>"));
  }
}
