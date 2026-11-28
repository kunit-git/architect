package dev.architect.desktop;

import dev.architect.profiles.model.Names;
import dev.architect.profiles.model.Snapshot;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Properties;

/**
 * The text of Help ▸ About: product version and build, the window's project and the statistics of
 * each of its open models, the projects of the other windows, and the Java runtime's memory use.
 *
 * <p>The build time comes from {@code build.properties}, which Maven filters with the time the
 * build ran. The reproducibility check (requirement P0-11) pins it so rebuilds compare equal.
 */
final class AboutInfo {
  private AboutInfo() {}

  static final String PRODUCT = "Architect";
  private static final String PROPERTIES = "build.properties";
  private static final DateTimeFormatter TIME =
      DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss z", Locale.ROOT);

  /**
   * What a window has open: its project (null for a standalone model or an empty window), its open
   * models in opening order, the active one among them (null when none is open) and the IDs of the
   * open models with unsaved changes.
   */
  record Window(
      dev.architect.project.Project project,
      List<Snapshot> models,
      Snapshot active,
      java.util.Set<java.util.UUID> unsaved) {
    Window {
      models = List.copyOf(models);
      unsaved = java.util.Set.copyOf(unsaved);
    }

    Window(dev.architect.project.Project project, List<Snapshot> models, Snapshot active) {
      this(project, models, active, java.util.Set.of());
    }

    /** One line naming what the window has open, for the other windows' About. */
    String summary() {
      var open = models.size() == 1 ? "1 model open" : models.size() + " models open";
      if (project != null) return "Project " + project.name() + " · " + open;
      if (active != null) return "Model " + modelName(active);
      return "No model open";
    }
  }

  /** The report for one model, or none when {@code snapshot} is null. */
  static String text(Snapshot snapshot) {
    return text(
        new Window(null, snapshot == null ? List.of() : List.of(snapshot), snapshot), List.of());
  }

  /** The whole report for {@code window}, listing what the {@code others} have open. */
  static String text(Window window, List<Window> others) {
    var out = new StringBuilder();
    product(out);
    out.append('\n');
    if (window.project() != null) {
      var p = window.project();
      out.append("Project: ").append(p.name()).append('\n');
      out.append("Folder: ").append(p.root()).append('\n');
      out.append("Models: ")
          .append(count(p.models().size()))
          .append(", open: ")
          .append(count(window.models().size()))
          .append('\n');
      if (!window.models().isEmpty()) {
        out.append('\n');
        table(out, window);
      }
    } else {
      model(out, window.active());
    }
    if (!others.isEmpty()) {
      out.append('\n').append("Other windows:\n");
      for (var o : others) out.append("  ").append(o.summary()).append('\n');
    }
    out.append('\n');
    memory(out, Runtime.getRuntime());
    out.append('\n');
    statistics(out);
    return out.toString();
  }

  /**
   * The performance statistics (PERFORMANCE_PLAN.md), or how to turn them on. With them on, a full
   * garbage collection gives the live heap first, so the figure is comparable between runs.
   */
  static void statistics(StringBuilder out) {
    if (!dev.architect.storage.Trace.Stats.ENABLED) {
      out.append(
          "Performance statistics: off. Start Architect with -Darchitect.stats=true (or the"
              + " environment variable ARCHITECT_STATS=1) to collect them here.\n");
      return;
    }
    var runtime = Runtime.getRuntime();
    System.gc();
    out.append("Live heap after a full GC: ")
        .append(bytes(runtime.totalMemory() - runtime.freeMemory()))
        .append('\n');
    out.append("Java: ")
        .append(System.getProperty("java.vendor", ""))
        .append(' ')
        .append(System.getProperty("java.runtime.version", ""))
        .append(" · ")
        .append(System.getProperty("os.name", ""))
        .append(' ')
        .append(System.getProperty("os.version", ""))
        .append(' ')
        .append(System.getProperty("os.arch", ""))
        .append('\n');
    out.append("Git processes started: ")
        .append(count(dev.architect.git.Git.processes()))
        .append(" (since launch)\n");
    out.append('\n');
    out.append("Performance statistics since ")
        .append(format(Instant.ofEpochMilli(dev.architect.storage.Trace.Stats.since())))
        .append(" (Help ▸ Reset Performance Statistics starts again):\n");
    var summary = dev.architect.storage.Trace.Stats.summary();
    if (summary.isEmpty()) {
      out.append("  nothing recorded yet\n");
      return;
    }
    var rows = new ArrayList<List<String>>();
    rows.add(List.of("Operation", "Count", "Median ms", "p95 ms", "Max ms", "Total s", "Loads"));
    summary.forEach(
        (name, s) ->
            rows.add(
                List.of(
                    name,
                    count(s.count()),
                    String.format(Locale.ROOT, "%.1f", s.medianMs()),
                    String.format(Locale.ROOT, "%.1f", s.p95Ms()),
                    String.format(Locale.ROOT, "%.1f", s.maxMs()),
                    String.format(Locale.ROOT, "%.2f", s.totalMs() / 1000),
                    count(s.loads()))));
    columns(out, rows, 1);
    out.append(
        "Median and p95 are over the last 1,000 runs of each operation; loads are full model reads"
            + " that started while it ran, on any thread.\n");
  }

  /** {@code rows} as aligned columns, the first {@code left} of them left-aligned. */
  private static void columns(StringBuilder out, List<List<String>> rows, int left) {
    var widths = new int[rows.getFirst().size()];
    for (var row : rows)
      for (int i = 0; i < widths.length; i++) widths[i] = Math.max(widths[i], row.get(i).length());
    for (int r = 0; r < rows.size(); r++) {
      var row = rows.get(r);
      var line = new StringBuilder("  ");
      for (int i = 0; i < widths.length; i++) {
        if (i > 0) line.append("  ");
        var pad = " ".repeat(widths[i] - row.get(i).length());
        if (i < left) line.append(row.get(i)).append(pad);
        else line.append(pad).append(row.get(i));
      }
      out.append(line.toString().stripTrailing()).append('\n');
      if (r == 0) {
        int width = 2 * widths.length;
        for (int w : widths) width += w;
        out.append("  ").append("-".repeat(width - 2)).append('\n');
      }
    }
  }

  static String version() {
    return build().getProperty("version", "development");
  }

  /**
   * When the build ran, recorded in the jar by Maven; empty for a reproducible build, which pins
   * the value ({@code -Darchitect.buildTime=reproducible}) so rebuilds stay byte-identical.
   */
  static Optional<Instant> buildTime() {
    var value = build().getProperty("buildTime");
    if (value == null) return Optional.empty();
    try {
      return Optional.of(Instant.parse(value.strip()));
    } catch (DateTimeParseException e) {
      return Optional.empty();
    }
  }

  /** A label and its value, for the About dialog's forms. */
  record Fact(String label, String value) {}

  /** The product and the platform it runs on. */
  static List<Fact> productFacts() {
    return List.of(
        new Fact("Version", version()),
        new Fact(
            "Built",
            buildTime().map(AboutInfo::format).orElse("not recorded (reproducible build)")),
        new Fact(
            "Java runtime",
            System.getProperty("java.runtime.version", System.getProperty("java.version"))),
        new Fact(
            "Java VM",
            System.getProperty("java.vm.name", "unknown VM")
                + " ("
                + System.getProperty("java.vendor", "unknown vendor")
                + ")"),
        new Fact(
            "Operating system",
            System.getProperty("os.name")
                + " "
                + System.getProperty("os.version")
                + " ("
                + System.getProperty("os.arch")
                + ")"));
  }

  /** The Java runtime's memory and processors, and the Git processes started. */
  static List<Fact> systemFacts(Runtime runtime) {
    long total = runtime.totalMemory();
    long max = runtime.maxMemory();
    return List.of(
        new Fact("Memory used", bytes(total - runtime.freeMemory())),
        new Fact("Memory reserved", bytes(total)),
        new Fact("Memory limit", max == Long.MAX_VALUE ? "unlimited" : bytes(max)),
        new Fact("Processors", Integer.toString(runtime.availableProcessors())),
        new Fact(
            "Git processes started", count(dev.architect.git.Git.processes()) + " since launch"));
  }

  /** The performance statistics, or how to turn them on ({@link #statistics}). */
  static String statisticsText() {
    var out = new StringBuilder();
    statistics(out);
    return out.toString();
  }

  /** The dialog heading: product, version and build time, so they are visible without scrolling. */
  static String heading() {
    return PRODUCT + " " + version() + " · " + built();
  }

  private static String built() {
    return buildTime().map(t -> "built " + format(t)).orElse("build time not recorded");
  }

  private static void product(StringBuilder out) {
    out.append(PRODUCT).append(' ').append(version()).append('\n');
    out.append("Built: ")
        .append(buildTime().map(AboutInfo::format).orElse("not recorded (reproducible build)"))
        .append('\n');
    out.append("Java: ")
        .append(System.getProperty("java.runtime.version", System.getProperty("java.version")))
        .append(" (")
        .append(System.getProperty("java.vm.name", "unknown VM"))
        .append(", ")
        .append(System.getProperty("java.vendor", "unknown vendor"))
        .append(")\n");
    out.append("Operating system: ")
        .append(System.getProperty("os.name"))
        .append(' ')
        .append(System.getProperty("os.version"))
        .append(" (")
        .append(System.getProperty("os.arch"))
        .append(")\n");
  }

  static void model(StringBuilder out, Snapshot s) {
    if (s == null) {
      out.append("Model: none open\n");
      return;
    }
    model(out, s, false);
  }

  private static void model(StringBuilder out, Snapshot s, boolean active) {
    var c = Counts.of(s);
    out.append("Model: ").append(modelName(s)).append(active ? " (active)" : "").append('\n');
    out.append("Profile: ").append(profile(s)).append('\n');
    out.append("Elements: ").append(count(c.elements())).append('\n');
    out.append("Connections: ").append(count(c.connections())).append('\n');
    out.append("Diagrams: ").append(count(c.diagrams()));
    out.append(", tables and matrices: ").append(count(c.tables())).append('\n');
    out.append("Views on diagrams: ")
        .append(count(c.shapes()))
        .append(" shapes, ")
        .append(count(c.lines()))
        .append(" lines\n");
  }

  /** The statistics of one model, or the sum over several. */
  record Counts(
      long elements, long connections, long diagrams, long tables, long shapes, long lines) {
    static final Counts NONE = new Counts(0, 0, 0, 0, 0, 0);

    static Counts of(Snapshot s) {
      var env = s.environment();
      long connections = 0;
      for (var item : s.items()) if (env.isConnection(item.stereotype())) connections++;
      long graphical =
          s.diagrams().values().stream()
              .filter(d -> env.diagramType(d.type()).map(t -> t.graphical()).orElse(true))
              .count();
      return new Counts(
          s.items().size() - connections,
          connections,
          graphical,
          s.diagrams().size() - graphical,
          s.nodes().size(),
          s.edges().size());
    }

    Counts plus(Counts o) {
      return new Counts(
          elements + o.elements,
          connections + o.connections,
          diagrams + o.diagrams,
          tables + o.tables,
          shapes + o.shapes,
          lines + o.lines);
    }

    List<String> cells() {
      return List.of(
          count(elements),
          count(connections),
          count(diagrams),
          count(tables),
          count(shapes),
          count(lines));
    }
  }

  private static final List<String> HEADERS =
      List.of(
          "Model", "Profile", "Elements", "Connections", "Diagrams", "Tables", "Shapes", "Lines");

  /**
   * The window's open models as a plain-text table, one row each and a total row, padded for the
   * dialog's monospaced font. Names and profiles align left, counts right.
   */
  static void table(StringBuilder out, Window window) {
    var rows = new ArrayList<List<String>>();
    rows.add(HEADERS);
    var total = Counts.NONE;
    for (var s : window.models()) {
      var c = Counts.of(s);
      total = total.plus(c);
      boolean active = window.active() != null && s.modelId().equals(window.active().modelId());
      var row = new ArrayList<String>();
      row.add(modelName(s) + (active ? " (active)" : ""));
      row.add(profile(s));
      row.addAll(c.cells());
      rows.add(row);
    }
    var last = new ArrayList<String>();
    last.add("Total");
    last.add("");
    last.addAll(total.cells());
    rows.add(last);

    int[] widths = new int[HEADERS.size()];
    for (var row : rows)
      for (int i = 0; i < widths.length; i++) widths[i] = Math.max(widths[i], row.get(i).length());
    int ruleWidth = (widths.length - 1) * 2;
    for (int w : widths) ruleWidth += w;
    var rule = "-".repeat(ruleWidth) + '\n';
    for (int r = 0; r < rows.size(); r++) {
      if (r == 1 || r == rows.size() - 1) out.append(rule);
      var row = rows.get(r);
      var line = new StringBuilder();
      for (int i = 0; i < widths.length; i++) {
        if (i > 0) line.append("  ");
        var cell = row.get(i);
        var pad = " ".repeat(widths[i] - cell.length());
        if (i < 2) line.append(cell).append(pad);
        else line.append(pad).append(cell);
      }
      out.append(line.toString().stripTrailing()).append('\n');
    }
    out.append("Tables include matrices; shapes and lines are views on diagrams.\n");
  }

  static String profile(Snapshot s) {
    var root = s.environment().root();
    return root.label() + " " + root.packageVersion();
  }

  static String modelName(Snapshot s) {
    var root = s.item(s.modelId()).orElse(null);
    var stored = root == null ? "" : Names.storedName(s.environment(), root);
    return stored.isBlank() ? s.modelId().toString() : stored;
  }

  static void memory(StringBuilder out, Runtime runtime) {
    long total = runtime.totalMemory();
    long used = total - runtime.freeMemory();
    long max = runtime.maxMemory();
    out.append("Memory used: ").append(bytes(used)).append('\n');
    out.append("Memory reserved: ").append(bytes(total)).append('\n');
    out.append("Memory limit: ")
        .append(max == Long.MAX_VALUE ? "unlimited" : bytes(max))
        .append('\n');
    out.append("Processors: ").append(runtime.availableProcessors()).append('\n');
  }

  static String bytes(long n) {
    if (n < 1024) return n + " B";
    double kb = n / 1024.0;
    if (kb < 1024) return String.format(Locale.ROOT, "%.1f KB", kb);
    double mb = kb / 1024;
    if (mb < 1024) return String.format(Locale.ROOT, "%.1f MB", mb);
    return String.format(Locale.ROOT, "%.2f GB", mb / 1024);
  }

  static String count(long n) {
    return String.format(Locale.ROOT, "%,d", n);
  }

  private static String format(Instant instant) {
    return TIME.format(instant.atZone(ZoneId.systemDefault()));
  }

  private static Properties build() {
    var properties = new Properties();
    URL url = AboutInfo.class.getResource(PROPERTIES);
    if (url == null) return properties;
    try (InputStream in = url.openStream()) {
      properties.load(in);
    } catch (IOException e) {
      // Without the file the dialog shows "development" and the build time it can find.
    }
    return properties;
  }
}
