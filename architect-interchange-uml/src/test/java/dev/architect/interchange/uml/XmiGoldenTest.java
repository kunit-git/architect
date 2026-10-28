package dev.architect.interchange.uml;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.profile.uml.UmlSamples;
import dev.architect.profiles.model.Snapshot;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * The XMI of the committed UML samples is fixed: {@code golden/orders.xmi} and {@code
 * golden/shop.xmi} (the bytes the format-1 adapter wrote for the same content). Regenerate
 * deliberately with {@code -Darchitect.updateXmi=<absolute path to src/test/resources/golden>} and
 * review the diff.
 */
class XmiGoldenTest {
  static Stream<Arguments> samples() {
    return Stream.of(
        Arguments.of("orders", UmlSamples.orders()), Arguments.of("shop", UmlSamples.shop()));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("samples")
  void exportsTheGoldenXmi(String name, Snapshot model) throws Exception {
    var export = XmiWriter.write(model);
    assertEquals(export.text(), XmiWriter.write(model).text(), "deterministic");
    var update = System.getProperty("architect.updateXmi");
    if (update != null && !update.isBlank())
      Files.writeString(Path.of(update, name + ".xmi"), export.text());
    try (var in = XmiGoldenTest.class.getResourceAsStream("/golden/" + name + ".xmi")) {
      assertNotNull(in, "golden/" + name + ".xmi");
      assertEquals(new String(in.readAllBytes(), StandardCharsets.UTF_8), export.text());
    }
  }
}
