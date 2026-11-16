package dev.architect.profile.sysml2;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.testkit.CoverageMap;
import dev.architect.validation.SnapshotValidator;
import java.io.IOException;
import java.nio.file.Path;
import java.util.*;
import org.junit.jupiter.api.Test;

/**
 * SV2-14: every row of the KerML 1.0 and SysML 2.0 inventories ({@code
 * docs/standards/inventory/kerml-1.0.csv}, {@code sysml-2.0.csv}) has exactly one row in the
 * reviewed coverage maps {@code docs/standards/kerml-coverage.csv} and {@code sysml-coverage.csv},
 * and the evidence each row names exists in the compiled profiles: KerML rows in {@code
 * org.architect.kerml}, SysML rows in {@code org.architect.sysml2} or the KerML profile it is built
 * on (ADR 0018).
 *
 * <p>Outcomes: {@code implemented} (evidence required: the construct and its constraint are
 * enforced as the standard states), {@code partial} (represented, with the missing part in the
 * note), {@code derived} (computed, not stored), {@code folded} (represented by another construct
 * with a reversible mapping, named by the evidence or the note), {@code abstract} (a metaclass
 * without instances), {@code library} (standard library content), {@code scope} (outside the
 * product scope, with the reason) and {@code open}. The numbers of open rows may only fall: lower
 * {@link #OPEN_KERML} and {@link #OPEN_SYSML} with each change that maps rows.
 */
class Sysml2CoverageTest {
  static final String KERML = dev.architect.profile.kerml.KermlProfile.NS;
  static final Path INVENTORIES = Path.of("..", "docs", "standards", "inventory");
  static final Path STANDARDS = Path.of("..", "docs", "standards");
  static final Set<String> OUTCOMES =
      Set.of("implemented", "partial", "derived", "folded", "abstract", "library", "scope", "open");

  /** KerML rows still open; lower it when rows are mapped, never raise it. */
  static final int OPEN_KERML = 493;

  /** SysML rows still open; lower it when rows are mapped, never raise it. */
  static final int OPEN_SYSML = 416;

  record Map(String inventory, String coverage, int open) {}

  static final List<Map> MAPS =
      List.of(
          new Map("kerml-1.0.csv", "kerml-coverage.csv", OPEN_KERML),
          new Map("sysml-2.0.csv", "sysml-coverage.csv", OPEN_SYSML));

  @Test
  void everyInventoryRowHasOneCoverageRow() throws IOException {
    for (var m : MAPS) {
      var inventory = new TreeMap<String, java.util.Map<String, String>>();
      for (var r : CoverageMap.Csv.read(INVENTORIES.resolve(m.inventory())))
        inventory.put(r.get("id"), r);
      var coverage = CoverageMap.read(STANDARDS.resolve(m.coverage()));
      var missing = new TreeSet<>(inventory.keySet());
      missing.removeAll(coverage.keySet());
      var unknown = new TreeSet<>(coverage.keySet());
      unknown.removeAll(inventory.keySet());
      assertEquals(Set.of(), missing, m.coverage() + ": inventory rows without a coverage row");
      assertEquals(Set.of(), unknown, m.coverage() + ": coverage rows without an inventory row");
      for (var row : coverage.values())
        if (row.outcome().equals("abstract"))
          assertEquals(
              "metaclass",
              inventory.get(row.id()).get("construct"),
              row.id() + ": only metaclasses are abstract");
    }
  }

  @Test
  void everyCoverageRowIsWellFormedAndItsEvidenceExists() throws IOException {
    var env = Sysml2Environments.sysml();
    var problems = new ArrayList<String>();
    for (var m : MAPS)
      for (var row : CoverageMap.read(STANDARDS.resolve(m.coverage())).values()) {
        if (!OUTCOMES.contains(row.outcome()))
          problems.add(row.id() + ": outcome " + row.outcome());
        switch (row.outcome()) {
          case "implemented", "derived" -> {
            if (row.evidence().isBlank())
              problems.add(row.id() + ": " + row.outcome() + " without evidence");
          }
          case "partial", "folded", "scope" -> {
            if (row.note().isBlank() && row.evidence().isBlank())
              problems.add(row.id() + ": " + row.outcome() + " without a reason");
          }
          default -> {}
        }
        for (var token : row.evidence().trim().split("\\s+"))
          if (!token.isEmpty()) {
            // KerML rows name the KerML profile's evidence; SysML rows the SysML one's, which
            // includes what it inherits from KerML.
            var ns = m.coverage().startsWith("kerml") ? KERML : Sysml2Profile.NS;
            var why = CoverageMap.resolve(env, ns, token, SnapshotValidator.CODES);
            if (why != null && !ns.equals(KERML))
              why = CoverageMap.resolve(env, KERML, token, SnapshotValidator.CODES);
            if (why != null) problems.add(row.id() + ": " + token + " " + why);
          }
      }
    assertEquals(List.of(), problems);
  }

  @Test
  void theOpenRowsOnlyDecrease() throws IOException {
    for (var m : MAPS) {
      var open =
          CoverageMap.read(STANDARDS.resolve(m.coverage())).values().stream()
              .filter(r -> r.outcome().equals("open"))
              .count();
      assertEquals(
          m.open(),
          open,
          m.coverage()
              + ": update Sysml2CoverageTest to the new number of open rows (it may only"
              + " fall)");
    }
  }
}
