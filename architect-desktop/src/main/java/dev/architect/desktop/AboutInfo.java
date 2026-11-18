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
   * models in opening order and the active one among them (null when none is open).
   */
  record Window(dev.architect.project.Project project, List<Snapshot> models, Snapshot active) {
    Window {
      models = List.copyOf(models);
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
      for (var s : window.models()) {
        out.append('\n');
        model(out, s, window.active() != null && s.modelId().equals(window.active().modelId()));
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
    return out.toString();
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
    var env = s.environment();
    out.append("Model: ").append(modelName(s)).append(active ? " (active)" : "").append('\n');
    out.append("Profile: ")
        .append(env.root().label())
        .append(' ')
        .append(env.root().packageVersion())
        .append('\n');
    long connections = 0;
    for (var item : s.items()) if (env.isConnection(item.stereotype())) connections++;
    long elements = s.items().size() - connections;
    long graphical =
        s.diagrams().values().stream()
            .filter(d -> env.diagramType(d.type()).map(t -> t.graphical()).orElse(true))
            .count();
    out.append("Elements: ").append(count(elements)).append('\n');
    out.append("Connections: ").append(count(connections)).append('\n');
    out.append("Diagrams: ").append(count(graphical));
    out.append(", tables and matrices: ")
        .append(count(s.diagrams().size() - graphical))
        .append('\n');
    out.append("Views on diagrams: ")
        .append(count(s.nodes().size()))
        .append(" shapes, ")
        .append(count(s.edges().size()))
        .append(" lines\n");
  }

  private static String modelName(Snapshot s) {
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

  private static String count(long n) {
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
