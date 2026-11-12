package dev.architect.diagrams.profile;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.diagrams.Colors;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * The fills of the profiles bundled with Architect keep the default text legible: every light fill
 * a node presentation or a profile's {@code defaultFill} sets contrasts with {@link Colors#TEXT} at
 * least 7:1 (WCAG AAA). Dark fills (bars, dots) carry no text.
 */
class BundledFillContrastTest {
  private static final Pattern FILL =
      Pattern.compile("\"(?:fill|defaultFill)\"\\s*:\\s*\"(#[0-9a-f]{6})\"");

  static double contrast(String a, String b) {
    double la = Monochrome.luminance(a), lb = Monochrome.luminance(b);
    return (Math.max(la, lb) + 0.05) / (Math.min(la, lb) + 0.05);
  }

  @Test
  void everyBundledLightFillContrastsWithTheText() throws IOException {
    var root = Path.of("").toAbsolutePath();
    while (!Files.isDirectory(root.resolve("architect-profile-uml"))) root = root.getParent();
    var checked = new TreeMap<String, Set<String>>();
    for (var profile : List.of("uml", "sysml1", "sysml2")) {
      var dir =
          root.resolve(
              "architect-profile-"
                  + profile
                  + "/src/main/resources/dev/architect/profile/"
                  + profile
                  + "/package");
      try (var walk = Files.walk(dir)) {
        for (var file : walk.filter(p -> p.toString().endsWith(".json")).toList()) {
          var m = FILL.matcher(Files.readString(file));
          while (m.find())
            checked
                .computeIfAbsent(m.group(1), k -> new TreeSet<>())
                .add(file.getFileName().toString());
        }
      }
      assertTrue(
          Files.readString(dir.resolve("profile.json")).contains("\"defaultFill\""),
          profile + " sets a default fill");
    }
    assertTrue(checked.size() > 8, "the classifiers have their own colours: " + checked.keySet());
    for (var e : checked.entrySet()) {
      if (Monochrome.luminance(e.getKey()) < 0.18) continue;
      assertTrue(
          contrast(e.getKey(), Colors.TEXT) >= 7,
          e.getKey() + " in " + e.getValue() + " is too dark for the text");
    }
  }
}
