package dev.architect.desktop;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.generic.SetValue;
import dev.architect.model.generic.Value;
import dev.architect.storage.Trace;
import java.lang.management.ManagementFactory;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

/**
 * Opt-in benchmark of a project with several open models that reference each other
 * (PERFORMANCE_PLAN.md phase 0): opening, Find Usages, the Git view, Save, Save All, the disk check
 * after a save, and Review. Each step reports its time, the full model loads it caused by reason,
 * and the live heap after a full GC. Run with:
 *
 * <pre>
 * ./mvnw -pl architect-desktop -am test -Djacoco.skip=true -Dtest=ProjectBenchmark \
 *   -Dsurefire.failIfNoSpecifiedTests=false -Darchitect.benchmark=true
 * </pre>
 *
 * Optional: {@code -Darchitect.benchmark.scale=1.0} multiplies the model sizes, shaped like the
 * reference project (8 models, about 12,000 records at 1.0); {@code
 * -Darchitect.benchmark.iterations=10} and {@code -Darchitect.benchmark.warmups=3}. Writes {@code
 * architect-desktop/target/project-benchmark.md}. Headless; painting is not included.
 */
@EnabledIfSystemProperty(named = "architect.benchmark", matches = "true")
class ProjectBenchmark {
  static final long SEED = 20261122L;
  static final int REFERENCES = 50;
  static final int VIEWS = 10;
  @TempDir Path temp;
  ProfileModelPanel panel;
  final StringBuilder rows = new StringBuilder();
  final StringBuilder heap = new StringBuilder();

  int warmups = Integer.getInteger("architect.benchmark.warmups", 3);
  int iterations = Integer.getInteger("architect.benchmark.iterations", 10);

  @Test
  void projectLatency() throws Exception {
    double scale = Double.parseDouble(System.getProperty("architect.benchmark.scale", "1.0"));
    var sizes =
        Arrays.stream(ProjectFixture.REFERENCE)
            .map(n -> Math.max(20, (int) Math.round(n * scale)))
            .toArray();
    long setup = System.nanoTime();
    var fixture = ProjectFixture.create(temp, sizes, SEED, REFERENCES, VIEWS, true);
    double setupMs = Trace.ms(setup);
    var dialogs = new ScriptedDialogs();
    Edt.run(
        () -> {
          panel = UmlWindows.panel(dialogs);
          panel.projectsOnly = true;
          panel.gitActions().setEnvironment(fixture.repo().environment());
        });
    heap("before opening");

    // Open the project, then each model, cold.
    var open = Trace.Loads.mark();
    long t = System.nanoTime();
    Edt.run(() -> assertTrue(panel.openProject(fixture.root()), dialogs.asked.toString()));
    for (int i = 0; i < sizes.length; i++) {
      int index = i;
      Edt.run(() -> assertTrue(panel.open(fixture.folder(index)), dialogs.asked.toString()));
      if (i == 0 || i == 3) {
        settle();
        heap((i + 1) + " model(s) open");
      }
    }
    double openMs = Trace.ms(t);
    settle();
    row("Open project and all models (cold, once)", String.format("%.0f", openMs), open);
    heap("all models open");

    var models = Edt.call(() -> panel.workspace().models());
    var records = new StringBuilder();
    int total = 0;
    for (var m : models) {
      var s = m.state().snapshot();
      int n = ProjectFixture.records(s);
      total += n;
      records.append(
          String.format(
              Locale.ROOT,
              "| %s | %,d | %,d | %,d | %,d | %,d |%n",
              UmlWindows.name(s, s.modelId()),
              s.items().size(),
              s.diagrams().size(),
              s.nodes().size(),
              s.edges().size(),
              n));
    }

    var hub = fixture.hubClass();
    var hubClasses =
        ProjectFixture.classes(models.getFirst().state().snapshot()).stream()
            .filter(id -> !id.equals(hub))
            .toList();

    // Find Usages of the hub class, used by every other model.
    Edt.run(() -> panel.navigate(hub));
    settle();
    measure("Find Usages (hub class, used by all other models)", i -> panel.showUsages(hub));
    Edt.run(
        () ->
            assertTrue(panel.usages().title().contains("in other models"), panel.usages().title()));

    // The Git view.
    measure("Git view refresh", i -> panel.git().refresh());

    // Save one edit of A1, with every UI refresh it triggers.
    measure(
        "Save one edit (A1, including refresh)",
        i -> {
          var target = hubClasses.get(i % hubClasses.size());
          assertEquals(
              Optional.empty(),
              panel.tryExecute(
                  "Rename", List.of(SetValue.of(target, "name", new Value.Text("Renamed" + i)))));
          assertTrue(panel.save());
        },
        i -> Edt.run(() -> panel.navigate(hub)));
    heap("after saves");

    // Save All with three dirty models (A2, A4, A6).
    var dirty = List.of(1, 3, 5);
    measure(
        "Save All, 3 dirty models (A2, A4, A6)",
        i -> assertTrue(panel.saveAll()),
        i -> {
          for (int m : dirty) {
            var model = models.get(m);
            var root = model.state().snapshot().modelId();
            Edt.run(
                () -> {
                  panel.navigate(root);
                  assertEquals(
                      Optional.empty(),
                      panel.tryExecute(
                          "Rename",
                          List.of(
                              SetValue.of(
                                  root, "name", new Value.Text(model.modelId() + "-" + i)))));
                });
          }
        });

    // The disk check the file watcher runs after each save (here called directly).
    var a1 = models.getFirst();
    measure("Disk check after a save (Session.checkDisk, A1)", i -> a1.session().checkDisk());

    // Review of the largest model against HEAD.
    var largest =
        models.stream()
            .max(Comparator.comparingInt(m -> ProjectFixture.records(m.state().snapshot())))
            .orElseThrow();
    var largestRoot = largest.state().snapshot().modelId();
    var largestName = UmlWindows.name(largest.state().snapshot(), largestRoot);
    Edt.run(() -> panel.navigate(largestRoot));
    settle();
    measure(
        "Review compare with HEAD (" + largestName + ")",
        i -> {
          panel.review().compare();
          assertTrue(panel.review().summary().startsWith("Since HEAD"), panel.review().summary());
        });
    var classes = ProjectFixture.classes(largest.state().snapshot());
    var edit = new ArrayList<Double>();
    var diff = new ArrayList<Double>();
    // With -Darchitect.stats=true, the report breaks the edits down (command stages, refresh).
    Trace.Stats.reset();
    for (int i = 0; i < warmups + iterations; i++) {
      int n = i;
      var times =
          Edt.call(
              () -> {
                long s = System.nanoTime();
                var target = classes.get(n % classes.size());
                assertEquals(
                    Optional.empty(),
                    panel.tryExecute(
                        "Rename",
                        List.of(SetValue.of(target, "name", new Value.Text("Reviewed" + n)))));
                double e = Trace.ms(s);
                s = System.nanoTime();
                assertNotNull(panel.review().diff());
                return new double[] {e, Trace.ms(s)};
              });
      settle();
      if (i >= warmups) {
        edit.add(times[0]);
        diff.add(times[1]);
      }
    }
    row("Edit in " + largestName + " (including refresh)", DesktopBenchmark.stats(edit), null);
    row("Review diff after that edit (" + largestName + ")", DesktopBenchmark.stats(diff), null);
    var editStats = new StringBuilder();
    if (Trace.Stats.ENABLED) AboutInfo.statistics(editStats);
    heap("at the end");
    Edt.run(() -> panel.workspace().close());

    var report = new StringBuilder("# Project benchmark results\n\n");
    report.append(
        String.format(
            Locale.ROOT,
            "Java %s (%s), %s %s, %d CPUs, max heap %d MiB. Seed %d, scale %s. UML profile."
                + " %d models, %,d records; each model but A1 references %d classes of A1 and of"
                + " the previous model and shows %d classes of A1. Project generated and committed"
                + " in %.0f ms.%n%n"
                + "Milliseconds as median / p95 / max over %d iterations after %d warmups, unless"
                + " stated. Model loads are full `GenericReader.load` calls during one iteration (the"
                + " last), by reason, including background validation the step started.%n%n",
            System.getProperty("java.version"),
            System.getProperty("java.vendor"),
            System.getProperty("os.name"),
            System.getProperty("os.arch"),
            Runtime.getRuntime().availableProcessors(),
            Runtime.getRuntime().maxMemory() >> 20,
            SEED,
            scale,
            sizes.length,
            total,
            REFERENCES / 2,
            VIEWS,
            setupMs,
            iterations,
            warmups));
    report.append("| Model | Items | Diagrams | Shapes | Lines | Records |\n");
    report.append("| --- | ---: | ---: | ---: | ---: | ---: |\n");
    report.append(records).append('\n');
    report.append("| Step | Time (ms) | Model loads |\n| --- | ---: | --- |\n");
    report.append(rows).append('\n');
    report.append("| Live heap after a full GC | MiB |\n| --- | ---: |\n");
    report.append(heap);
    if (!editStats.isEmpty())
      report
          .append("\nStatistics of the edits, warmups included:\n\n```\n")
          .append(editStats)
          .append("```\n");
    Files.createDirectories(Path.of("target"));
    Files.writeString(Path.of("target/project-benchmark.md"), report);
    System.out.println(report);
  }

  interface Step {
    void run(int iteration) throws Exception;
  }

  void measure(String name, Step step) throws Exception {
    measure(name, step, i -> {});
  }

  /** Times {@code step} on the EDT; {@code prepare} runs before each iteration, untimed. */
  void measure(String name, Step step, Step prepare) throws Exception {
    var times = new ArrayList<Double>();
    Trace.Loads.Mark last = null;
    for (int i = 0; i < warmups + iterations; i++) {
      prepare.run(i);
      settle();
      int n = i;
      var mark = Trace.Loads.mark();
      double ms =
          Edt.call(
              () -> {
                long s = System.nanoTime();
                step.run(n);
                return Trace.ms(s);
              });
      settle();
      if (i >= warmups) times.add(ms);
      last = mark;
    }
    row(name, DesktopBenchmark.stats(times), last);
  }

  void row(String name, String time, Trace.Loads.Mark loads) {
    rows.append(
        String.format(
            Locale.ROOT, "| %s | %s | %s |%n", name, time, loads == null ? "" : loads.describe()));
  }

  /** Waits for validation the last step started, and for the EDT to drain. */
  void settle() throws Exception {
    Edt.run(() -> panel.problemsPanel().awaitFindings());
    ProblemsPanel.awaitBackground();
    Edt.run(() -> {});
  }

  void heap(String when) {
    for (int i = 0; i < 3; i++) System.gc();
    long used = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed();
    heap.append(String.format(Locale.ROOT, "| %s | %,d |%n", when, used >> 20));
  }
}
