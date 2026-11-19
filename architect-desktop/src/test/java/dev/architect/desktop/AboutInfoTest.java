package dev.architect.desktop;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.profile.uml.UmlSamples;
import org.junit.jupiter.api.Test;

class AboutInfoTest {
  @Test
  void reportsTheBuildVersionAndTimeWithoutAModel() {
    assertEquals("0.1.0-SNAPSHOT", AboutInfo.version(), "build.properties is filtered");
    assertTrue(AboutInfo.buildTime().isPresent());
    var text = AboutInfo.text(null);
    assertTrue(text.startsWith("Architect 0.1.0-SNAPSHOT\n"), text);
    assertTrue(AboutInfo.heading().startsWith("Architect 0.1.0-SNAPSHOT · built 20"));
    assertTrue(text.contains("Model: none open"), text);
    assertTrue(text.contains("Memory used: "), text);
    assertFalse(text.contains("Built: unknown"), text);
  }

  @Test
  void countsTheModelsElementsConnectionsAndViews() {
    var s = UmlSamples.shop();
    var env = s.environment();
    long connections = s.items().stream().filter(i -> env.isConnection(i.stereotype())).count();
    assertTrue(connections > 0);
    var out = new StringBuilder();
    AboutInfo.model(out, s);
    var text = out.toString();
    assertTrue(text.contains("Elements: " + (s.items().size() - connections) + "\n"), text);
    assertTrue(text.contains("Connections: " + connections + "\n"), text);
    assertTrue(text.contains(" shapes, " + s.edges().size() + " lines"), text);
  }

  @Test
  void tabulatesTheOpenModelsWithATotal() {
    var shop = UmlSamples.shop();
    var out = new StringBuilder();
    AboutInfo.table(out, new AboutInfo.Window(null, java.util.List.of(shop, shop), null));
    var lines = out.toString().lines().toList();
    assertTrue(lines.get(0).startsWith("Model "), out.toString());
    assertTrue(lines.get(0).endsWith("Shapes  Lines"), out.toString());
    var total = lines.stream().filter(l -> l.startsWith("Total ")).findFirst().orElseThrow();
    assertTrue(total.endsWith(" " + 2 * shop.edges().size()), total);
    int width = lines.get(0).length();
    for (var l : lines.subList(0, lines.size() - 1)) assertEquals(width, l.length(), l);
  }

  @Test
  void listsWhatTheOtherWindowsHaveOpen() {
    var shop = UmlSamples.shop();
    var text =
        AboutInfo.text(
            new AboutInfo.Window(null, java.util.List.of(), null),
            java.util.List.of(new AboutInfo.Window(null, java.util.List.of(shop), shop)));
    assertTrue(text.contains("Model: none open\n"), text);
    assertTrue(text.contains("Other windows:\n  Model "), text);
  }

  @Test
  void formatsMemorySizes() {
    assertEquals("512 B", AboutInfo.bytes(512));
    assertEquals("1.5 KB", AboutInfo.bytes(1536));
    assertEquals("256.0 MB", AboutInfo.bytes(256L << 20));
    assertEquals("2.00 GB", AboutInfo.bytes(2L << 30));
  }
}
