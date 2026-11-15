package dev.architect.profile.uml;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.profiles.ProfileEnvironment;
import dev.architect.testkit.CoverageMap;
import dev.architect.testkit.CoverageMap.Row;
import dev.architect.validation.SnapshotValidator;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;

/**
 * Milestone 4c's generated coverage test (docs/standards/README.md): every metaclass, property,
 * enumeration, literal, primitive, standard-profile stereotype, constraint and query row of the UML
 * inventory ({@code docs/standards/inventory/uml-2.5.1.csv}) has exactly one row in the reviewed
 * coverage map {@code docs/standards/uml-coverage.csv}, and the profile evidence each row names
 * exists in the compiled UML profile. An unmapped row fails the build.
 *
 * <p>Outcomes: {@code implemented} (evidence required), {@code derived} (computed from what the
 * evidence or note names), {@code abstract} (a metaclass without instances), {@code library}
 * (standard library content, milestone 4e), {@code scope} (outside the confirmed scope, with the
 * reason) and {@code open}. Evidence tokens, separated by spaces: {@code S} a stereotype, {@code
 * S.key} a property (inherited ones included), {@code S.key[].field} a structure field, {@code
 * S.key=literal} an enumeration literal, {@code S/role} a containment role, {@code S#role} a
 * connection role, {@code rule:CODE} a declarative constraint, {@code check:CODE} a capability
 * check, {@code generic:CODE} a built-in finding of every profile model, {@code diagram:Type} a
 * diagram type, {@code library:Library/Name} an item of a library of the package (the {@code
 * library} rows of milestone 4e) and {@code notation:Presentation} a presentation (the {@code
 * uml-diagram} rows of milestone 4d, whose visual baselines are {@code UmlVisualBaselineTest}). The
 * number of open rows may only fall: {@link #OPEN} is lowered with each change that maps rows, and
 * 4c's exit is {@code OPEN == 0}.
 */
class UmlCoverageTest {
  static final Path INVENTORY = Path.of("..", "docs", "standards", "inventory", "uml-2.5.1.csv");
  static final Path COVERAGE = Path.of("..", "docs", "standards", "uml-coverage.csv");
  static final Set<String> CONSTRUCTS =
      Set.of(
          "metaclass",
          "property",
          "enumeration",
          "literal",
          "primitive",
          "stereotype",
          "constraint",
          "query",
          "diagram");
  static final Set<String> OUTCOMES =
      Set.of("implemented", "derived", "abstract", "library", "scope", "open");

  /** Rows still open; lower it when rows are mapped, never raise it. */
  static final int OPEN = 0;

  private static final String NS = UmlProfile.ID.toString();

  @Test
  void everyInventoryRowHasOneCoverageRow() throws IOException {
    var inventory = new TreeMap<String, Map<String, String>>();
    for (var r : CoverageMap.Csv.read(INVENTORY))
      if (CONSTRUCTS.contains(r.get("construct"))) inventory.put(r.get("id"), r);
    var coverage = coverage();
    var missing = new TreeSet<>(inventory.keySet());
    missing.removeAll(coverage.keySet());
    var unknown = new TreeSet<>(coverage.keySet());
    unknown.removeAll(inventory.keySet());
    assertEquals(Set.of(), missing, "inventory rows without a coverage row");
    assertEquals(Set.of(), unknown, "coverage rows without an inventory row");
    for (var row : coverage.values()) {
      var construct = inventory.get(row.id()).get("construct");
      if (row.outcome().equals("abstract"))
        assertEquals("metaclass", construct, row.id() + ": only metaclasses are abstract");
    }
  }

  @Test
  void everyCoverageRowIsWellFormedAndItsEvidenceExists() throws IOException {
    var env = UmlSamples.environment();
    var problems = new ArrayList<String>();
    for (var row : coverage().values()) {
      if (!OUTCOMES.contains(row.outcome())) problems.add(row.id() + ": outcome " + row.outcome());
      switch (row.outcome()) {
        case "implemented" -> {
          if (row.evidence().isBlank()) problems.add(row.id() + ": implemented without evidence");
        }
        case "library" -> {
          if (!row.evidence().contains("library:"))
            problems.add(row.id() + ": library without the library item as evidence");
        }
        case "derived", "scope" -> {
          if (row.note().isBlank() && row.evidence().isBlank())
            problems.add(row.id() + ": " + row.outcome() + " without a reason");
        }
        default -> {}
      }
      for (var token : row.evidence().trim().split("\\s+"))
        if (!token.isEmpty()) {
          var why = resolve(env, token);
          if (why != null) problems.add(row.id() + ": " + token + " " + why);
        }
    }
    assertEquals(List.of(), problems);
  }

  @Test
  void theOpenRowsOnlyDecrease() throws IOException {
    var open = coverage().values().stream().filter(r -> r.outcome().equals("open")).count();
    assertEquals(
        OPEN,
        open,
        "update UmlCoverageTest.OPEN to the new number of open rows (it may only fall)");
  }

  static SortedMap<String, Row> coverage() throws IOException {
    return CoverageMap.read(COVERAGE);
  }

  /** Why {@code token} names nothing in the UML profile, or null. */
  static String resolve(ProfileEnvironment env, String token) {
    return CoverageMap.resolve(env, NS, token, SnapshotValidator.CODES);
  }
}
