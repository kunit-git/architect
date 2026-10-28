package dev.architect.profile.uml;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.Bounds;
import dev.architect.model.generic.NodeView;
import dev.architect.model.generic.Value;
import dev.architect.profiles.Finding;
import dev.architect.profiles.model.Snapshot;
import dev.architect.storage.*;
import dev.architect.testkit.*;
import dev.architect.validation.SnapshotValidator;
import java.lang.management.ManagementFactory;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.Callable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

/**
 * Opt-in storage benchmark of format-2 UML models (docs/performance.md), ported from the format-1
 * {@code StorageBenchmark}. Not part of the standard suite. Run with:
 *
 * <pre>
 * ./mvnw -pl architect-profile-uml -am test -Djacoco.skip=true -Dtest=StorageBenchmark \
 *   -Dsurefire.failIfNoSpecifiedTests=false -Darchitect.benchmark=true
 * </pre>
 *
 * Optional: {@code -Darchitect.benchmark.sizes=1000,10000,100000}. The report is written to {@code
 * architect-profile-uml/target/storage-benchmark.md}. All timings are warm-JVM, warm-OS-cache.
 */
@EnabledIfSystemProperty(named = "architect.benchmark", matches = "true")
class StorageBenchmark {
  static final long SEED = 20261020L;
  @TempDir Path temp;
  final StringBuilder report = new StringBuilder();

  record Stats(List<Double> samples) {
    double percentile(double p) {
      var sorted = samples.stream().sorted().toList();
      int index = (int) Math.ceil(p / 100 * sorted.size()) - 1;
      return sorted.get(Math.max(0, Math.min(index, sorted.size() - 1)));
    }

    double max() {
      return samples.stream().mapToDouble(Double::doubleValue).max().orElse(0);
    }

    @Override
    public String toString() {
      return String.format(
          Locale.ROOT, "%.1f / %.1f / %.1f", percentile(50), percentile(95), max());
    }
  }

  static Stats measure(int warmups, int iterations, Callable<?> action) throws Exception {
    for (int i = 0; i < warmups; i++) action.call();
    var samples = new ArrayList<Double>();
    for (int i = 0; i < iterations; i++) {
      long start = System.nanoTime();
      action.call();
      samples.add((System.nanoTime() - start) / 1e6);
    }
    return new Stats(samples);
  }

  @Test
  void benchmark() throws Exception {
    var sizes =
        Arrays.stream(
                System.getProperty("architect.benchmark.sizes", "1000,10000,100000").split(","))
            .map(String::trim)
            .mapToInt(Integer::parseInt)
            .toArray();
    report.append("# Storage benchmark results\n\n");
    report.append(
        String.format(
            Locale.ROOT,
            "Java %s (%s), %s %s %s, %d CPUs, max heap %d MiB, GC %s. Seed %d. UML profile,"
                + " format 2.%n%n",
            System.getProperty("java.version"),
            System.getProperty("java.vendor"),
            System.getProperty("os.name"),
            System.getProperty("os.version"),
            System.getProperty("os.arch"),
            Runtime.getRuntime().availableProcessors(),
            Runtime.getRuntime().maxMemory() >> 20,
            ManagementFactory.getGarbageCollectorMXBeans().stream().map(b -> b.getName()).toList(),
            SEED));
    report.append("Timings are milliseconds as median / p95 / max over the stated iterations.\n\n");
    for (int size : sizes) run(size);
    var out = Path.of("target", "storage-benchmark.md");
    Files.createDirectories(out.getParent());
    Files.writeString(out, report);
    System.out.println(report);
  }

  static Snapshot renamed(Snapshot s, UUID id, String name) {
    return s.edit().put(s.item(id).orElseThrow().with("name", new Value.Text(name))).build();
  }

  void run(int size) throws Exception {
    boolean large = size >= 100_000;
    int warmups = large ? 2 : 5;
    int iterations = large ? 10 : 30;
    var caps = UmlSamples.capabilities();
    var snapshot = UmlGenerator.generate(size, SEED);
    var dir = temp.resolve("model-" + size);
    // Fixture setup: plain unflushed writes of the canonical bytes (not a journaled save).
    long start = System.nanoTime();
    for (var entry : GenericRecords.all(snapshot).entrySet()) {
      var file = ModelLayout.resolve(dir, entry.getKey());
      Files.createDirectories(file.getParent());
      Files.write(file, entry.getValue());
    }
    double rawMs = (System.nanoTime() - start) / 1e6;
    double createMs = -1;
    if (!large) {
      var journaled = temp.resolve("journaled-" + size);
      start = System.nanoTime();
      try (var store = GenericStore.create(journaled, snapshot)) {
        // Created with every record.
      }
      createMs = (System.nanoTime() - start) / 1e6;
      assertTrue(
          DirectoryContents.changedPaths(
                  DirectoryContents.read(dir), DirectoryContents.read(journaled))
              .stream()
              .allMatch(p -> p.startsWith(".git") || p.startsWith(ModelLayout.LOCAL)),
          "journaled and plain writes are identical");
    }
    var files = DirectoryContents.read(dir);
    long bytes = files.values().stream().mapToLong(b -> b.length).sum();
    long directories;
    try (var walk = Files.walk(dir)) {
      directories = walk.filter(Files::isDirectory).count();
    }

    var load = measure(warmups, iterations, () -> GenericReader.load(dir, caps));
    var loaded = GenericReader.load(dir, caps);
    assertTrue(loaded.writable(), loaded.diagnostics().toString());
    var validator = new SnapshotValidator(caps.checks());
    var validate = measure(warmups, iterations, () -> validator.all(loaded.snapshot()));
    var blocking = validator.all(loaded.snapshot()).stream().filter(Finding::blocking).toList();
    assertEquals(List.of(), blocking);

    var classes = EditBenchmark.ids(snapshot, "Class");
    var packages = EditBenchmark.ids(snapshot, "Package");
    Stats rename, saveTen;
    int renameFiles, tenFiles, moveFiles, shapeFiles;
    try (var store = GenericStore.open(dir, caps)) {
      var counter = new int[] {0};
      var renameResult = new SaveResult[1];
      rename =
          measure(
              warmups,
              iterations,
              () -> {
                renameResult[0] =
                    store.save(
                        renamed(store.snapshot(), classes.getFirst(), "Renamed" + counter[0]++));
                return null;
              });
      renameFiles = renameResult[0].written().size() + renameResult[0].deleted().size();
      var tenResult = new SaveResult[1];
      saveTen =
          measure(
              warmups,
              iterations,
              () -> {
                var m = store.snapshot();
                int n = counter[0]++;
                for (int i = 0; i < 10; i++)
                  m = renamed(m, classes.get(i * 3), "Batch" + n + "_" + i);
                tenResult[0] = store.save(m);
                return null;
              });
      tenFiles = tenResult[0].written().size();
      var m = store.snapshot();
      var moved =
          store.save(
              m.edit()
                  .put(
                      m.item(packages.getLast()).orElseThrow().withOwner(packages.getFirst(), null))
                  .build());
      moveFiles = moved.written().size() + moved.deleted().size();
      var node =
          store.snapshot().nodes().values().stream()
              .min(Comparator.comparing(NodeView::id))
              .orElseThrow();
      var shape =
          store.save(
              store.snapshot().edit().put(node.withBounds(Bounds.of(999, 999, 180, 120))).build());
      shapeFiles = shape.written().size() + shape.deleted().size();
    }

    var git = GitRepo.init(dir);
    long gitStart = System.nanoTime();
    git.commitAll("generated");
    double commitMs = (System.nanoTime() - gitStart) / 1e6;
    try (var store = GenericStore.open(dir, caps)) {
      store.save(renamed(store.snapshot(), classes.get(1), "Status"));
    }
    var status = measure(2, 10, () -> git.require("status", "--porcelain"));
    git.require("checkout", "-q", "--", ".");
    git.require("branch", "feature");
    var ids = Ids.seeded(SEED + 1);
    for (var branch : List.of("main", "feature")) {
      git.require("checkout", "-q", branch);
      try (var store = GenericStore.open(dir, caps)) {
        var b = UmlModels.edit(store.snapshot());
        for (int i = 0; i < 10; i++)
          b.add(ids.get(), packages.getFirst(), "Class", "name", branch + i);
        store.save(b.build());
      }
      git.commitAll(branch + " additions");
    }
    git.require("checkout", "-q", "main");
    long mergeStart = System.nanoTime();
    var merge = git.run("merge", "--no-edit", "feature");
    double mergeMs = (System.nanoTime() - mergeStart) / 1e6;
    assertTrue(merge.ok(), merge.output());
    assertTrue(GenericReader.load(dir, caps).writable());

    var counts = new TreeMap<String, Long>();
    snapshot.items().forEach(i -> counts.merge(i.stereotype().name(), 1L, Long::sum));
    report.append(String.format(Locale.ROOT, "## %,d items%n%n", snapshot.items().size()));
    report.append(
        String.format(
            Locale.ROOT,
            "Records: %,d items, %,d diagrams, %,d node views, %,d edge views; %,d files in %,d"
                + " directories (profile copy included); %,.1f MiB (%,d bytes, %.0f bytes/file).%n%n",
            snapshot.items().size(),
            snapshot.diagrams().size(),
            snapshot.nodes().size(),
            snapshot.edges().size(),
            files.size(),
            directories,
            bytes / 1048576.0,
            bytes,
            (double) bytes / files.size()));
    report.append("Item kinds: ").append(counts).append("\n\n");
    report.append("| Measurement | Result |\n| --- | --- |\n");
    report.append(
        String.format(
            Locale.ROOT,
            "| Plain unflushed write of every file (setup, once) | %.0f ms |%n",
            rawMs));
    report.append(
        createMs < 0
            ? "| Journaled, flushed creation of every record | not run at this size |\n"
            : String.format(
                Locale.ROOT,
                "| Journaled, flushed creation of every record (once) | %.0f ms |%n",
                createMs));
    report.append(
        String.format(
            Locale.ROOT,
            "| Load: discover, parse, profile check, canonical check (%d+%d) | %s |%n",
            warmups,
            iterations,
            load));
    report.append(
        String.format(
            Locale.ROOT,
            "| Validate loaded snapshot, all findings (%d+%d) | %s |%n",
            warmups,
            iterations,
            validate));
    report.append(
        String.format(
            Locale.ROOT,
            "| Save one rename, journaled (%d+%d) | %s; %d file |%n",
            warmups,
            iterations,
            rename,
            renameFiles));
    report.append(
        String.format(
            Locale.ROOT,
            "| Save ten renamed classes, journaled (%d+%d) | %s; %d files |%n",
            warmups,
            iterations,
            saveTen,
            tenFiles));
    report.append(
        String.format(
            Locale.ROOT, "| Move a package with 25 classes | %d file changed |%n", moveFiles));
    report.append(
        String.format(Locale.ROOT, "| Move one diagram node | %d file changed |%n", shapeFiles));
    report.append(
        String.format(Locale.ROOT, "| `git add -A` + first commit (once) | %.0f ms |%n", commitMs));
    report.append(
        String.format(
            Locale.ROOT, "| `git status --porcelain` after one save (2+10) | %s |%n", status));
    report.append(
        String.format(
            Locale.ROOT,
            "| `git merge` of 10 + 10 independent additions (once) | %.0f ms, clean |%n%n",
            mergeMs));
  }
}
