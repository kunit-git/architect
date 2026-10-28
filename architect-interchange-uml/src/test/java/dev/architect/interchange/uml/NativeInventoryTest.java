package dev.architect.interchange.uml;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.generic.StereotypeId;
import dev.architect.profile.uml.UmlProfile;
import dev.architect.profile.uml.UmlSamples;
import dev.architect.profiles.ProfileEnvironment;
import dev.architect.profiles.PropertyDescriptor;
import dev.architect.profiles.ValueType;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;

/**
 * The committed list of the UML profile's kinds, their UML metaclasses and stored properties
 * (docs/standards/uml-native.csv) matches the profile, so the UML coverage inventory that {@code
 * scripts/standards.py} joins it with describes the current baseline. Regenerate deliberately with
 * {@code -Darchitect.updateInventory=true} and review the diff.
 */
class NativeInventoryTest {
  private static final Path FILE = Path.of("..", "docs", "standards", "uml-native.csv");
  private static final String NS = UmlProfile.ID.toString();

  static String inventory() {
    var env = UmlSamples.environment();
    var relationship = new StereotypeId(NS, "Relationship");
    var out = new StringBuilder("construct,native,metaclass,property,type\n");
    for (var kind : Kinds.ORDER) {
      var id = new StereotypeId(NS, kind);
      var metaclass = Xmi.metaclass(kind);
      out.append(env.isA(id, relationship) ? "relationship" : "element");
      out.append(',').append(kind).append(',').append(metaclass).append(",,\n");
      for (var property : env.properties(id)) {
        if (property.derived()) continue;
        if (property.type() instanceof ValueType.Structure s)
          for (var field : s.fields())
            row(out, kind, metaclass, property.key() + "[]." + field.key(), field);
        else row(out, kind, metaclass, property.key(), property);
      }
    }
    var diagrams = new TreeSet<String>();
    for (var type : env.diagramTypes()) diagrams.add(type.id().name());
    for (var diagram : diagrams) out.append("diagram,").append(diagram).append(",,,\n");
    return out.toString();
  }

  private static void row(
      StringBuilder out, String kind, String metaclass, String key, PropertyDescriptor p) {
    out.append("property,").append(kind).append(',').append(metaclass).append(',').append(key);
    out.append(',').append(type(p.type())).append(p.upper() == 1 ? "" : "[]").append('\n');
  }

  private static String type(ValueType type) {
    return switch (type) {
      case ValueType.Primitive p -> p.jsonName();
      case ValueType.Enumeration e -> "enum";
      case ValueType.Reference r -> "reference";
      case ValueType.Structure s -> s.name();
    };
  }

  @Test
  void committedInventoryMatchesTheProfile() throws Exception {
    var expected = inventory();
    if (Boolean.getBoolean("architect.updateInventory"))
      Files.writeString(FILE, expected, StandardCharsets.UTF_8);
    assertEquals(expected, Files.readString(FILE, StandardCharsets.UTF_8));
  }

  @Test
  void everyConcreteProfileKindIsListed() {
    ProfileEnvironment env = UmlSamples.environment();
    var concrete = new TreeSet<String>();
    for (var s : env.stereotypes())
      if (!s.isAbstract() && s.id().namespace().equals(NS)) concrete.add(s.id().name());
    assertEquals(concrete, new TreeSet<>(Kinds.ORDER));
  }
}
