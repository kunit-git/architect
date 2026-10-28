package dev.architect.desktop;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.generic.MoveItem;
import dev.architect.commands.generic.SetValue;
import dev.architect.model.generic.Value;
import dev.architect.profile.uml.UmlGenerator;
import dev.architect.profile.uml.UmlSamples;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

/**
 * Opt-in desktop latency benchmark (docs/performance.md), ported to the profile window: opening a
 * UML model and tree/property edits including every UI refresh they trigger (tree, properties,
 * problems). Run with:
 *
 * <pre>
 * ./mvnw -pl architect-desktop -am test -Djacoco.skip=true -Dtest=DesktopBenchmark \
 *   -Dsurefire.failIfNoSpecifiedTests=false -Darchitect.benchmark=true
 * </pre>
 *
 * Optional: {@code -Darchitect.benchmark.sizes=1000,10000}. Writes {@code
 * architect-desktop/target/desktop-benchmark.md}. Headless; painting is not included.
 */
@EnabledIfSystemProperty(named = "architect.benchmark", matches = "true")
class DesktopBenchmark {
  static final long SEED = 20261020L;
  static final int WARMUPS = 5;
  static final int ITERATIONS = 30;
  @TempDir Path temp;

  @Test
  void desktopLatency() throws Exception {
    var report = new StringBuilder("# Desktop benchmark results\n\n");
    report.append(
        String.format(
            Locale.ROOT,
            "Java %s, %s %s, %d CPUs. Seed %d. UML profile. Milliseconds as median / p95 / max"
                + " over %d iterations after %d warmups (open: one cold run).%n%n"
                + "| Items | Open in window | Rename (property form) | Move (tree) | Undo |%n"
                + "| ---: | ---: | ---: | ---: | ---: |%n",
            System.getProperty("java.version"),
            System.getProperty("os.name"),
            System.getProperty("os.arch"),
            Runtime.getRuntime().availableProcessors(),
            SEED,
            ITERATIONS,
            WARMUPS));
    for (var size : System.getProperty("architect.benchmark.sizes", "1000,10000").split(",")) {
      int n = Integer.parseInt(size.strip());
      var snapshot = UmlGenerator.generate(n, SEED);
      var dir = UmlSamples.write(temp.resolve("m" + n), snapshot);
      var classes = ids(snapshot, "Class");
      var packages = ids(snapshot, "Package");
      var row = new String[4];
      var panel = Edt.call(() -> UmlWindows.panel(new ScriptedDialogs()));
      Edt.run(
          () -> {
            long start = System.nanoTime();
            assertTrue(panel.open(dir));
            row[0] = String.format(Locale.ROOT, "%.0f", (System.nanoTime() - start) / 1e6);
            var target = classes.getFirst();
            panel.navigate(target);
            var rename = new ArrayList<Double>();
            var move = new ArrayList<Double>();
            var undo = new ArrayList<Double>();
            for (int i = 0; i < WARMUPS + ITERATIONS; i++) {
              long t = System.nanoTime();
              var name = SetValue.of(target, "name", new Value.Text("Renamed" + i));
              assertEquals(Optional.empty(), panel.tryExecute("Rename", List.of(name)));
              double r = (System.nanoTime() - t) / 1e6;
              t = System.nanoTime();
              var owner = panel.workspace().state().snapshot().item(target).orElseThrow().ownerId();
              var destination =
                  packages.stream().filter(p -> !p.equals(owner)).findFirst().orElseThrow();
              assertEquals(
                  Optional.empty(),
                  panel.tryExecute("Move", List.of(new MoveItem(target, destination))));
              double m = (System.nanoTime() - t) / 1e6;
              t = System.nanoTime();
              panel.action("undo").actionPerformed(null);
              double u = (System.nanoTime() - t) / 1e6;
              if (i >= WARMUPS) {
                rename.add(r);
                move.add(m);
                undo.add(u);
              }
            }
            row[1] = stats(rename);
            row[2] = stats(move);
            row[3] = stats(undo);
          });
      Edt.run(() -> panel.workspace().close());
      report.append(
          String.format(
              Locale.ROOT, "| %,d | %s | %s | %s | %s |%n", n, row[0], row[1], row[2], row[3]));
    }
    Files.createDirectories(Path.of("target"));
    Files.writeString(Path.of("target/desktop-benchmark.md"), report);
    System.out.println(report);
  }

  /** Items of one UML kind, by ID, without the Types package. */
  static List<UUID> ids(dev.architect.profiles.model.Snapshot s, String kind) {
    return s.items().stream()
        .filter(i -> i.stereotype().name().equals(kind))
        .filter(i -> !new Value.Text("Types").equals(i.get("name").orElse(null)))
        .map(i -> i.id())
        .sorted()
        .toList();
  }

  static String stats(List<Double> values) {
    var sorted = values.stream().sorted().toList();
    return String.format(
        Locale.ROOT,
        "%.1f / %.1f / %.1f",
        sorted.get(sorted.size() / 2),
        sorted.get((int) Math.ceil(sorted.size() * 0.95) - 1),
        sorted.getLast());
  }
}
