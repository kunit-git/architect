package dev.architect.git;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.*;
import dev.architect.storage.*;
import dev.architect.testkit.*;
import dev.architect.validation.ModelValidator;
import java.lang.management.ManagementFactory;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.Callable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

/**
 * Opt-in storage benchmark (docs/performance.md). Not part of the standard suite. Run with:
 *
 * <pre>
 * ./mvnw -pl architect-git -am test -Djacoco.skip=true -Dtest=StorageBenchmark \
 *   -Dsurefire.failIfNoSpecifiedTests=false -Darchitect.benchmark=true
 * </pre>
 *
 * Optional: {@code -Darchitect.benchmark.sizes=1000,10000,100000}. The report is written to {@code
 * architect-git/target/storage-benchmark.md}. All timings are warm-JVM, warm-OS-cache.
 */
@EnabledIfSystemProperty(named = "architect.benchmark", matches = "true")
class StorageBenchmark {
  static final long SEED = 20261020L;
  @TempDir Path temp;
  final StringBuilder report = new StringBuilder();

  record Stats(List<Double> samples) {
    double median() {
      return percentile(50);
    }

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
      return String.format(Locale.ROOT, "%.1f / %.1f / %.1f", median(), percentile(95), max());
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
    var runtime = ManagementFactory.getRuntimeMXBean();
    report.append("# Storage benchmark results\n\n");
    report.append(
        String.format(
            Locale.ROOT,
            "Java %s (%s), %s %s %s, %d CPUs, max heap %d MiB, GC %s. Seed %d.%n%n",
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

  void run(int size) throws Exception {
    boolean large = size >= 100_000;
    int warmups = large ? 2 : 5;
    int iterations = large ? 10 : 30;
    var snapshot = ModelGenerator.generate(size, SEED);
    var dir = temp.resolve("model-" + size);
    // Fixture setup: plain unflushed writes of the canonical bytes (not a journaled save).
    long start = System.nanoTime();
    for (var entry : DirtyRecords.all(snapshot).entrySet()) {
      var file = ModelLayout.resolve(dir, entry.getKey());
      Files.createDirectories(file.getParent());
      Files.write(file, entry.getValue());
    }
    double rawMs = (System.nanoTime() - start) / 1e6;
    double createMs = -1;
    if (!large) {
      var journaled = temp.resolve("journaled-" + size);
      start = System.nanoTime();
      try (var store = ModelStore.create(journaled, snapshot.modelId(), "Generated")) {
        store.save(snapshot);
      }
      createMs = (System.nanoTime() - start) / 1e6;
      assertTrue(
          DirectoryContents.changedPaths(
                  DirectoryContents.read(dir), DirectoryContents.read(journaled))
              .stream()
              .allMatch(p -> p.startsWith(".git")),
          "journaled and plain writes are identical");
    }
    var files = DirectoryContents.read(dir);
    long bytes = files.values().stream().mapToLong(b -> b.length).sum();
    long directories;
    try (var walk = Files.walk(dir)) {
      directories = walk.filter(Files::isDirectory).count();
    }

    var load = measure(warmups, iterations, () -> ModelReader.load(dir));
    var loaded = ModelReader.load(dir);
    assertTrue(loaded.writable());
    var validate = measure(warmups, iterations, () -> ModelValidator.validate(loaded.snapshot()));
    assertTrue(ModelValidator.validate(loaded.snapshot()).stream().noneMatch(Diagnostic::isError));

    var classes =
        snapshot.elements().values().stream()
            .filter(e -> e instanceof UmlClass)
            .map(Element::id)
            .sorted()
            .toList();
    var packages =
        snapshot.elements().values().stream()
            .filter(e -> e instanceof UmlPackage p && !p.name().equals("Types"))
            .map(Element::id)
            .sorted()
            .toList();
    Stats rename, saveTen;
    int renameFiles, tenFiles, moveFiles, shapeFiles;
    try (var store = ModelStore.open(dir)) {
      var counter = new int[] {0};
      var renameResult = new SaveResult[1];
      rename =
          measure(
              warmups,
              iterations,
              () -> {
                var m = store.snapshot();
                var e = m.elements().get(classes.getFirst());
                renameResult[0] =
                    store.save(
                        m.edit().put(ElementEdits.renamed(e, "Renamed" + counter[0]++)).build());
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
                var b = m.edit();
                int n = counter[0]++;
                for (int i = 0; i < 10; i++)
                  b.put(
                      ElementEdits.renamed(
                          m.elements().get(classes.get(i * 3)), "Batch" + n + "_" + i));
                tenResult[0] = store.save(b.build());
                return null;
              });
      tenFiles = tenResult[0].written().size();
      var m = store.snapshot();
      var moved =
          store.save(
              m.edit()
                  .put(
                      ElementEdits.moved(m.elements().get(packages.getLast()), packages.getFirst()))
                  .build());
      moveFiles = moved.written().size() + moved.deleted().size();
      var node =
          store.snapshot().nodes().values().stream()
              .min(Comparator.comparing(DiagramNode::id))
              .orElseThrow();
      var shape = store.save(store.snapshot().edit().put(node.movedTo(999, 999)).build());
      shapeFiles = shape.written().size() + shape.deleted().size();
    }

    var git = GitRepo.init(dir);
    long gitStart = System.nanoTime();
    git.commitAll("generated");
    double commitMs = (System.nanoTime() - gitStart) / 1e6;
    try (var store = ModelStore.open(dir)) {
      var m = store.snapshot();
      store.save(
          m.edit().put(ElementEdits.renamed(m.elements().get(classes.get(1)), "Status")).build());
    }
    var status = measure(2, 10, () -> git.require("status", "--porcelain"));
    git.require("checkout", "-q", "--", ".");
    git.require("branch", "feature");
    var ids = Ids.seeded(SEED + 1);
    for (var branch : List.of("main", "feature")) {
      git.require("checkout", "-q", branch);
      try (var store = ModelStore.open(dir)) {
        var b = store.snapshot().edit();
        for (int i = 0; i < 10; i++)
          b.put(
              new UmlClass(
                  ids.get(),
                  packages.getFirst(),
                  branch + i,
                  Visibility.PUBLIC,
                  false,
                  "",
                  Extensions.NONE));
        store.save(b.build());
      }
      git.commitAll(branch + " additions");
    }
    git.require("checkout", "-q", "main");
    long mergeStart = System.nanoTime();
    var merge = git.run("merge", "--no-edit", "feature");
    double mergeMs = (System.nanoTime() - mergeStart) / 1e6;
    assertTrue(merge.ok(), merge.output());
    assertTrue(ModelReader.load(dir).writable());

    var counts = new TreeMap<String, Long>();
    snapshot.elements().values().forEach(e -> counts.merge(e.kind().jsonName(), 1L, Long::sum));
    report.append(
        String.format(Locale.ROOT, "## %,d semantic elements%n%n", snapshot.elements().size()));
    report.append(
        String.format(
            Locale.ROOT,
            "Records: %,d elements, %,d diagrams, %,d node views, %,d edge views; %,d files in %,d"
                + " directories; %,.1f MiB (%,d bytes, %.0f bytes/file).%n%n",
            snapshot.elements().size(),
            snapshot.diagrams().size(),
            snapshot.nodes().size(),
            snapshot.edges().size(),
            files.size(),
            directories,
            bytes / 1048576.0,
            bytes,
            (double) bytes / files.size()));
    report.append("Element kinds: ").append(counts).append("\n\n");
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
            "| Load: discover, parse, canonical check (%d+%d) | %s |%n",
            warmups,
            iterations,
            load));
    report.append(
        String.format(
            Locale.ROOT,
            "| Validate loaded snapshot (%d+%d) | %s |%n",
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
