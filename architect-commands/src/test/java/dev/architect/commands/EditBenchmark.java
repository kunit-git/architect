package dev.architect.commands;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.*;
import dev.architect.testkit.*;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

/**
 * Opt-in in-memory editing benchmark (docs/performance.md). Not part of the standard suite. Run
 * with:
 *
 * <pre>
 * ./mvnw -pl architect-commands -am test -Djacoco.skip=true -Dtest=EditBenchmark \
 *   -Dsurefire.failIfNoSpecifiedTests=false -Darchitect.benchmark=true
 * </pre>
 *
 * Optional: {@code -Darchitect.benchmark.sizes=1000,10000,100000}. The report is written to {@code
 * architect-commands/target/edit-benchmark.md}. Timings are warm-JVM, command execution through
 * commit (delta, snapshot, index update, structural check), excluding UI and saving.
 */
@EnabledIfSystemProperty(named = "architect.benchmark", matches = "true")
class EditBenchmark {
  static final long SEED = 20261020L;
  static final int WARMUPS = 5;
  static final int ITERATIONS = 30;

  @Test
  void editLatency() throws Exception {
    var report = new StringBuilder("# Edit benchmark results\n\n");
    var runtime = Runtime.getRuntime();
    report.append(
        String.format(
            Locale.ROOT,
            "Java %s (%s), %s %s %s, %d CPUs, max heap %d MiB. Seed %d.%n%n"
                + "Milliseconds as median / p95 / max over %d iterations after %d warmups.%n%n"
                + "| Elements | Open (index + structural validation) | Rename | Move class | Create attribute | Delete class | Duplicate class | Undo |%n"
                + "| --- | --- | --- | --- | --- | --- | --- | --- |%n",
            System.getProperty("java.version"),
            System.getProperty("java.vendor"),
            System.getProperty("os.name"),
            System.getProperty("os.version"),
            System.getProperty("os.arch"),
            runtime.availableProcessors(),
            runtime.maxMemory() >> 20,
            SEED,
            ITERATIONS,
            WARMUPS));
    var sizes = System.getProperty("architect.benchmark.sizes", "1000,10000,100000");
    for (var size : sizes.split(",")) report.append(row(Integer.parseInt(size.trim())));
    var out = Path.of("target", "edit-benchmark.md");
    Files.createDirectories(out.getParent());
    Files.writeString(out, report);
    System.out.println(report);
  }

  private String row(int size) {
    var model = ModelGenerator.generate(size, SEED);
    var open = new ArrayList<Double>();
    ModelEditor editor = null;
    for (int i = 0; i < WARMUPS + ITERATIONS; i++) {
      long start = System.nanoTime();
      editor = new ModelEditor(model, Ids.seeded(SEED + 1 + i), 10_000);
      editor.state().structuralDiagnostics();
      if (i >= WARMUPS) open.add((System.nanoTime() - start) / 1e6);
    }
    var e = editor;
    var classes =
        model.elements().values().stream()
            .filter(x -> x.kind() == ElementKind.CLASS)
            .map(Element::id)
            .sorted()
            .toList();
    var packages =
        model.elements().values().stream()
            .filter(x -> x.kind() == ElementKind.PACKAGE)
            .map(Element::id)
            .sorted()
            .toList();
    // Classes 0..49 are renamed and moved, 50 gains attributes, 51 is duplicated and the last
    // ones are deleted, so every measured command is accepted.
    var rename = measure(i -> e.execute(new Rename(classes.get(i % 50), "R" + i)));
    var move =
        measure(i -> e.execute(Move.to(classes.get(i % 50), packages.get(i % packages.size()))));
    var create =
        measure(
            i -> e.execute(CreateElement.named(ElementKind.ATTRIBUTE, classes.get(50), "a" + i)));
    var delete = measure(i -> e.execute(Delete.of(classes.get(classes.size() - 1 - i))));
    var duplicate = measure(i -> e.execute(new Duplicate(classes.get(51), null)));
    var undo = measure(i -> e.undo().orElseThrow());
    assertEquals(List.of(), e.state().structuralDiagnostics());
    return String.format(
        Locale.ROOT,
        "| %,d | %s | %s | %s | %s | %s | %s | %s |%n",
        model.elements().size(),
        stats(open),
        rename,
        move,
        create,
        delete,
        duplicate,
        undo);
  }

  private static String measure(java.util.function.IntConsumer action) {
    var samples = new ArrayList<Double>();
    for (int i = 0; i < WARMUPS + ITERATIONS; i++) {
      long start = System.nanoTime();
      action.accept(i);
      if (i >= WARMUPS) samples.add((System.nanoTime() - start) / 1e6);
    }
    return stats(samples);
  }

  private static String stats(List<Double> samples) {
    var sorted = samples.stream().sorted().toList();
    double median = sorted.get(sorted.size() / 2);
    double p95 = sorted.get((int) Math.ceil(0.95 * sorted.size()) - 1);
    return String.format(Locale.ROOT, "%.1f / %.1f / %.1f", median, p95, sorted.getLast());
  }
}
