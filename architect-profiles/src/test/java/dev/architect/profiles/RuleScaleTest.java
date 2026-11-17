package dev.architect.profiles;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.generic.Item;
import dev.architect.model.generic.StereotypeId;
import dev.architect.model.generic.Value;
import dev.architect.model.generic.Value.*;
import dev.architect.profiles.model.ModelQueries;
import dev.architect.profiles.model.Snapshot;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;

/**
 * The cost of whole-model rule queries as a model grows (FIX_ARCH.md B1, P0a and P1), measured in
 * evaluation steps, never in time. The fixture is the services sample with two test-only rules:
 * every team is on call for at most one service ({@code referrers}), and team names are unique (an
 * item-scoped rule over {@code items}). Before P1 both scanned the whole model for every team, so
 * their cost grew with its size and a large valid model reported {@code RULE_LIMIT_EXCEEDED}.
 *
 * <p>The 20,000 and 40,000 item cases run with {@code -Darchitect.benchmark=true}.
 */
class RuleScaleTest {
  static final String NS = "com.example.services";
  static final StereotypeId TEAM = new StereotypeId(NS, "Team");
  static final StereotypeId SERVICE = new StereotypeId(NS, "Service");

  static final String ON_CALL_RULE =
      """
      {"code": "TEAM_ONE_ONCALL", "category": "semantic", "severity": "error",
       "targets": ["Team"], "rule": {"le": [{"count": {"referrers": "onCall"}}, 1]},
       "message": "{name} is on call for more than one service"}
      """;

  static final String UNIQUE_NAME_RULE =
      """
      {"code": "TEAM_NAME_UNIQUE", "category": "semantic", "severity": "error",
       "targets": ["Team"],
       "rule": {"eq": [{"count": {"select": {"items": "Team"}, "as": "t",
                                  "where": {"eq": [{"prop": "name", "of": {"var": "t"}},
                                                   {"prop": "name"}]}}}, 1]},
       "message": "{name} is used by another team"}
      """;

  /** The same check as {@link #UNIQUE_NAME_RULE} in the model-scoped form of schema 2 (P4a). */
  static final String MODEL_UNIQUE_NAME_RULE =
      """
      {"code": "TEAM_NAME_UNIQUE_MODEL", "category": "semantic", "severity": "error",
       "targets": ["Team"], "scope": "model",
       "modelRule": {"uniqueBy": {"prop": "name"}},
       "message": "{name} is used by another team"}
      """;

  static ProfileEnvironment env;

  static synchronized ProfileEnvironment env() {
    if (env != null) return env;
    var pack = ProfilePackage.of(packageFiles(), false, "scale");
    assertTrue(pack.ok(), pack.problems().toString());
    var loaded = Profiles.compile(pack.profilePackage(), Repository.empty(), Capabilities.none());
    assertTrue(loaded.ok(), loaded.problems().toString());
    return env = loaded.environment();
  }

  /** The services sample on schema 2 with the test rules added. */
  static Map<String, byte[]> packageFiles() {
    var dir = servicesDir();
    var files = new TreeMap<String, byte[]>();
    try (var walk = Files.walk(dir)) {
      for (var p : walk.filter(Files::isRegularFile).toList())
        files.put(dir.relativize(p).toString().replace('\\', '/'), Files.readAllBytes(p));
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    var manifest = new String(files.get(ProfileManifest.FILE), StandardCharsets.UTF_8);
    manifest =
        manifest.replace(
            "\"rules/service-on-call.json\",",
            "\"rules/service-on-call.json\", \"rules/on-call.json\", \"rules/unique-name.json\","
                + " \"rules/model-unique-name.json\",");
    manifest = manifest.replace("\"schemaVersion\": 1", "\"schemaVersion\": 2");
    files.put(ProfileManifest.FILE, manifest.getBytes(StandardCharsets.UTF_8));
    files.put("rules/on-call.json", ON_CALL_RULE.getBytes(StandardCharsets.UTF_8));
    files.put("rules/unique-name.json", UNIQUE_NAME_RULE.getBytes(StandardCharsets.UTF_8));
    files.put(
        "rules/model-unique-name.json", MODEL_UNIQUE_NAME_RULE.getBytes(StandardCharsets.UTF_8));
    return files;
  }

  static Path servicesDir() {
    for (var dir = Path.of("").toAbsolutePath(); dir != null; dir = dir.getParent()) {
      var candidate = dir.resolve("samples").resolve("profiles").resolve("services");
      if (Files.isRegularFile(candidate.resolve(ProfileManifest.FILE))) return candidate;
    }
    throw new IllegalStateException("samples/profiles/services not found");
  }

  static UUID id(String key) {
    return UUID.nameUUIDFromBytes(("scale:" + key).getBytes(StandardCharsets.UTF_8));
  }

  /**
   * {@code teams} teams under the landscape, each owning one service that has it on call; the first
   * {@code duplicates} teams share the name "Duplicate". Deterministic IDs.
   */
  static Snapshot model(int teams, int duplicates) {
    var root = id("model");
    var b = Snapshot.create(root, "Scale", env()).edit();
    for (int i = 0; i < teams; i++) {
      var team = id("team:" + i);
      var name = i < duplicates ? "Duplicate" : "Team " + i;
      b.put(new Item(team, root, TEAM, Map.<String, Value>of("name", new Text(name))));
      b.put(
          new Item(
              id("service:" + i),
              team,
              SERVICE,
              Map.of(
                  "name",
                  new Text("Service " + i),
                  "tier",
                  new Literal("core"),
                  "onCall",
                  new Ref(team))));
    }
    return b.build();
  }

  static Constraint constraint(String code) {
    return env().constraints().stream()
        .filter(c -> code.equals(c.code()))
        .findFirst()
        .orElseThrow();
  }

  /** The steps {@code code} spends for team 0 of {@code model}. */
  static int steps(Snapshot model, String code) {
    var evaluator = new Evaluator(env(), model, ModelQueries.scan(env(), model));
    evaluator.holds(constraint(code).rule(), model.item(id("team:0")).orElseThrow());
    return evaluator.spent();
  }

  static long count(List<Finding> findings, String code) {
    return findings.stream().filter(f -> f.diagnostic().code().equals(code)).count();
  }

  @Test
  void aReferrersRuleCostsTheSameAtAnySize() {
    var small = steps(model(1_000, 0), "TEAM_ONE_ONCALL");
    var large = steps(model(5_000, 0), "TEAM_ONE_ONCALL");
    // Reverting P1 (a scan of the model per evaluated item) makes these grow with the model.
    assertEquals(small, large, "steps per team do not depend on the model's size");
    assertTrue(small < 20, "steps: " + small);
  }

  /**
   * The steps the model-scoped uniqueness pass spends over the whole of {@code model}: one bounded
   * evaluation of its key per team, as {@link Validation} runs it.
   */
  static long modelRuleSteps(Snapshot model) {
    var queries = ModelQueries.scan(env(), model);
    var evaluator = new Evaluator(env(), model, queries);
    var by = constraint("TEAM_NAME_UNIQUE_MODEL").unique().by();
    long total = 0;
    for (var team : queries.extent(TEAM)) {
      evaluator.evaluate(by, team);
      total += evaluator.spent();
    }
    return total;
  }

  @Test
  void theItemScopedItemsRuleIsFlaggedAsScanningTheModel() {
    var warned =
        Profiles.compile(
                ProfilePackage.of(packageFiles(), false, "scale").profilePackage(),
                Repository.empty(),
                Capabilities.none())
            .problems()
            .stream()
            .filter(d -> d.code().equals("RULE_SCANS_MODEL"))
            .map(d -> d.path())
            .toList();
    assertEquals(List.of("com.example.services@1.0.0/rules/unique-name.json#/rule"), warned);
  }

  @Test
  void theModelScopedUniquenessRuleIsLinearInTheExtent() {
    var small = modelRuleSteps(model(1_000, 0));
    var large = modelRuleSteps(model(5_000, 0));
    assertEquals(5 * small, large, "the same steps per team at any size");
  }

  @Test
  void anItemScopedItemsRuleStillGrowsWithTheExtent() {
    // The item-scoped form visits every team; the model-scoped form above replaces it.
    var small = steps(model(1_000, 0), "TEAM_NAME_UNIQUE");
    var large = steps(model(5_000, 0), "TEAM_NAME_UNIQUE");
    assertTrue(large > 4 * small, small + " → " + large);
  }

  @Test
  void validationFindsExactlyTheViolationsAtFiveThousandTeams() {
    var findings = new Validation(env()).check(model(5_000, 3));
    assertEquals(0, count(findings, "RULE_LIMIT_EXCEEDED"));
    assertEquals(0, count(findings, "TEAM_ONE_ONCALL"));
    assertEquals(3, count(findings, "TEAM_NAME_UNIQUE"));
    assertEquals(3, count(findings, "TEAM_NAME_UNIQUE_MODEL"));
  }

  @Test
  void theModelScopedRuleFindsExactlyTheDuplicatesAtFortyThousandTeams() {
    org.junit.jupiter.api.Assumptions.assumeTrue(Boolean.getBoolean("architect.benchmark"));
    var model = model(40_000, 3);
    var findings = new Validation(env()).check(model);
    // The item-scoped TEAM_NAME_UNIQUE exceeds its budget here; the model-scoped form never does.
    assertEquals(
        0,
        findings.stream()
            .filter(f -> f.diagnostic().code().equals("RULE_LIMIT_EXCEEDED"))
            .filter(f -> f.diagnostic().message().startsWith("TEAM_NAME_UNIQUE_MODEL"))
            .count());
    assertEquals(3, count(findings, "TEAM_NAME_UNIQUE_MODEL"));
    assertEquals(40 * modelRuleSteps(model(1_000, 0)), modelRuleSteps(model(40_000, 0)));
  }

  @Test
  void aLargeValidModelReportsNoLimitForItsReferrersRule() {
    org.junit.jupiter.api.Assumptions.assumeTrue(Boolean.getBoolean("architect.benchmark"));
    for (int teams : List.of(20_000, 40_000)) {
      var model = model(teams, 0);
      var queries = ModelQueries.scan(env(), model);
      var evaluator = new Evaluator(env(), model, queries);
      var rule = constraint("TEAM_ONE_ONCALL").rule();
      for (var team : queries.extent(TEAM)) assertTrue(evaluator.holds(rule, team));
      assertEquals(steps(model(1_000, 0), "TEAM_ONE_ONCALL"), steps(model, "TEAM_ONE_ONCALL"));
    }
  }
}
