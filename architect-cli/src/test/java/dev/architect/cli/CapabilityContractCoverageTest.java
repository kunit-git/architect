package dev.architect.cli;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.json.JsonValue.JsonObject;
import dev.architect.model.json.JsonValue.JsonString;
import dev.architect.model.json.StrictJson;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * The contract of a capability-backed constraint is its tests (docs/profile-definition.md §9,
 * FIX_ARCH.md P3): a Java check stays at its capability version while it keeps doing what its
 * constraint documents, so every such constraint of a bundled profile must be exercised by a test
 * that names its code. Constraints not yet exercised are listed in {@code
 * uncovered-capability-constraints.txt}; the list may only shrink. A new capability-backed
 * constraint without a test fails here, and so does a listed one that gained a test until it is
 * removed from the list.
 */
class CapabilityContractCoverageTest {
  static final List<String> PROFILES =
      List.of(
          "architect-profile-uml/src/main/resources/dev/architect/profile/uml/package",
          "architect-profile-sysml1/src/main/resources/dev/architect/profile/sysml1/package",
          "architect-profile-kerml/src/main/resources/dev/architect/profile/kerml/package",
          "architect-profile-sysml2/src/main/resources/dev/architect/profile/sysml2/package");

  static final Pattern CODE = Pattern.compile("\"([A-Z][A-Z0-9_]{2,})\"");

  static Path root() {
    return ModuleBoundariesTest.root();
  }

  /** Capability-backed constraint codes of the bundled packages, with their capability. */
  static SortedMap<String, String> capabilityConstraints() throws Exception {
    var out = new TreeMap<String, String>();
    for (var profile : PROFILES) {
      var rules = root().resolve(profile).resolve("rules");
      if (!Files.isDirectory(rules)) continue;
      try (var files = Files.list(rules)) {
        for (var file : files.filter(p -> p.toString().endsWith(".json")).sorted().toList()) {
          var json = (JsonObject) StrictJson.parse(Files.readAllBytes(file));
          if (json.members().get("capability") instanceof JsonString capability
              && json.members().get("code") instanceof JsonString code)
            out.put(code.value(), capability.value());
        }
      }
    }
    return out;
  }

  /** Every code-like string literal of every module's tests. */
  static Set<String> namedInTests() throws IOException {
    var out = new HashSet<String>();
    try (var modules = Files.list(root())) {
      for (var module : modules.filter(Files::isDirectory).sorted().toList()) {
        var tests = module.resolve("src/test/java");
        if (!Files.isDirectory(tests)) continue;
        try (var files = Files.walk(tests)) {
          for (var file : files.filter(p -> p.toString().endsWith(".java")).toList()) {
            var m = CODE.matcher(Files.readString(file));
            while (m.find()) out.add(m.group(1));
          }
        }
      }
    }
    return out;
  }

  static SortedSet<String> listed() throws IOException {
    var out = new TreeSet<String>();
    try (var in =
        CapabilityContractCoverageTest.class.getResourceAsStream(
            "/uncovered-capability-constraints.txt")) {
      for (var line : new String(in.readAllBytes()).split("\n")) {
        var l = line.strip();
        if (!l.isEmpty() && !l.startsWith("#")) out.add(l);
      }
    }
    return out;
  }

  /**
   * Rows {@code code,profile,capability,version} of every capability-backed constraint of the
   * bundled packages, the capability version as the declaring manifest pins it.
   */
  static SortedSet<String> declared() throws Exception {
    var out = new TreeSet<String>();
    for (var profile : PROFILES) {
      var dir = root().resolve(profile);
      var manifest = (JsonObject) StrictJson.parse(Files.readAllBytes(dir.resolve("profile.json")));
      var id = ((JsonString) manifest.members().get("id")).value();
      var versions = new HashMap<String, String>();
      if (manifest.members().get("capabilities")
          instanceof dev.architect.model.json.JsonValue.JsonArray caps)
        for (var c : caps.elements()) {
          var o = (JsonObject) c;
          versions.put(
              ((JsonString) o.members().get("id")).value(),
              ((dev.architect.model.json.JsonValue.JsonNumber) o.members().get("version"))
                  .lexeme());
        }
      var rules = dir.resolve("rules");
      if (!Files.isDirectory(rules)) continue;
      try (var files = Files.list(rules)) {
        for (var file : files.filter(p -> p.toString().endsWith(".json")).sorted().toList()) {
          var json = (JsonObject) StrictJson.parse(Files.readAllBytes(file));
          if (json.members().get("capability") instanceof JsonString capability
              && json.members().get("code") instanceof JsonString code)
            out.add(
                String.join(
                    ",",
                    code.value(),
                    id,
                    capability.value(),
                    versions.getOrDefault(capability.value(), "?")));
        }
      }
    }
    return out;
  }

  /**
   * The Java share stays visible (FIX_ARCH.md P4d): {@code
   * docs/standards/capability-constraints.csv} has one row per capability-backed constraint of a
   * bundled package, with its capability, the version the package pins and why it needs Java. A new
   * one without a row fails, and so does a row whose constraint moved to a rule file or changed
   * capability or version.
   */
  @Test
  void everyCapabilityBackedConstraintSaysWhyItNeedsJava() throws Exception {
    var csv = Files.readAllLines(root().resolve("docs/standards/capability-constraints.csv"));
    assertEquals("code,profile,capability,version,reason", csv.getFirst());
    var rows = new TreeSet<String>();
    for (var line : csv.subList(1, csv.size())) {
      var cells = line.split(",", 5);
      assertEquals(5, cells.length, line);
      var reason = cells[4].replace("\"", "").strip();
      assertTrue(reason.length() >= 20, "a reason that says why: " + line);
      assertTrue(rows.add(String.join(",", cells[0], cells[1], cells[2], cells[3])), line);
    }
    var declared = declared();
    var missing = new TreeSet<>(declared);
    missing.removeAll(rows);
    assertEquals(Set.of(), missing, "capability-backed constraints without a row; add one");
    var stale = new TreeSet<>(rows);
    stale.removeAll(declared);
    assertEquals(Set.of(), stale, "rows of no capability-backed constraint; remove or update them");
  }

  @Test
  void everyCapabilityBackedConstraintIsExercisedByATestOrListed() throws Exception {
    var constraints = capabilityConstraints();
    assertTrue(constraints.size() > 100, "found " + constraints.size());
    var named = namedInTests();
    var uncovered = new TreeSet<String>();
    for (var code : constraints.keySet()) if (!named.contains(code)) uncovered.add(code);
    var listed = listed();
    var untested = new TreeSet<>(uncovered);
    untested.removeAll(listed);
    assertEquals(
        Set.of(),
        untested,
        "capability-backed constraints without a test naming their code; add one");
    var stale = new TreeSet<>(listed);
    stale.removeAll(uncovered);
    assertEquals(
        Set.of(),
        stale,
        "listed as uncovered but now tested (or removed); delete them from"
            + " uncovered-capability-constraints.txt");
  }
}
