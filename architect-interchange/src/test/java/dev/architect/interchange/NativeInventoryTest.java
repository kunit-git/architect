package dev.architect.interchange;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import org.junit.jupiter.api.Test;

/**
 * The committed list of native kinds, their UML metaclasses and editable properties
 * (docs/standards/uml-native.csv) matches the code, so the UML coverage inventory that {@code
 * scripts/standards.py} joins it with describes the current baseline. Regenerate deliberately with
 * {@code -Darchitect.updateInventory=true} and review the diff.
 */
class NativeInventoryTest {
  private static final Path FILE = Path.of("..", "docs", "standards", "uml-native.csv");

  static String inventory() {
    var out = new StringBuilder("construct,native,metaclass,property,type\n");
    for (var kind : ElementKind.values()) {
      var metaclass = Xmi.metaclass(kind);
      var relationship = kind.isRelationship() ? "relationship" : "element";
      out.append(relationship).append(',').append(kind.jsonName()).append(',');
      out.append(metaclass).append(",,\n");
      for (var property : ElementProperties.of(kind))
        out.append("property,")
            .append(kind.jsonName())
            .append(',')
            .append(metaclass)
            .append(',')
            .append(property.name())
            .append(',')
            .append(property.type().name())
            .append('\n');
    }
    for (var kind : DiagramKind.values())
      out.append("diagram,").append(kind.jsonName()).append(",,,\n");
    return out.toString();
  }

  @Test
  void committedInventoryMatchesTheNativeKinds() throws Exception {
    var expected = inventory();
    if (Boolean.getBoolean("architect.updateInventory"))
      Files.writeString(FILE, expected, StandardCharsets.UTF_8);
    assertEquals(expected, Files.readString(FILE, StandardCharsets.UTF_8));
  }
}
