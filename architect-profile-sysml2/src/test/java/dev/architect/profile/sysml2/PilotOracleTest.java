package dev.architect.profile.sysml2;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.CommandException;
import dev.architect.commands.generic.Editor;
import dev.architect.commands.generic.ImportItems;
import dev.architect.model.Severity;
import dev.architect.model.generic.Item;
import dev.architect.model.generic.ItemLookup;
import dev.architect.model.generic.Value;
import dev.architect.profile.kerml.mapping.StableIds;
import dev.architect.profile.kerml.mapping.TextReader;
import dev.architect.profile.kerml.semantics.Kerml;
import dev.architect.profile.kerml.syntax.Ast.Span;
import dev.architect.profile.kerml.syntax.Dialect;
import dev.architect.profile.kerml.syntax.Parser;
import dev.architect.profile.kerml.syntax.Printer;
import dev.architect.profiles.model.Snapshot;
import dev.architect.testkit.Ids;
import dev.architect.validation.SnapshotValidator;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

/**
 * The Pilot oracle suite (ADR 0018 §8, phase 8): the shared fixtures, read by the SysML v2 Pilot
 * Implementation (scripts/sysml-study/Oracle.java, in its own JVM) and by Architect, compared on
 * name resolution (each declared typing and specialization, by qualified names) and on the lines
 * that have errors. The differences found are recorded in {@code oracle/pilot-differences.txt}; the
 * test fails when they change, so each new difference is looked at and each fixed one is removed.
 *
 * <p>The Pilot is a test-only download ({@code python3 -I scripts/pilot.py fetch}, checksum-pinned,
 * never shipped). Without it the test is skipped, unless {@code -Darchitect.oracle.required=true}
 * (CI). {@code -Darchitect.updateOracle=true} rewrites the differences file.
 */
class PilotOracleTest {
  static final String JAR = "jupyter-sysml-kernel-0.59.0-all.jar";
  static final Path DIFFERENCES = Path.of("src/test/resources/oracle/pilot-differences.txt");

  static Path root() {
    var dir = Path.of("").toAbsolutePath();
    while (dir != null && !Files.exists(dir.resolve("scripts/sysml-study/Oracle.java")))
      dir = dir.getParent();
    return dir;
  }

  @Test
  void architectAndThePilotAgreeOnTheFixturesBarTheRecordedDifferences() throws Exception {
    var root = root();
    assertNotNull(root, "no repository root");
    var pilot = root.resolve("target/pilot");
    boolean present = Files.isRegularFile(pilot.resolve(JAR));
    if (Boolean.getBoolean("architect.oracle.required"))
      assertTrue(present, "the Pilot is missing: python3 -I scripts/pilot.py fetch");
    Assumptions.assumeTrue(present, "no Pilot download (python3 -I scripts/pilot.py fetch)");

    var fixtures = new ArrayList<Path>();
    try (var files = Files.list(root.resolve("scripts/sysml-study/fixtures"))) {
      files.filter(f -> f.toString().endsWith(".sysml")).sorted().forEach(fixtures::add);
    }
    var example = root.resolve("target/standards/SysML-2.0/ptc-25-04-31.sysml");
    if (Files.isRegularFile(example)) fixtures.add(example);

    var pilotFacts = pilot(root, pilot, fixtures);
    var differences = new ArrayList<String>();
    for (var fixture : fixtures) {
      var name = fixture.getFileName().toString();
      var ours = architect(Files.readString(fixture, StandardCharsets.UTF_8));
      var theirs = pilotFacts.getOrDefault(name, new TreeSet<>());
      for (var f : theirs) if (!ours.contains(f)) differences.add(name + "\tpilot only\t" + f);
      for (var f : ours) if (!theirs.contains(f)) differences.add(name + "\tarchitect only\t" + f);
    }
    var text =
        "# Differences between Architect and the SysML v2 Pilot Implementation 2026-04 on the\n"
            + "# shared fixtures (PilotOracleTest). Written with -Darchitect.updateOracle=true;\n"
            + "# review each change. See docs/standards/README.md, Pilot oracle.\n"
            + String.join("\n", differences)
            + "\n";
    if (Boolean.getBoolean("architect.updateOracle")) {
      Files.createDirectories(DIFFERENCES.getParent());
      Files.writeString(DIFFERENCES, text, StandardCharsets.UTF_8);
    }
    assertEquals(
        Files.exists(DIFFERENCES) ? Files.readString(DIFFERENCES, StandardCharsets.UTF_8) : "",
        text,
        "the differences changed: review them, then rerun with -Darchitect.updateOracle=true");
  }

  /** The oracle's facts by fixture file name, from a run in its own JVM. */
  static Map<String, SortedSet<String>> pilot(Path root, Path pilot, List<Path> fixtures)
      throws IOException, InterruptedException {
    var java = ProcessHandle.current().info().command().orElse("java");
    var command = new ArrayList<String>();
    command.addAll(
        List.of(
            java,
            "-Djava.awt.headless=true",
            "-cp",
            pilot.resolve(JAR).toString(),
            root.resolve("scripts/sysml-study/Oracle.java").toString(),
            pilot.resolve("sysml.library").toAbsolutePath() + "/"));
    for (var f : fixtures) command.add(f.toAbsolutePath().toString());
    var process =
        new ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.DISCARD).start();
    var out = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    assertEquals(0, process.waitFor(), out);
    var facts = new TreeMap<String, SortedSet<String>>();
    SortedSet<String> current = null;
    for (var line : out.split("\n")) {
      if (line.startsWith("fixture ")) {
        current = new TreeSet<>();
        facts.put(line.substring("fixture ".length()), current);
      } else if (current != null
          && (line.startsWith("error ") || line.startsWith("type ") || line.startsWith("general ")))
        current.add(line);
    }
    return facts;
  }

  /** Architect's facts for a fixture, in the oracle's form. */
  static SortedSet<String> architect(String text) {
    var facts = new TreeSet<String>();
    var parsed = Parser.parse(text, Dialect.SYSML);
    for (var d : parsed.diagnostics()) facts.add("error " + line(text, d.span()));
    if (!parsed.diagnostics().isEmpty()) return facts;
    var env = Sysml2Environments.sysml();
    var read =
        TextReader.read(
            env,
            Sysml2Language.SYSML,
            ItemLookup.of(List.of()),
            List.of(new TextReader.Source("fixture", parsed.root(), Dialect.SYSML)),
            "",
            key -> StableIds.of("Oracle", key));
    for (var p : read.problems()) facts.add("error " + line(text, p.span()));
    var ids = Ids.seeded(5);
    var editor = new Editor(Snapshot.create(ids.get(), "Oracle", env), ids, 10, Map.of());
    var rootId = editor.state().snapshot().modelId();
    var items = new ArrayList<Item>();
    for (var i : read.items())
      items.add(
          i.ownerId() != null
              ? i
              : new Item(
                  i.id(), rootId, null, i.order(), i.stereotype(), i.values(), i.extensions()));
    try {
      editor.execute(new ImportItems("fixture", items));
    } catch (CommandException e) {
      for (var d : e.problems())
        for (var id : d.ids()) {
          var span = read.spans().get(id);
          if (span != null) facts.add("error " + line(text, span));
        }
      return facts;
    }
    var snapshot = editor.state().snapshot();
    for (var f : new SnapshotValidator().all(snapshot))
      if (f.diagnostic().severity() == Severity.ERROR)
        for (var id : f.diagnostic().ids()) {
          var span = read.spans().get(id);
          if (span != null) facts.add("error " + line(text, span));
        }
    var kerml = Kerml.cached(env, snapshot);
    synchronized (kerml) {
      for (var item : snapshot.items()) {
        var name = qualified(kerml, item.id());
        if (name == null) continue;
        // A conjugated port is typed by its definition's conjugate ('~P', owned by P) there.
        boolean conjugated = item.values().get("isConjugated") instanceof Value.Bool b && b.value();
        for (var t : refs(item, "types"))
          Optional.ofNullable(qualified(kerml, t))
              .map(q -> conjugated ? q + "::'~" + kerml.effectiveName(t) + "'" : q)
              .ifPresent(q -> facts.add("type " + name + " : " + q));
        // Subsettings, and the references reference statements fold ('perform a' references a).
        var keys = new ArrayList<>(List.of("subsets", "redefines", "references", "crosses"));
        keys.addAll(new TreeSet<>(Sysml2Language.SYSML.heads().values()));
        // An assignment's target, and a transition's (the same key), are not specializations.
        keys.remove("target");
        for (var key : keys)
          for (var g : refs(item, key))
            Optional.ofNullable(qualified(kerml, g))
                .ifPresent(q -> facts.add("general " + name + " :> " + q));
        // A connector's named ends, which reference what they connect.
        if (item.values().get("ends") instanceof Value.Many ends)
          for (var e : ends.values())
            if (e instanceof Value.Struct end
                && end.fields().get("name") instanceof Value.Text endName
                && end.fields().get("chain") instanceof Value.Many chain
                && chain.values().size() == 1
                && chain.values().getFirst() instanceof Value.Ref r)
              Optional.ofNullable(qualified(kerml, r.target()))
                  .ifPresent(
                      q ->
                          facts.add(
                              "general " + name + "::" + quote(endName.value()) + " :> " + q));
        for (var c : snapshot.children(item.id()))
          if (kerml.isA(c, "Specialization") && refs(c, "specific").contains(item.id()))
            for (var g : refs(c, "general"))
              Optional.ofNullable(qualified(kerml, g))
                  .ifPresent(q -> facts.add("general " + name + " :> " + q));
      }
    }
    return facts;
  }

  /**
   * The qualified name as the Pilot writes it: names quoted only when they are not basic names (a
   * keyword such as {@code derived} is not quoted); none for an anonymous feature chain, which has
   * no qualified name there.
   */
  static String qualified(Kerml kerml, UUID id) {
    if (kerml.item(id).map(i -> kerml.isA(i, "ChainFeature")).orElse(false)) return null;
    var q = kerml.qualifiedName(id);
    if (q == null || q.isEmpty()) return null;
    var parts = new ArrayList<String>();
    for (var p : q.split("::")) parts.add(quote(p));
    return String.join("::", parts);
  }

  static String quote(String name) {
    return name.matches("[A-Za-z_][A-Za-z0-9_]*") ? name : Printer.name(name, Dialect.SYSML);
  }

  static List<UUID> refs(Item item, String key) {
    var out = new ArrayList<UUID>();
    var v = item.values().get(key);
    if (v instanceof Value.Ref r) out.add(r.target());
    else if (v instanceof Value.Many m)
      for (var x : m.values()) if (x instanceof Value.Ref r) out.add(r.target());
    return out;
  }

  static int line(String text, Span span) {
    if (span == null) return 0;
    int line = 1;
    for (int i = 0; i < Math.min(span.start(), text.length()); i++)
      if (text.charAt(i) == '\n') line++;
    return line;
  }
}
