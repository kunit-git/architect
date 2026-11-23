package dev.architect.storage;

import dev.architect.model.generic.Item;
import dev.architect.profiles.model.Snapshot;
import java.util.*;

/**
 * Opt-in diagnostics for load and save cost, enabled with {@code -Darchitect.trace=true}: stage
 * timings and, per save, which records changed and in which fields, printed to standard error. Off
 * by default; never affects behaviour. {@link Loads} counts full model loads by reason whether or
 * not tracing is on.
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

  /**
   * Full model loads ({@link GenericReader#load}) counted by reason, the method that asked for the
   * load (for example {@code Project.name} or {@code ProjectModels.index}). Always on: a count and
   * a stack walk cost nothing next to a load. Global to the JVM, across threads; read a {@link
   * #mark()} before an action and {@link Mark#since()} after it.
   */
  public static final class Loads {
    private static final java.util.concurrent.ConcurrentHashMap<
            String, java.util.concurrent.atomic.LongAdder>
        COUNTS = new java.util.concurrent.ConcurrentHashMap<>();
    private static final StackWalker WALKER = StackWalker.getInstance();

    private Loads() {}

    /** Counts one load and returns its reason. */
    static String record() {
      var reason = reason();
      COUNTS.computeIfAbsent(reason, r -> new java.util.concurrent.atomic.LongAdder()).increment();
      if (STACKS) {
        var trace = new StringBuilder();
        for (var e : Thread.currentThread().getStackTrace())
          if (e.getClassName().startsWith("dev.architect.")) trace.append("\n    at ").append(e);
        System.err.printf(
            Locale.ROOT,
            "[architect] load for %s on %s:%s%n",
            reason,
            Thread.currentThread().getName(),
            trace);
      }
      return reason;
    }

    /** {@code -Darchitect.trace.loads=true}: also print who asked for each load. */
    private static final boolean STACKS = Boolean.getBoolean("architect.trace.loads");

    /** {@code Class.method} of the first caller outside the reader and this class. */
    private static String reason() {
      return WALKER
          .walk(
              frames ->
                  frames
                      .filter(
                          f ->
                              !f.getClassName().equals(GenericReader.class.getName())
                                  && !f.getClassName().startsWith(Trace.class.getName()))
                      .findFirst())
          .map(
              f -> {
                var name = f.getClassName();
                var simple = name.substring(name.lastIndexOf('.') + 1);
                int nested = simple.indexOf('$');
                if (nested > 0) simple = simple.substring(0, nested);
                var method = f.getMethodName();
                // lambda$loadGeneric$3 → loadGeneric
                if (method.startsWith("lambda$")) {
                  int end = method.indexOf('$', "lambda$".length());
                  method = method.substring("lambda$".length(), end < 0 ? method.length() : end);
                }
                return simple + "." + method;
              })
          .orElse("unknown");
    }

    /** Every load since the JVM started, by reason. */
    public static SortedMap<String, Long> counts() {
      var out = new TreeMap<String, Long>();
      COUNTS.forEach((reason, n) -> out.put(reason, n.sum()));
      return out;
    }

    /** The current counts, to compare with later. */
    public static Mark mark() {
      return new Mark(counts());
    }

    /** Counts at one moment. */
    public record Mark(SortedMap<String, Long> at) {
      /** The loads since this mark, by reason; reasons without a new load are left out. */
      public SortedMap<String, Long> since() {
        var out = new TreeMap<String, Long>();
        counts()
            .forEach(
                (reason, n) -> {
                  long d = n - at.getOrDefault(reason, 0L);
                  if (d > 0) out.put(reason, d);
                });
        return out;
      }

      /** The number of loads since this mark. */
      public long total() {
        return since().values().stream().mapToLong(Long::longValue).sum();
      }

      /** For example {@code 14 (ProjectReferences.incoming 7, ProjectReferences.shown 7)}. */
      public String describe() {
        var since = since();
        if (since.isEmpty()) return "0";
        var parts = new ArrayList<String>();
        since.forEach((reason, n) -> parts.add(reason + " " + n));
        return total() + " (" + String.join(", ", parts) + ")";
      }
    }
  }

  /**
   * Performance statistics, collected only when enabled with {@code -Darchitect.stats=true} or the
   * environment variable {@code ARCHITECT_STATS=1}, and reported in Help ▸ About so a user can copy
   * them (PERFORMANCE_PLAN.md). Each named operation keeps its count, total, maximum and the last
   * {@value #SAMPLES} durations for the median and 95th percentile, and the full model loads that
   * started while it ran (on any thread, so background validation counts too). Off, every call
   * returns at once.
   */
  public static final class Stats {
    public static final boolean ENABLED =
        Boolean.getBoolean("architect.stats")
            || Set.of("1", "true", "yes")
                .contains(
                    Objects.requireNonNullElse(System.getenv("ARCHITECT_STATS"), "")
                        .strip()
                        .toLowerCase(Locale.ROOT));

    private static final int SAMPLES = 1000;
    private static final java.util.concurrent.ConcurrentHashMap<String, Series> SERIES =
        new java.util.concurrent.ConcurrentHashMap<>();
    private static volatile long since = System.currentTimeMillis();

    private Stats() {}

    /** One operation's statistics. */
    public record Summary(
        long count, double medianMs, double p95Ms, double maxMs, double totalMs, long loads) {}

    private static final class Series {
      private final double[] samples = new double[SAMPLES];
      private long count;
      private double total;
      private double max;
      private long loads;

      synchronized void add(double ms, long newLoads) {
        samples[(int) (count % SAMPLES)] = ms;
        count++;
        total += ms;
        max = Math.max(max, ms);
        loads += newLoads;
      }

      synchronized Summary summary() {
        int n = (int) Math.min(count, SAMPLES);
        var sorted = Arrays.copyOf(samples, n);
        Arrays.sort(sorted);
        return new Summary(
            count, percentile(sorted, 0.5), percentile(sorted, 0.95), max, total, loads);
      }
    }

    /** Nearest-rank percentile of sorted values; 0 when there are none. */
    static double percentile(double[] sorted, double p) {
      if (sorted.length == 0) return 0;
      int rank = (int) Math.ceil(p * sorted.length);
      return sorted[Math.max(0, Math.min(sorted.length - 1, rank - 1))];
    }

    /** Records one run of {@code name} that took {@code ms} and caused {@code loads} loads. */
    public static void record(String name, double ms, long loads) {
      if (!ENABLED) return;
      SERIES.computeIfAbsent(name, k -> new Series()).add(ms, loads);
    }

    /** Records one run of {@code name} that started at {@code startNanos}. */
    public static void record(String name, long startNanos) {
      if (ENABLED) record(name, ms(startNanos), 0);
    }

    /** A running operation; {@link Timer#close} records it. */
    public static Timer start(String name) {
      return ENABLED ? new Timer(name) : Timer.NONE;
    }

    /** Times one operation, with the model loads it caused, across threads. */
    public static final class Timer implements AutoCloseable {
      static final Timer NONE = new Timer();
      private final String name;
      private final long start;
      private final Loads.Mark loads;

      private Timer() {
        name = null;
        start = 0;
        loads = null;
      }

      private Timer(String name) {
        this.name = name;
        this.start = System.nanoTime();
        this.loads = Loads.mark();
      }

      @Override
      public void close() {
        if (name != null) record(name, ms(start), loads.total());
      }
    }

    /** Every operation recorded since the start or the last {@link #reset}, by name. */
    public static SortedMap<String, Summary> summary() {
      var out = new TreeMap<String, Summary>();
      SERIES.forEach((name, series) -> out.put(name, series.summary()));
      return out;
    }

    /** When the statistics started: the start of the JVM or the last reset. */
    public static long since() {
      return since;
    }

    /** Forgets every recorded operation, to measure from now on. */
    public static void reset() {
      SERIES.clear();
      since = System.currentTimeMillis();
    }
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

    /**
     * Ends a stage; with {@linkplain Stats statistics} on, each stage is also recorded as "name ›
     * stage".
     */
    public void mark(String stage) {
      if (!ENABLED && !Stats.ENABLED) return;
      long now = System.nanoTime();
      double ms = (now - last) / 1e6;
      if (ENABLED) parts.append(String.format(Locale.ROOT, " %s %.0f,", stage, ms));
      Stats.record(name + " › " + stage, ms, 0);
      last = now;
    }

    /** Logs the stages; with {@linkplain Stats statistics} on, also records the total as "name". */
    public void log() {
      Stats.record(name, ms(start), 0);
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
