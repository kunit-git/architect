package dev.architect.storage;

import dev.architect.model.generic.Item;
import dev.architect.profiles.model.Snapshot;
import java.util.*;

/**
 * Opt-in diagnostics for load and save cost, enabled with {@code -Darchitect.trace=true}: stage
 * timings and, per save, which records changed and in which fields, printed to standard error. Off
 * by default; never affects behaviour.
 */
public final class Trace {
  public static final boolean ENABLED = Boolean.getBoolean("architect.trace");
  private static final int DETAIL_LIMIT = 25;

  private Trace() {}

  public static void log(String format, Object... args) {
    if (ENABLED) System.err.printf(Locale.ROOT, "[architect] " + format + "%n", args);
  }

  /** Milliseconds since {@code startNanos}. */
  public static double ms(long startNanos) {
    return (System.nanoTime() - startNanos) / 1e6;
  }

  /** Named stage timings logged on one line; does nothing when tracing is off. */
  public static Stages stages(String name) {
    return new Stages(name);
  }

  public static final class Stages {
    private final String name;
    private final long start = System.nanoTime();
    private long last = start;
    private final StringBuilder parts = new StringBuilder();

    private Stages(String name) {
      this.name = name;
    }

    public void mark(String stage) {
      if (!ENABLED) return;
      long now = System.nanoTime();
      parts.append(String.format(Locale.ROOT, " %s %.0f,", stage, (now - last) / 1e6));
      last = now;
    }

    public void log() {
      if (!ENABLED) return;
      Trace.log("%s: %.0f ms (%s)", name, ms(start), parts.toString().strip().replaceAll(",$", ""));
    }
  }

  /** Logs what a save of {@code next} over {@code base} changes, by record kind and field. */
  static void changes(Snapshot base, Snapshot next) {
    if (!ENABLED || base == null) return;
    var details = new ArrayList<String>();
    summarize("items", base.itemMap(), next.itemMap(), details);
    summarize("diagrams", base.diagrams(), next.diagrams(), details);
    summarize("node views", base.nodes(), next.nodes(), details);
    summarize("edge views", base.edges(), next.edges(), details);
    if (!base.binding().equals(next.binding())) log("  profile binding changed");
    for (var d : details.subList(0, Math.min(DETAIL_LIMIT, details.size()))) log("    %s", d);
    if (details.size() > DETAIL_LIMIT)
      log("    ... %d more changed records", details.size() - DETAIL_LIMIT);
  }

  private static <T> void summarize(
      String kind, Map<UUID, T> before, Map<UUID, T> after, List<String> details) {
    int added = 0, changed = 0, removed = 0;
    for (var e : after.entrySet()) {
      var old = before.get(e.getKey());
      if (old == null) added++;
      else if (!old.equals(e.getValue())) {
        changed++;
        details.add(kind + " " + e.getKey() + ": " + differences(old, e.getValue()));
      }
    }
    for (var id : before.keySet()) if (!after.containsKey(id)) removed++;
    if (added + changed + removed > 0)
      log("  %s: %d added, %d changed, %d removed", kind, added, changed, removed);
  }

  /** Names of the record components (and, for items, value keys) that differ. */
  static String differences(Object before, Object after) {
    var names = new ArrayList<String>();
    if (before instanceof Item a && after instanceof Item b) {
      var keys = new TreeSet<>(a.values().keySet());
      keys.addAll(b.values().keySet());
      for (var k : keys)
        if (!Objects.equals(a.values().get(k), b.values().get(k)))
          names.add(
              "value '"
                  + k
                  + "' "
                  + abbreviate(a.values().get(k))
                  + " -> "
                  + abbreviate(b.values().get(k)));
    }
    var components = before.getClass().getRecordComponents();
    if (components != null && before.getClass() == after.getClass())
      for (var c : components) {
        if (c.getName().equals("values") && before instanceof Item) continue;
        try {
          var x = c.getAccessor().invoke(before);
          var y = c.getAccessor().invoke(after);
          if (!Objects.equals(x, y))
            names.add(c.getName() + " " + abbreviate(x) + " -> " + abbreviate(y));
        } catch (ReflectiveOperationException e) {
          names.add(c.getName() + " (unreadable)");
        }
      }
    return names.isEmpty() ? "equal content, different instance type" : String.join("; ", names);
  }

  private static String abbreviate(Object o) {
    var s = String.valueOf(o);
    return s.length() <= 80 ? s : s.substring(0, 77) + "...";
  }
}
