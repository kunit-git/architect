package dev.architect.desktop;

import dev.architect.model.generic.Value;
import dev.architect.profiles.model.Snapshot;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Locale;
import java.util.Optional;
import java.util.Properties;

/**
 * The text of Help ▸ About: product version and build, the open model's content statistics and the
 * Java runtime's memory use.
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

  /** The whole report; {@code snapshot} is null when no model is open. */
  static String text(Snapshot snapshot) {
    var out = new StringBuilder();
    product(out);
    out.append('\n');
    model(out, snapshot);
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
    var env = s.environment();
    var root = s.item(s.modelId()).orElse(null);
    var name =
        root != null
                && root.get("name").orElse(null) instanceof Value.Text t
                && !t.value().isBlank()
            ? t.value()
            : s.modelId().toString();
    out.append("Model: ").append(name).append('\n');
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
